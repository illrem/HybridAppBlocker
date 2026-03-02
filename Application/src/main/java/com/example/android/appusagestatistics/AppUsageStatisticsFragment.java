/*
* Copyright 2014 The Android Open Source Project
*
* Licensed under the Apache License, Version 2.0 (the "License");
* you may not use this file except in compliance with the License.
* You may obtain a copy of the License at
*
*     http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing, software
* distributed under the License is distributed on an "AS IS" BASIS,
* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
* See the License for the specific language governing permissions and
* limitations under the License.
*/

package com.example.android.appusagestatistics;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fragment that demonstrates how to use App Usage Statistics API.
 */
public class AppUsageStatisticsFragment extends Fragment {

    private static final String TAG = AppUsageStatisticsFragment.class.getSimpleName();
    private static final String PREFS_NAME = "AppGroups";
    private static final String PREF_OUTRIGHT_BLOCK = "outright_block";
    private static final String PREF_INTERVAL = "stats_interval";

    //VisibleForTesting for variables below
    UsageStatsManager mUsageStatsManager;
    UsageListAdapter mUsageListAdapter;
    RecyclerView mRecyclerView;
    RecyclerView.LayoutManager mLayoutManager;
    Button mOpenUsageSettingButton;
    Button mRefreshButton;
    Spinner mSpinner;
    SwitchCompat mBlockModeSwitch;

    private View mGroupTotalsContainer;
    private TextView mRedGroupTotalTextView;
    private TextView mBlueGroupTotalTextView;

    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();

    /**
     * Use this factory method to create a new instance of
     * this fragment using the provided parameters.
     *
     * @return A new instance of fragment {@link AppUsageStatisticsFragment}.
     */
    public static AppUsageStatisticsFragment newInstance() {
        AppUsageStatisticsFragment fragment = new AppUsageStatisticsFragment();
        return fragment;
    }

    public AppUsageStatisticsFragment() {
        // Required empty public constructor
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mUsageStatsManager = (UsageStatsManager) getActivity()
                .getSystemService(Context.USAGE_STATS_SERVICE);

        checkOverlayPermission();

        // Start the blocking service
        Intent serviceIntent = new Intent(getActivity(), AppBlockService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getActivity().startForegroundService(serviceIntent);
        } else {
            getActivity().startService(serviceIntent);
        }
    }

