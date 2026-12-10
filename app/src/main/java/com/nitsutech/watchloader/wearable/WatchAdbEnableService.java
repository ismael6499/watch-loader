package com.nitsutech.watchloader.wearable;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.WatchLoaderApp;
import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;
import com.nitsutech.watchloader.ui.MainActivity;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Foreground service driving Watch Wi-Fi wake + ADB Wi-Fi enablement so leaving
 * {@link MainActivity} (e.g. going to Home or switching apps) never cancels or suspends the flow.
 */
public class WatchAdbEnableService extends Service {

    public static final int NOTIFICATION_ID = 4102;
    public static final int RESULT_NOTIFICATION_ID = 4103;

    private static final String ACTION_START = "com.nitsutech.watchloader.ACTION_START_WATCH_ADB";
    private static final String ACTION_CANCEL = "com.nitsutech.watchloader.ACTION_CANCEL_WATCH_ADB";
    private static final String EXTRA_NODE_ID = "node_id";
    private static final String EXTRA_TARGET_PKG = "target_pkg";
    private static final String EXTRA_INITIAL_WIFI_ON = "initial_wifi_on";

    private static final int MAX_ATTEMPTS = 10;
    private static final long RETRY_DELAY_MS = 2000L;

    private static final AtomicInteger ACTIVE_TOKEN = new AtomicInteger(0);
    private static final AtomicReference<ScheduledFuture<?>> PENDING_RETRY = new AtomicReference<>();
    private static volatile boolean serviceRunning = false;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private PowerManager.WakeLock wakeLock;
    private boolean foregroundStarted = false;

