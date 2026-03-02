package com.example.android.appusagestatistics;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

public class AppBlockService extends Service {

    private static final String TAG = "AppBlockService";
    private static final String CHANNEL_ID = "AppBlockServiceChannel";
    private static final long CHECK_INTERVAL = 500; // Increased frequency for better responsiveness
    private Handler mHandler = new Handler(Looper.getMainLooper());
    private static Set<String> sBlockedPackages = new HashSet<>();

    public static void setBlockedPackages(Set<String> blockedPackages) {
        sBlockedPackages = blockedPackages;
        Log.d(TAG, "Blocked packages updated: " + sBlockedPackages);
    }

    private Runnable mCheckTask = new Runnable() {
        @Override
        public void run() {
            checkForegroundApp();
            mHandler.postDelayed(mCheckTask, CHECK_INTERVAL);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(1, getNotification());
        Log.d(TAG, "Service Created and started in foreground");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "Service onStartCommand called");
        mHandler.removeCallbacks(mCheckTask); // Prevent multiple loops
        mHandler.post(mCheckTask);
        return START_STICKY;
    }

    private void checkForegroundApp() {
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        long time = System.currentTimeMillis();
        // Look back slightly further to catch rapid switches
        List<UsageStats> appList = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                time - 1000 * 60, time);
        if (appList != null && !appList.isEmpty()) {
            SortedMap<Long, UsageStats> mySortedMap = new TreeMap<>();
            for (UsageStats usageStats : appList) {
                mySortedMap.put(usageStats.getLastTimeUsed(), usageStats);
            }
            if (!mySortedMap.isEmpty()) {
                String currentApp = mySortedMap.get(mySortedMap.lastKey()).getPackageName();
                // Log.v(TAG, "Current foreground app: " + currentApp); // Very noisy, keep commented unless debugging deep
                if (sBlockedPackages.contains(currentApp)) {
                    Log.i(TAG, "Blocking app: " + currentApp);
                    blockApp();
                }
            }
        }
    }

    private void blockApp() {
        Intent startMain = new Intent(Intent.ACTION_MAIN);
        startMain.addCategory(Intent.CATEGORY_HOME);
        startMain.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(startMain);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel serviceChannel = new NotificationChannel(
                    CHANNEL_ID,
                    "App Blocking Service Channel",
                    NotificationManager.IMPORTANCE_LOW // Low priority so it doesn't beep
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(serviceChannel);
            }
        }
    }

    private Notification getNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Focus Mode Active")
                .setContentText("Monitoring app usage to help you stay focused.")
                .setSmallIcon(R.drawable.ic_launcher) // Ensure this icon exists
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "Service Destroyed");
        super.onDestroy();
        mHandler.removeCallbacks(mCheckTask);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