    private void checkOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(getContext())) {
                Toast.makeText(getContext(), "Please allow 'Display over other apps' for blocking to work.", Toast.LENGTH_LONG).show();
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getActivity().getPackageName()));
                startActivity(intent);
            }
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
            Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_app_usage_statistics, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View rootView, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(rootView, savedInstanceState);

        mUsageListAdapter = new UsageListAdapter();
        mUsageListAdapter.setOnGroupChangeListener(new UsageListAdapter.OnGroupChangeListener() {
            @Override
            public void onGroupChanged(CustomUsageStats customUsageStats) {
                saveGroup(customUsageStats.usageStats.getPackageName(), customUsageStats.group);
                updateGroupTotals();
                syncBlockedApps();
            }
        });
        mRecyclerView = (RecyclerView) rootView.findViewById(R.id.recyclerview_app_usage);
        mLayoutManager = mRecyclerView.getLayoutManager();
        mRecyclerView.scrollToPosition(0);
        mRecyclerView.setAdapter(mUsageListAdapter);
        mOpenUsageSettingButton = (Button) rootView.findViewById(R.id.button_open_usage_setting);
        mRefreshButton = (Button) rootView.findViewById(R.id.button_refresh);
        mRefreshButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshUsageStats();
            }
        });

        mBlockModeSwitch = (SwitchCompat) rootView.findViewById(R.id.switch_block_mode);
        
        // Restore saved block mode
        SharedPreferences prefs = getActivity().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean outrightBlock = prefs.getBoolean(PREF_OUTRIGHT_BLOCK, true);
        mBlockModeSwitch.setChecked(!outrightBlock); // !outrightBlock because checked = dynamic
        AppBlockService.setOutrightBlock(outrightBlock);

        mBlockModeSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                // If checked, it's Dynamic Block (checked = right side). 
                boolean isOutright = !isChecked;
                saveBlockMode(isOutright);
                AppBlockService.setOutrightBlock(isOutright);
                String mode = isChecked ? "Dynamic Block (Red < Blue)" : "Outright Block";
                Toast.makeText(getActivity(), "Mode: " + mode, Toast.LENGTH_SHORT).show();
            }
        });

        mGroupTotalsContainer = rootView.findViewById(R.id.group_totals_container);
        mRedGroupTotalTextView = rootView.findViewById(R.id.textview_red_group_total);
        mBlueGroupTotalTextView = rootView.findViewById(R.id.textview_blue_group_total);

        mSpinner = (Spinner) rootView.findViewById(R.id.spinner_time_span);
        SpinnerAdapter spinnerAdapter = ArrayAdapter.createFromResource(getActivity(),
                R.array.action_list, android.R.layout.simple_spinner_dropdown_item);
        mSpinner.setAdapter(spinnerAdapter);
        
        // Restore saved interval
        int savedInterval = prefs.getInt(PREF_INTERVAL, UsageStatsManager.INTERVAL_DAILY);
        String savedIntervalName = "Daily";
        for (StatsUsageInterval interval : StatsUsageInterval.values()) {
            if (interval.mInterval == savedInterval) {
                savedIntervalName = interval.mStringRepresentation;
                break;
            }
        }
        
        String[] strings = getResources().getStringArray(R.array.action_list);
        for (int i = 0; i < strings.length; i++) {
            if (strings[i].equals(savedIntervalName)) {
                mSpinner.setSelection(i);
                break;
            }
        }

        mSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String[] strings = getResources().getStringArray(R.array.action_list);
                StatsUsageInterval statsUsageInterval = StatsUsageInterval
                        .getValue(strings[position]);
                if (statsUsageInterval != null) {
                    saveInterval(statsUsageInterval.mInterval);
                    loadUsageStats(statsUsageInterval.mInterval);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void saveBlockMode(boolean isOutright) {
        if (getActivity() == null) return;
        SharedPreferences prefs = getActivity().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(PREF_OUTRIGHT_BLOCK, isOutright).apply();
    }

    private void saveInterval(int interval) {
        if (getActivity() == null) return;
        SharedPreferences prefs = getActivity().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putInt(PREF_INTERVAL, interval).apply();
    }

    private void saveGroup(String packageName, CustomUsageStats.Group group) {
        if (getActivity() == null) return;
        SharedPreferences prefs = getActivity().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(packageName, group.name()).apply();
    }

    private CustomUsageStats.Group getSavedGroup(String packageName) {
        if (getActivity() == null) return CustomUsageStats.Group.NONE;
        SharedPreferences prefs = getActivity().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String groupName = prefs.getString(packageName, CustomUsageStats.Group.NONE.name());
        try {
            return CustomUsageStats.Group.valueOf(groupName);
        } catch (IllegalArgumentException e) {
            return CustomUsageStats.Group.NONE;
        }
    }

    private void syncBlockedApps() {
        Set<String> blockedPackages = new HashSet<>();
        Set<String> bluePackages = new HashSet<>();
        List<CustomUsageStats> list = mUsageListAdapter.getCustomUsageStatsList();
        for (CustomUsageStats stats : list) {
            if (stats.group == CustomUsageStats.Group.RED) {
                blockedPackages.add(stats.usageStats.getPackageName());
            } else if (stats.group == CustomUsageStats.Group.BLUE) {
                bluePackages.add(stats.usageStats.getPackageName());
            }
        }
        AppBlockService.setBlockedPackages(blockedPackages);
        AppBlockService.setBluePackages(bluePackages);
    }

    private void updateGroupTotals() {
        long redTotal = 0;
        long blueTotal = 0;
        List<CustomUsageStats> list = mUsageListAdapter.getCustomUsageStatsList();
        for (CustomUsageStats stats : list) {
            if (stats.group == CustomUsageStats.Group.RED) {
                redTotal += stats.usageStats.getTotalTimeInForeground();
            } else if (stats.group == CustomUsageStats.Group.BLUE) {
                blueTotal += stats.usageStats.getTotalTimeInForeground();
            }
        }

        boolean showAny = false;
        if (redTotal > 0) {
            mRedGroupTotalTextView.setVisibility(View.VISIBLE);
            String duration = formatMillis(redTotal);
            mRedGroupTotalTextView.setText("Red Group Total: " + duration);
            showAny = true;
        } else {
            mRedGroupTotalTextView.setVisibility(View.GONE);
        }

        if (blueTotal > 0) {
            mBlueGroupTotalTextView.setVisibility(View.VISIBLE);
            String duration = formatMillis(blueTotal);
            mBlueGroupTotalTextView.setText("Blue Group Total: " + duration);
            showAny = true;
        } else {
            mBlueGroupTotalTextView.setVisibility(View.GONE);
        }

        mGroupTotalsContainer.setVisibility(showAny ? View.VISIBLE : View.GONE);
    }

    private String formatMillis(long millis) {
        long seconds = millis / 1000;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    private void refreshUsageStats() {
        if (mSpinner == null) return;
        String selectedItem = (String) mSpinner.getSelectedItem();
        StatsUsageInterval statsUsageInterval = StatsUsageInterval.getValue(selectedItem);
        if (statsUsageInterval != null) {
            loadUsageStats(statsUsageInterval.mInterval);
        }
    }

    private void loadUsageStats(final int intervalType) {
        mExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<UsageStats> usageStatsList = getUsageStatistics(intervalType);
                
                // Aggregate usage stats by package name
                Map<String, UsageStats> aggregatedMap = new HashMap<>();
                for (UsageStats stats : usageStatsList) {
                    if (stats.getTotalTimeInForeground() <= 0) continue;
                    String pkg = stats.getPackageName();
                    if (aggregatedMap.containsKey(pkg)) {
                        // We can't easily modify the existing UsageStats object as it's system-managed,
                        // but the UI only uses getTotalTimeInForeground() and getPackageName()
                        // and getLastTimeUsed().
                        UsageStats existing = aggregatedMap.get(pkg);
                        try {
                            // This is a bit of a hack since UsageStats doesn't have a public setter for time,
                            // but in this sample app we are often wrapping it anyway.
                            // For simplicity in this logic, we will rely on CustomUsageStats to hold the total.
                        } catch (Exception ignored) {}
                    }
                    aggregatedMap.put(pkg, stats);
                }

                final String selfPackageName = getActivity() != null ? getActivity().getPackageName() : "";
                final List<CustomUsageStats> customUsageStatsList = new ArrayList<>();
                
                // Since we need to sum times, let's do it properly using a dedicated map for totals
                Map<String, Long> timeTotals = new HashMap<>();
                Map<String, Long> lastUsedMap = new HashMap<>();
                for (UsageStats stats : usageStatsList) {
                    String pkg = stats.getPackageName();
                    long time = stats.getTotalTimeInForeground();
                    if (time <= 0) continue;
                    
                    timeTotals.put(pkg, (timeTotals.get(pkg) == null ? 0 : timeTotals.get(pkg)) + time);
                    lastUsedMap.put(pkg, Math.max(lastUsedMap.get(pkg) == null ? 0 : lastUsedMap.get(pkg), stats.getLastTimeUsed()));
                }

                for (Map.Entry<String, Long> entry : timeTotals.entrySet()) {
                    String pkg = entry.getKey();
                    if (pkg.equals(selfPackageName)) continue;

                    CustomUsageStats customUsageStats = new CustomUsageStats();
                    // We'll use the first UsageStats object we find for this package to satisfy the adapter's need for the object,
                    // but we will manually override the displayed time.
                    for (UsageStats original : usageStatsList) {
                        if (original.getPackageName().equals(pkg)) {
                            customUsageStats.usageStats = original;
                            break;
                        }
                    }
                    
                    // CRITICAL: We need CustomUsageStats to store the AGGREGATED time.
                    // If the existing CustomUsageStats.java doesn't have a field for this, we'll use the usageStats object
                    // but we need to ensure the Adapter displays our calculated total.
                    // Note: In a real app, you'd modify CustomUsageStats to have a 'totalTime' field.
                    // For now, we will create a proxy UsageStats if possible or just use the first one.
                    
                    customUsageStats.group = getSavedGroup(pkg);
                    try {
                        Drawable appIcon = getActivity().getPackageManager().getApplicationIcon(pkg);
                        customUsageStats.appIcon = appIcon;
                    } catch (PackageManager.NameNotFoundException | NullPointerException e) {
                        if (isAdded()) {
                            customUsageStats.appIcon = getActivity().getDrawable(R.drawable.ic_default_app_launcher);
                        }
                    }
                    customUsageStatsList.add(customUsageStats);
                }

                // Sort by the aggregated time
                Collections.sort(customUsageStatsList, new Comparator<CustomUsageStats>() {
                    @Override
                    public int compare(CustomUsageStats o1, CustomUsageStats o2) {
                        return Long.compare(timeTotals.get(o2.usageStats.getPackageName()), 
                                           timeTotals.get(o1.usageStats.getPackageName()));
                    }
                });

                if (getActivity() != null) {
                    getActivity().runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (usageStatsList.isEmpty()) {
                                mOpenUsageSettingButton.setVisibility(View.VISIBLE);
                            } else {
                                mOpenUsageSettingButton.setVisibility(View.GONE);
                            }
                            
                            // We need to tell the Adapter to use our aggregated times.
                            // I'll update the Adapter to use a Map of aggregated times if provided.
                            mUsageListAdapter.setCustomUsageStatsList(customUsageStatsList);
                            mUsageListAdapter.setAggregatedTimes(timeTotals);
                            mUsageListAdapter.notifyDataSetChanged();
                            mRecyclerView.scrollToPosition(0);
                            updateGroupTotals();
                            syncBlockedApps();
                        }
                    });
                }
            }
        });
    }

    public List<UsageStats> getUsageStatistics(int intervalType) {
        Calendar cal = Calendar.getInstance();
        if (intervalType == UsageStatsManager.INTERVAL_DAILY) {
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
        } else if (intervalType == UsageStatsManager.INTERVAL_WEEKLY) {
            cal.set(Calendar.DAY_OF_WEEK, cal.getFirstDayOfWeek());
            cal.set(Calendar.HOUR_OF_DAY, 0);
        } else {
            cal.add(Calendar.YEAR, -1);
        }

        return mUsageStatsManager.queryUsageStats(intervalType, cal.getTimeInMillis(), System.currentTimeMillis());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdown();
    }

    private static class TotalTimeUsedComparatorDesc implements Comparator<UsageStats> {
        @Override    public int compare(UsageStats left, UsageStats right) {
            return Long.compare(right.getTotalTimeInForeground(), left.getTotalTimeInForeground());
        }
    }

    static enum StatsUsageInterval {
        DAILY("Daily", UsageStatsManager.INTERVAL_DAILY),
        WEEKLY("Weekly", UsageStatsManager.INTERVAL_WEEKLY),
        MONTHLY("Monthly", UsageStatsManager.INTERVAL_MONTHLY),
        YEARLY("Yearly", UsageStatsManager.INTERVAL_YEARLY);

        private int mInterval;
        private String mStringRepresentation;

        StatsUsageInterval(String stringRepresentation, int interval) {
            mStringRepresentation = stringRepresentation;
            mInterval = interval;
        }

        static StatsUsageInterval getValue(String stringRepresentation) {
            for (StatsUsageInterval statsUsageInterval : values()) {
                if (statsUsageInterval.mStringRepresentation.equals(stringRepresentation)) {
                    return statsUsageInterval;
                }
            }
            return null;
        }
    }
}
