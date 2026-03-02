package com.example.android.appusagestatistics;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

public class AppBlockService extends Service {

    private static final String TAG = "AppBlockService";
    private static final String CHANNEL_ID = "AppBlockServiceChannel";
    private static final String PREFS_NAME = "AppGroups";
    private static final long CHECK_INTERVAL = 500;
    private Handler mHandler = new Handler(Looper.getMainLooper());
    private static Set<String> sBlockedPackages = new HashSet<>();
    private static Set<String> sBluePackages = new HashSet<>();
    private static boolean sOutrightBlock = true;

    public static void setBlockedPackages(Set<String> blockedPackages) {
        sBlockedPackages = blockedPackages;
        Log.d(TAG, "Blocked packages updated: " + sBlockedPackages);
    }

    public static void setBluePackages(Set<String> bluePackages) {
        sBluePackages = bluePackages;
    }

    public static void setOutrightBlock(boolean outrightBlock) {
        sOutrightBlock = outrightBlock;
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
        loadSettings();
        createNotificationChannel();
        startForeground(1, getNotification());
        Log.d(TAG, "Service Created and started in foreground");
    }

    private void loadSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        Set<String> blocked = prefs.getStringSet("blocked_packages", null);
        if (blocked != null) sBlockedPackages = new HashSet<>(blocked);
        
        Set<String> blue = prefs.getStringSet("blue_packages", null);
        if (blue != null) sBluePackages = new HashSet<>(blue);
        
        sOutrightBlock = prefs.getBoolean("outright_block", true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "Service onStartCommand called");
        mHandler.removeCallbacks(mCheckTask);
        mHandler.post(mCheckTask);
        return START_STICKY;
    }

    private void checkForegroundApp() {
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        long time = System.currentTimeMillis();
        List<UsageStats> appList = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                time - 1000 * 60, time);
        
        if (appList != null && !appList.isEmpty()) {
            SortedMap<Long, UsageStats> mySortedMap = new TreeMap<>();
            for (UsageStats usageStats : appList) {
                mySortedMap.put(usageStats.getLastTimeUsed(), usageStats);
            }
            if (!mySortedMap.isEmpty()) {
                String currentApp = mySortedMap.get(mySortedMap.lastKey()).getPackageName();
                if (sBlockedPackages.contains(currentApp)) {
                    if (sOutrightBlock) {
                        Log.i(TAG, "Outright blocking app: " + currentApp);
                        blockApp();
                    } else {
                        checkDynamicBlock(usm, currentApp);
                    }
                }
            }
        }
    }

    private void checkDynamicBlock(UsageStatsManager usm, String currentApp) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long startOfDay = cal.getTimeInMillis();
        long endOfDay = System.currentTimeMillis();

        List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startOfDay, endOfDay);
        if (stats == null) return;

        long redTotal = 0;
        long blueTotal = 0;

        for (UsageStats usageStats : stats) {
            String pkg = usageStats.getPackageName();
            if (sBlockedPackages.contains(pkg)) {
                redTotal += usageStats.getTotalTimeInForeground();
            } else if (sBluePackages.contains(pkg)) {
                blueTotal += usageStats.getTotalTimeInForeground();
            }
        }

        if (redTotal >= blueTotal) {
            Log.i(TAG, "Dynamic blocking app: " + currentApp + " (Red: " + redTotal + " >= Blue: " + blueTotal + ")");
            blockApp();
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
                    NotificationManager.IMPORTANCE_LOW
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
                .setSmallIcon(R.drawable.ic_launcher)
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
