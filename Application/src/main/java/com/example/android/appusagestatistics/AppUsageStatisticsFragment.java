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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fragment that demonstrates how to use App Usage Statistics API.
 */
public class AppUsageStatisticsFragment extends Fragment {

    private static final String TAG = AppUsageStatisticsFragment.class.getSimpleName();
    private static final String PREFS_NAME = "AppGroups";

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
        mBlockModeSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                // If checked, it's Dynamic Block (checked = right side). 
                // Using "checked = dynamic" for clarity.
                AppBlockService.setOutrightBlock(!isChecked);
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
        mSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {

            String[] strings = getResources().getStringArray(R.array.action_list);

            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                StatsUsageInterval statsUsageInterval = StatsUsageInterval
                        .getValue(strings[position]);
                if (statsUsageInterval != null) {
                    loadUsageStats(statsUsageInterval.mInterval);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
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
            String duration = android.text.format.DateUtils.formatElapsedTime(redTotal / 1000);
            mRedGroupTotalTextView.setText("Red Group Total: " + duration);
            showAny = true;
        } else {
            mRedGroupTotalTextView.setVisibility(View.GONE);
        }

        if (blueTotal > 0) {
            mBlueGroupTotalTextView.setVisibility(View.VISIBLE);
            String duration = android.text.format.DateUtils.formatElapsedTime(blueTotal / 1000);
            mBlueGroupTotalTextView.setText("Blue Group Total: " + duration);
            showAny = true;
        } else {
            mBlueGroupTotalTextView.setVisibility(View.GONE);
        }

        mGroupTotalsContainer.setVisibility(showAny ? View.VISIBLE : View.GONE);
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
                Collections.sort(usageStatsList, new TotalTimeUsedComparatorDesc());

                final String selfPackageName = getActivity() != null ? getActivity().getPackageName() : "";
                final List<CustomUsageStats> customUsageStatsList = new ArrayList<>();
                for (int i = 0; i < usageStatsList.size(); i++) {
                    UsageStats stats = usageStatsList.get(i);
                    if (stats.getTotalTimeInForeground() <= 0) continue;
                    if (stats.getPackageName().equals(selfPackageName)) continue;

                    CustomUsageStats customUsageStats = new CustomUsageStats();
                    customUsageStats.usageStats = stats;
                    customUsageStats.group = getSavedGroup(stats.getPackageName());
                    try {
                        Drawable appIcon = getActivity().getPackageManager()
                                .getApplicationIcon(customUsageStats.usageStats.getPackageName());
                        customUsageStats.appIcon = appIcon;
                    } catch (PackageManager.NameNotFoundException | NullPointerException e) {
                        Log.w(TAG, String.format("App Icon is not found for %s",
                                customUsageStats.usageStats.getPackageName()));
                        if (isAdded()) {
                            customUsageStats.appIcon = getActivity()
                                    .getDrawable(R.drawable.ic_default_app_launcher);
                        }
                    }
                    customUsageStatsList.add(customUsageStats);
                }

                if (getActivity() != null) {
                    getActivity().runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (usageStatsList.isEmpty()) {
                                Log.i(TAG, "The user may not allow the access to apps usage. ");
                                Toast.makeText(getActivity(),
                                        getString(R.string.explanation_access_to_appusage_is_not_enabled),
                                        Toast.LENGTH_LONG).show();
                                mOpenUsageSettingButton.setVisibility(View.VISIBLE);
                                mOpenUsageSettingButton.setOnClickListener(new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                                    }
                                });
                            } else {
                                mOpenUsageSettingButton.setVisibility(View.GONE);
                            }
                            mUsageListAdapter.setCustomUsageStatsList(customUsageStatsList);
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

    /**
     * Returns the {@link #mRecyclerView} including the time span specified by the
     * intervalType argument.
     *
     * @param intervalType The time interval by which the stats are aggregated.
     *                     Corresponding to the value of {@link UsageStatsManager}.
     *                     E.g. {@link UsageStatsManager#INTERVAL_DAILY}, {@link
     *                     UsageStatsManager#INTERVAL_WEEKLY},
     *
     * @return A list of {@link android.app.usage.UsageStats}.
     */
    public List<UsageStats> getUsageStatistics(int intervalType) {
        // Get the app statistics since one year ago from the current time.
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.YEAR, -1);

        List<UsageStats> queryUsageStats = mUsageStatsManager
                .queryUsageStats(intervalType, cal.getTimeInMillis(),
                        System.currentTimeMillis());

        return queryUsageStats;
    }

    /**
     * Updates the {@link #mRecyclerView} with the list of {@link UsageStats} passed as an argument.
     *
     * @param usageStatsList A list of {@link UsageStats} from which update the
     *                       {@link #mRecyclerView}.
     */
    //VisibleForTesting
    void updateAppsList(List<UsageStats> usageStatsList) {
        final String selfPackageName = getActivity() != null ? getActivity().getPackageName() : "";
        List<CustomUsageStats> customUsageStatsList = new ArrayList<>();
        for (int i = 0; i < usageStatsList.size(); i++) {
            UsageStats stats = usageStatsList.get(i);
            if (stats.getTotalTimeInForeground() <= 0) continue;
            if (stats.getPackageName().equals(selfPackageName)) continue;

            CustomUsageStats customUsageStats = new CustomUsageStats();
            customUsageStats.usageStats = stats;
            customUsageStats.group = getSavedGroup(stats.getPackageName());
            try {
                Drawable appIcon = getActivity().getPackageManager()
                        .getApplicationIcon(customUsageStats.usageStats.getPackageName());
                customUsageStats.appIcon = appIcon;
            } catch (PackageManager.NameNotFoundException e) {
                Log.w(TAG, String.format("App Icon is not found for %s",
                        customUsageStats.usageStats.getPackageName()));
                customUsageStats.appIcon = getActivity()
                        .getDrawable(R.drawable.ic_default_app_launcher);
            }
            customUsageStatsList.add(customUsageStats);
        }
        mUsageListAdapter.setCustomUsageStatsList(customUsageStatsList);
        mUsageListAdapter.notifyDataSetChanged();
        mRecyclerView.scrollToPosition(0);
        updateGroupTotals();
        syncBlockedApps();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdown();
    }

    /**
     * The {@link Comparator} to sort a collection of {@link UsageStats} sorted by the total time
     * total time the app was used in the descendant order.
     */
    private static class TotalTimeUsedComparatorDesc implements Comparator<UsageStats> {
        @Override    public int compare(UsageStats left, UsageStats right) {
            return Long.compare(right.getTotalTimeInForeground(), left.getTotalTimeInForeground());
        }
    }

    /**
     * The {@link Comparator} to sort a collection of {@link UsageStats} sorted by the timestamp
     * last time the app was used in the descendant order.
     */
    private static class LastTimeLaunchedComparatorDesc implements Comparator<UsageStats> {

        @Override
        public int compare(UsageStats left, UsageStats right) {
            return Long.compare(right.getLastTimeUsed(), left.getLastTimeUsed());
        }
    }

    /**
     * Enum represents the intervals for {@link android.app.usage.UsageStatsManager} so that
     * values for intervals can be found by a String representation.
     *
     */
    //VisibleForTesting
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
