package com.example.android.appusagestatistics;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AppBlockService extends Service {

    private static final String TAG = "AppBlockService";
    private static final String CHANNEL_ID = "AppBlockServiceChannel";
    private static final String PREFS_NAME = "AppGroups";
    private static final String PREF_INTERVAL = "stats_interval";
    private static final long CHECK_INTERVAL = 500;
    private Handler mHandler = new Handler(Looper.getMainLooper());
    private static Set<String> sBlockedPackages = new HashSet<>();
    private static Set<String> sBluePackages = new HashSet<>();
    private static boolean sOutrightBlock = true;
    
    private String mCurrentForegroundPackage = null;
    private long mLastBlockToastTime = 0;
    
    private Runnable mBlockTimerTask = null;
    private String mTimerPackage = null;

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
        
        // Initial foreground app detection
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        mCurrentForegroundPackage = getInitialForegroundPackage(usm);
        
        mHandler.post(mCheckTask);
        return START_STICKY;
    }

    private String getInitialForegroundPackage(UsageStatsManager usm) {
        long time = System.currentTimeMillis();
        List<UsageStats> appList = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                time - 1000 * 60 * 60, time);
        
        if (appList != null && !appList.isEmpty()) {
            UsageStats lastStats = null;
            for (UsageStats usageStats : appList) {
                if (lastStats == null || usageStats.getLastTimeUsed() > lastStats.getLastTimeUsed()) {
                    lastStats = usageStats;
                }
            }
            if (lastStats != null) {
                return lastStats.getPackageName();
            }
        }
        return null;
    }

    private void checkForegroundApp() {
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        long time = System.currentTimeMillis();
        
        String previousPackage = mCurrentForegroundPackage;
        UsageEvents events = usm.queryEvents(time - 2000, time);
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                mCurrentForegroundPackage = event.getPackageName();
            }
        }

        if (mCurrentForegroundPackage != null && !mCurrentForegroundPackage.equals(previousPackage)) {
            if (mBlockTimerTask != null) {
                mHandler.removeCallbacks(mBlockTimerTask);
                mBlockTimerTask = null;
                mTimerPackage = null;
                Log.d(TAG, "Cancelled block timer - app changed from " + previousPackage + " to " + mCurrentForegroundPackage);
            }
        }

        if (mCurrentForegroundPackage != null && sBlockedPackages.contains(mCurrentForegroundPackage)) {
            if (mCurrentForegroundPackage.equals(getPackageName()) || isHomeApp(mCurrentForegroundPackage)) {
                return;
            }

            if (sOutrightBlock) {
                blockApp(mCurrentForegroundPackage, "This app is in your restricted list.");
            } else {
                checkDynamicBlock(usm, mCurrentForegroundPackage);
            }
        }
    }

    private boolean isHomeApp(String packageName) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        ResolveInfo resolveInfo = getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        return resolveInfo != null && resolveInfo.activityInfo != null && 
               packageName.equals(resolveInfo.activityInfo.packageName);
    }

    private void checkDynamicBlock(UsageStatsManager usm, String currentApp) {
        if (mBlockTimerTask != null && currentApp.equals(mTimerPackage)) {
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int interval = prefs.getInt(PREF_INTERVAL, UsageStatsManager.INTERVAL_DAILY);
        
        long startOfInterval = getStartOfInterval(interval);
        long now = System.currentTimeMillis();

        List<UsageStats> stats = usm.queryUsageStats(interval, startOfInterval, now);
        if (stats == null) return;

        // Aggregate usage stats by package name to ensure accuracy across buckets
        Map<String, Long> aggregatedStats = new HashMap<>();
        for (UsageStats usageStats : stats) {
            String pkg = usageStats.getPackageName();
            long time = usageStats.getTotalTimeInForeground();
            if (time <= 0) continue;
            
            Long currentTotal = aggregatedStats.get(pkg);
            aggregatedStats.put(pkg, (currentTotal == null ? 0 : currentTotal) + time);
        }

        long redTotal = 0;
        long blueTotal = 0;

        for (Map.Entry<String, Long> entry : aggregatedStats.entrySet()) {
            String pkg = entry.getKey();
            long time = entry.getValue();
            if (sBlockedPackages.contains(pkg)) {
                redTotal += time;
            } else if (sBluePackages.contains(pkg)) {
                blueTotal += time;
            }
        }

        if (redTotal >= blueTotal) {
            String redStr = formatMillis(redTotal);
            String blueStr = formatMillis(blueTotal);
            String reason = String.format("Restricted (%s) >= Productive (%s)", redStr, blueStr);
            Log.i(TAG, "Dynamic blocking app: " + currentApp + " " + reason);
            blockApp(currentApp, reason);
        } else {
            long diff = blueTotal - redTotal;
            Log.d(TAG, "Starting block timer for " + currentApp + " in " + diff + "ms");
            mTimerPackage = currentApp;
            mBlockTimerTask = new Runnable() {
                @Override
                public void run() {
                    Log.i(TAG, "Block timer expired for " + currentApp);
                    blockApp(currentApp, "Usage limit reached.");
                    mBlockTimerTask = null;
                    mTimerPackage = null;
                }
            };
            mHandler.postDelayed(mBlockTimerTask, diff);
            Toast.makeText(this, "Remaining time: " + formatMillis(diff), Toast.LENGTH_SHORT).show();
        }
    }

    private String formatMillis(long millis) {
        long seconds = millis / 1000;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    private long getStartOfInterval(int interval) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);

        if (interval == UsageStatsManager.INTERVAL_WEEKLY) {
            cal.set(Calendar.DAY_OF_WEEK, cal.getFirstDayOfWeek());
        } else if (interval == UsageStatsManager.INTERVAL_MONTHLY) {
            cal.set(Calendar.DAY_OF_MONTH, 1);
        } else if (interval == UsageStatsManager.INTERVAL_YEARLY) {
            cal.set(Calendar.DAY_OF_YEAR, 1);
        }
        return cal.getTimeInMillis();
    }

    private void blockApp(String packageName, String reason) {
        long currentTime = System.currentTimeMillis();
        
        if (currentTime - mLastBlockToastTime > 1500) {
            mHandler.post(() -> Toast.makeText(getApplicationContext(), "Blocked: " + reason, Toast.LENGTH_SHORT).show());
            mLastBlockToastTime = currentTime;
        }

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
        if (mBlockTimerTask != null) {
            mHandler.removeCallbacks(mBlockTimerTask);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
