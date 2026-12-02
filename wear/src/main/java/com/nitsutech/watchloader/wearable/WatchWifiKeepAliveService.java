package com.nitsutech.watchloader.wearable;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.WatchWearApp;

/**
 * Lightweight foreground service holding a Wi-Fi NetworkRequest and WifiLock while
 * Watch ADB Wi-Fi or manual Wake Wi-Fi is active, preventing Wear OS from sleeping Wi-Fi
 * and killing adbd mid-session.
 */
public class WatchWifiKeepAliveService extends Service {

    private static final int NOTIFICATION_ID = 5301;
    private static final String ACTION_START = "com.nitsutech.watchloader.WIFI_KEEPALIVE_START";
    private static final String ACTION_STOP = "com.nitsutech.watchloader.WIFI_KEEPALIVE_STOP";
    private static final String ACTION_STOP_WITH_ADB = "com.nitsutech.watchloader.WIFI_KEEPALIVE_STOP_ADB";

    private WatchWifiHelper.WifiLease wifiLease;
    private PowerManager.WakeLock wakeLock;

    public static void start(Context context) {
        Intent intent = new Intent(context, WatchWifiKeepAliveService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, WatchWifiKeepAliveService.class);
        context.stopService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchLoader:WifiKeepAlive");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action) || ACTION_STOP_WITH_ADB.equals(action)) {
            if (ACTION_STOP_WITH_ADB.equals(action) && WatchWifiHelper.hasWriteSecureSettings(this)) {
                try {
                    ContentResolver cr = getContentResolver();
                    Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
                    Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 0);
                    WatchWifiHelper.clearCachedAdbPort();
                } catch (Exception ignored) {
                }
            }
            WatchWifiHelper.setPersistentWifiActive(this, false);
            releaseResources();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        Intent stopIntent = new Intent(this, WatchWifiKeepAliveService.class);
        stopIntent.setAction(ACTION_STOP_WITH_ADB);
        PendingIntent stopPending = PendingIntent.getService(
                this,
                NOTIFICATION_ID,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notif = new NotificationCompat.Builder(this, WatchWearApp.CHANNEL_TRANSFER_ID)
                .setSmallIcon(R.drawable.ic_watch_download)
                .setContentTitle(getString(R.string.wear_notif_keepalive_title))
                .setContentText(getString(R.string.wear_notif_keepalive_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, getString(R.string.wear_btn_stop_wifi), stopPending)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(30 * 60 * 1000L);
        }
        if (wifiLease == null) {
            wifiLease = WatchWifiHelper.holdWifiNetworkAsync(this);
        }
        return START_STICKY;
    }

    private void releaseResources() {
        if (wifiLease != null) {
            wifiLease.release();
            wifiLease = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    public void onDestroy() {
        releaseResources();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