    public static void start(
            Context context,
            String nodeId,
            String targetPkg,
            @Nullable WatchStatus initialStatus) {
        Context appCtx = context.getApplicationContext();
        int token = ACTIVE_TOKEN.incrementAndGet();
        cancelPendingRetry();
        clearResultNotification(appCtx);

        boolean initialWifiOn = initialStatus != null
                && (initialStatus.wifiEnabled || initialStatus.wifiConnected);
        WatchAdbEnableBus.Phase initialPhase = initialWifiOn
                ? WatchAdbEnableBus.Phase.CONNECTING_WIFI
                : WatchAdbEnableBus.Phase.WAKING_WIFI;
        WatchAdbEnableBus.getInstance().start(nodeId, initialPhase, MAX_ATTEMPTS, initialStatus);

        Intent intent = new Intent(appCtx, WatchAdbEnableService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_NODE_ID, nodeId);
        intent.putExtra(EXTRA_TARGET_PKG, targetPkg != null ? targetPkg : "");
        intent.putExtra(EXTRA_INITIAL_WIFI_ON, initialWifiOn);
        intent.putExtra("flow_token", token);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appCtx.startForegroundService(intent);
        } else {
            appCtx.startService(intent);
        }
    }

    public static void cancel(Context context) {
        Context appCtx = context.getApplicationContext();
        ACTIVE_TOKEN.incrementAndGet();
        cancelPendingRetry();
        WatchAdbEnableBus.getInstance().cancel();

        if (serviceRunning) {
            Intent intent = new Intent(appCtx, WatchAdbEnableService.class);
            intent.setAction(ACTION_CANCEL);
            try {
                appCtx.startService(intent);
            } catch (Exception ignored) {
            }
        }
    }

    public static void clearResultNotification(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(RESULT_NOTIFICATION_ID);
        }
    }

    private static void cancelPendingRetry() {
        ScheduledFuture<?> future = PENDING_RETRY.getAndSet(null);
        if (future != null) {
            future.cancel(false);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchLoader:WatchAdbEnable");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        serviceRunning = true;
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_CANCEL.equals(action)) {
            if (!foregroundStarted) {
                ensureForeground(getString(R.string.remote_adb_enabling));
            }
            stopServiceCleanly(startId);
            return START_NOT_STICKY;
        }

        if (intent == null || !ACTION_START.equals(action)) {
            stopServiceCleanly(startId);
            return START_NOT_STICKY;
        }

        int flowToken = intent.getIntExtra("flow_token", -1);
        String nodeId = intent.getStringExtra(EXTRA_NODE_ID);
        String targetPkg = intent.getStringExtra(EXTRA_TARGET_PKG);
        boolean initialWifiOn = intent.getBooleanExtra(EXTRA_INITIAL_WIFI_ON, false);

        String initialText = getString(
                initialWifiOn ? R.string.remote_adb_connecting_wifi : R.string.remote_adb_waking_wifi,
                1,
                MAX_ATTEMPTS);
        ensureForeground(initialText);

        if (flowToken != ACTIVE_TOKEN.get() || nodeId == null || nodeId.isEmpty()) {
            stopServiceCleanly(startId);
            return START_NOT_STICKY;
        }

        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(3 * 60 * 1000L);
        }

        final String safePkg = targetPkg != null ? targetPkg : "";
        scheduler.execute(() -> runAttempt(1, flowToken, nodeId, safePkg, initialWifiOn, startId));
        return START_NOT_STICKY;
    }

    private void runAttempt(
            int attempt,
            int flowToken,
            String nodeId,
            String targetPkg,
            boolean lastSawWifiOn,
            int startId) {
        if (flowToken != ACTIVE_TOKEN.get()) {
            stopServiceCleanly(startId);
            return;
        }

        WatchAdbEnableBus.Phase phase = lastSawWifiOn
                ? WatchAdbEnableBus.Phase.CONNECTING_WIFI
                : WatchAdbEnableBus.Phase.WAKING_WIFI;
        WatchAdbEnableBus.getInstance().update(phase, attempt, MAX_ATTEMPTS, nodeId, null);
        updateNotification(getString(
                lastSawWifiOn ? R.string.remote_adb_connecting_wifi : R.string.remote_adb_waking_wifi,
                attempt,
                MAX_ATTEMPTS));

        WatchStatus latestStatus;
        if (attempt == 1 || !lastSawWifiOn) {
            WatchControlResult wifiRes = PhoneWearBridge.sendControlCommand(
                    this, nodeId, WatchProtocol.CMD_ENABLE_WIFI, targetPkg);
            latestStatus = wifiRes.status;
        } else {
            PhoneWearBridge.WatchSnapshot pollSnapshot =
                    PhoneWearBridge.fetchWatchSnapshot(this, nodeId, targetPkg);
            latestStatus = pollSnapshot.watchStatus;
            if (latestStatus != null && !latestStatus.wifiEnabled && !latestStatus.wifiConnected) {
                WatchControlResult wakeAgain = PhoneWearBridge.sendControlCommand(
                        this, nodeId, WatchProtocol.CMD_ENABLE_WIFI, targetPkg);
                if (wakeAgain.status != null) {
                    latestStatus = wakeAgain.status;
                }
            }
        }

        if (flowToken != ACTIVE_TOKEN.get()) {
            stopServiceCleanly(startId);
            return;
        }

        boolean nextSawWifiOn = lastSawWifiOn;
        if (latestStatus != null) {
            nextSawWifiOn = latestStatus.wifiEnabled || latestStatus.wifiConnected;
        }

        if (latestStatus != null && latestStatus.adbWifiEnabled) {
            finishFlow(flowToken, true, latestStatus, "", startId);
            return;
        }

        boolean wifiReady = latestStatus != null
                && latestStatus.wifiConnected
                && !latestStatus.wifiIp.isEmpty();

        if (!wifiReady) {
            WatchAdbEnableBus.Phase retryPhase = nextSawWifiOn
                    ? WatchAdbEnableBus.Phase.CONNECTING_WIFI
                    : WatchAdbEnableBus.Phase.WAKING_WIFI;
            WatchAdbEnableBus.getInstance().update(retryPhase, attempt, MAX_ATTEMPTS, nodeId, latestStatus);
            updateNotification(getString(
                    nextSawWifiOn ? R.string.remote_adb_connecting_wifi : R.string.remote_adb_waking_wifi,
                    attempt,
                    MAX_ATTEMPTS));

            if (attempt < MAX_ATTEMPTS) {
                final boolean carryWifiOn = nextSawWifiOn;
                ScheduledFuture<?> future = scheduler.schedule(
                        () -> runAttempt(attempt + 1, flowToken, nodeId, targetPkg, carryWifiOn, startId),
                        RETRY_DELAY_MS,
                        TimeUnit.MILLISECONDS);
                ScheduledFuture<?> previous = PENDING_RETRY.getAndSet(future);
                if (previous != null) {
                    previous.cancel(false);
                }
                if (flowToken != ACTIVE_TOKEN.get()) {
                    cancelPendingRetry();
                    stopServiceCleanly(startId);
                }
            } else {
                finishFlow(flowToken, false, latestStatus, getString(R.string.remote_adb_retry_failed), startId);
            }
            return;
        }

        WatchAdbEnableBus.getInstance().update(
                WatchAdbEnableBus.Phase.ENABLING_ADB, attempt, MAX_ATTEMPTS, nodeId, latestStatus);
        updateNotification(getString(R.string.remote_adb_enabling));

        WatchControlResult adbRes = PhoneWearBridge.sendControlCommand(
                this, nodeId, WatchProtocol.CMD_ENABLE_ADB_WIFI, targetPkg);
        if (flowToken != ACTIVE_TOKEN.get()) {
            stopServiceCleanly(startId);
            return;
        }

        if (adbRes.success) {
            finishFlow(flowToken, true, adbRes.status, "", startId);
        } else {
            finishFlow(flowToken, false, adbRes.status, adbRes.errorMessage, startId);
        }
    }

    private void finishFlow(
            int flowToken,
            boolean success,
            @Nullable WatchStatus finalStatus,
            String errorMessage,
            int startId) {
        if (flowToken != ACTIVE_TOKEN.get()) {
            stopServiceCleanly(startId);
            return;
        }
        WatchAdbEnableBus.getInstance().finish(success, finalStatus, errorMessage);
        if (!WatchAdbEnableBus.getInstance().isUiInForeground()) {
            postBackgroundResultNotification(success, finalStatus, errorMessage);
        }
        stopServiceCleanly(startId);
    }

    private void ensureForeground(String contentText) {
        Notification notif = buildProgressNotification(contentText);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }
        foregroundStarted = true;
    }

    private void updateNotification(String contentText) {
        if (!foregroundStarted) {
            return;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildProgressNotification(contentText));
        }
    }

    private Notification buildProgressNotification(String contentText) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this,
                NOTIFICATION_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent cancelIntent = new Intent(this, WatchAdbEnableService.class);
        cancelIntent.setAction(ACTION_CANCEL);
        PendingIntent cancelPending = PendingIntent.getService(
                this,
                NOTIFICATION_ID + 10,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, WatchLoaderApp.CHANNEL_CONTROL_ID)
                .setSmallIcon(R.drawable.ic_adb)
                .setContentTitle(getString(R.string.notif_adb_enabling_title))
                .setContentText(contentText)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, getString(R.string.btn_cancel_adb_enable), cancelPending)
                .build();
    }

    private void postBackgroundResultNotification(
            boolean success,
            @Nullable WatchStatus finalStatus,
            String errorMessage) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this,
                RESULT_NOTIFICATION_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title;
        String text;
        if (success) {
            title = getString(R.string.notif_adb_ready_title);
            if (finalStatus != null && !finalStatus.wifiIp.isEmpty() && finalStatus.adbWifiPort > 0) {
                text = getString(
                        R.string.remote_adb_on_endpoint,
                        finalStatus.wifiIp + ":" + finalStatus.adbWifiPort);
            } else {
                text = getString(R.string.notif_adb_ready_open);
            }
        } else {
            title = getString(R.string.notif_adb_failed_title);
            text = (errorMessage != null && !errorMessage.isEmpty())
                    ? errorMessage
                    : getString(R.string.remote_adb_retry_failed);
        }

        Notification notif = new NotificationCompat.Builder(this, WatchLoaderApp.CHANNEL_CONTROL_ID)
                .setSmallIcon(R.drawable.ic_adb)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openPending)
                .setAutoCancel(true)
                .build();
        nm.notify(RESULT_NOTIFICATION_ID, notif);
    }

    private void stopServiceCleanly(int startId) {
        serviceRunning = false;
        releaseWakeLock();
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foregroundStarted = false;
        }
        stopSelf(startId);
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    public void onDestroy() {
        serviceRunning = false;
        cancelPendingRetry();
        releaseWakeLock();
        scheduler.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
