/*
* Copyright (C) 2014 The Android Open Source Project
*
* Licensed under the Apache License, Version 2.0 (the "License");
* you may not use this file except in compliance with the License.
* You may obtain a copy of the License at
*
*      http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing, software
* distributed under the License is distributed on an "AS IS" BASIS,
* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
* See the License for the specific language governing permissions and
* limitations under the License.
*/

package com.example.android.appusagestatistics;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Provide views to RecyclerView with the directory entries.
 */
public class UsageListAdapter extends RecyclerView.Adapter<UsageListAdapter.ViewHolder> {

    private List<CustomUsageStats> mCustomUsageStatsList = new ArrayList<>();
    private Map<String, Long> mAggregatedTimes = new HashMap<>();
    private OnGroupChangeListener mOnGroupChangeListener;

    public interface OnGroupChangeListener {
        void onGroupChanged(CustomUsageStats customUsageStats);
    }

    /**
     * Provide a reference to the type of views that you are using (custom ViewHolder)
     */
    public static class ViewHolder extends RecyclerView.ViewHolder {
        private final TextView mPackageName;
        private final TextView mLastTimeUsed;
        private final ImageView mAppIcon;
        private final View mRowLayout;

        public ViewHolder(View v) {
            super(v);
            mPackageName = (TextView) v.findViewById(R.id.textview_package_name);
            mLastTimeUsed = (TextView) v.findViewById(R.id.textview_last_time_used);
            mAppIcon = (ImageView) v.findViewById(R.id.app_icon);
            mRowLayout = v.findViewById(R.id.row_layout);
        }

        public TextView getLastTimeUsed() {
            return mLastTimeUsed;
        }

        public TextView getPackageName() {
            return mPackageName;
        }

        public ImageView getAppIcon() {
            return mAppIcon;
        }

        public View getRowLayout() {
            return mRowLayout;
        }
    }

    public UsageListAdapter() {
    }

    public void setOnGroupChangeListener(OnGroupChangeListener listener) {
        mOnGroupChangeListener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup viewGroup, int viewType) {
        View v = LayoutInflater.from(viewGroup.getContext())
                .inflate(R.layout.usage_row, viewGroup, false);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder viewHolder, final int position) {
        final CustomUsageStats customUsageStats = mCustomUsageStatsList.get(position);
        String pkg = customUsageStats.usageStats.getPackageName();
        viewHolder.getPackageName().setText(pkg);

        long totalTimeMs = mAggregatedTimes.containsKey(pkg) ? mAggregatedTimes.get(pkg) : 0;
        String duration = formatMillis(totalTimeMs);
        viewHolder.getLastTimeUsed().setText("Total time used: " + duration);

        viewHolder.getAppIcon().setImageDrawable(customUsageStats.appIcon);

        // Set background color based on group
        switch (customUsageStats.group) {
            case RED:
                viewHolder.getRowLayout().setBackgroundColor(0x33FF0000); // Semi-transparent red
                break;
            case BLUE:
                viewHolder.getRowLayout().setBackgroundColor(0x330000FF); // Semi-transparent blue
                break;
            default:
                viewHolder.getRowLayout().setBackgroundColor(Color.TRANSPARENT);
                break;
        }

        viewHolder.getRowLayout().setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Cycle through groups: NONE -> RED -> BLUE -> NONE
                if (customUsageStats.group == CustomUsageStats.Group.NONE) {
                    customUsageStats.group = CustomUsageStats.Group.RED;
                } else if (customUsageStats.group == CustomUsageStats.Group.RED) {
                    customUsageStats.group = CustomUsageStats.Group.BLUE;
                } else {
                    customUsageStats.group = CustomUsageStats.Group.NONE;
                }
                notifyItemChanged(position);
                if (mOnGroupChangeListener != null) {
                    mOnGroupChangeListener.onGroupChanged(customUsageStats);
                }
            }
        });
    }

    private String formatMillis(long millis) {
        long seconds = millis / 1000;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    @Override
    public int getItemCount() {
        return mCustomUsageStatsList.size();
    }

    public void setCustomUsageStatsList(List<CustomUsageStats> customUsageStats) {
        mCustomUsageStatsList = customUsageStats;
    }

    public void setAggregatedTimes(Map<String, Long> aggregatedTimes) {
        mAggregatedTimes = aggregatedTimes;
    }

    public List<CustomUsageStats> getCustomUsageStatsList() {
        return mCustomUsageStatsList;
    }
}
