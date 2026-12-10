package com.nitsutech.watchloader.shortcut;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.WatchLoaderApp;
import com.nitsutech.watchloader.agent.WatchAgentBus;
import com.nitsutech.watchloader.agent.WatchAgentController;
import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.wearable.PhoneControlHelper;
import com.nitsutech.watchloader.wearable.PhoneWearBridge;
import com.nitsutech.watchloader.wearable.WatchAdbEnableBus;
import com.nitsutech.watchloader.wearable.WatchAdbEnableService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Short-lived foreground service executing watch and combined Phone+Watch ADB Wi-Fi
 * shortcut toggles off the main thread so translucent shortcut launches stay instant and reliable.
 */
public class WatchShortcutService extends Service {

    private static final int NOTIFICATION_ID = 4105;
    private static final String EXTRA_SHORTCUT_ACTION = "shortcut_action";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static void enqueue(Context context, String action) {
        Context appCtx = context.getApplicationContext();
        Intent intent = new Intent(appCtx, WatchShortcutService.class);
        intent.putExtra(EXTRA_SHORTCUT_ACTION, action);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appCtx.startForegroundService(intent);
        } else {
            appCtx.startService(intent);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notif = new NotificationCompat.Builder(this, WatchLoaderApp.CHANNEL_CONTROL_ID)
                .setSmallIcon(R.drawable.ic_adb)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.shortcut_toggling_notif))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        String action = intent != null ? intent.getStringExtra(EXTRA_SHORTCUT_ACTION) : null;
        executor.execute(() -> {
            try {
                handleAction(action);
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf(startId);
            }
        });
        return START_NOT_STICKY;
    }

    private void handleAction(@Nullable String action) {
        if (ShortcutActionActivity.ACTION_TOGGLE_WATCH_ADB.equals(action)) {
            toggleWatchOnly();
        } else if (ShortcutActionActivity.ACTION_TOGGLE_BOTH_ADB.equals(action)) {
            toggleBoth();
        }
    }

    private void toggleWatchOnly() {
        if (WatchAdbEnableBus.getInstance().getSnapshot().active) {
            WatchAdbEnableService.cancel(this);
            WatchAgentController.onManualWatchAdbDisabled(this);
            showToast(getString(R.string.shortcut_watch_adb_cancelled));
            return;
        }

        PhoneWearBridge.WatchSnapshot snap = PhoneWearBridge.fetchWatchSnapshot(this, "", "");
        if (snap.selectedNode == null || !snap.watchAppInstalled || snap.watchStatus == null) {
            showToast(getString(R.string.toast_watch_not_ready));
            return;
        }
        String nodeId = snap.selectedNode.getId();
        if (snap.watchStatus.adbWifiEnabled) {
            WatchControlResult res = PhoneWearBridge.sendControlCommand(
                    this, nodeId, WatchProtocol.CMD_DISABLE_ADB_WIFI, "");
            if (res.success) {
                WatchAgentController.onManualWatchAdbDisabled(this);
                showToast(getString(R.string.shortcut_watch_adb_disabled));
            } else {
                showToast(res.errorMessage.isEmpty()
                        ? getString(R.string.shortcut_watch_toggle_failed)
                        : res.errorMessage);
            }
        } else {
            if (!snap.watchStatus.hasWriteSecureSettings) {
                showToast(getString(R.string.secure_perm_missing));
                return;
            }
            WatchAdbEnableService.start(this, nodeId, "", snap.watchStatus);
            showToast(getString(R.string.shortcut_watch_adb_enabling));
        }
        WatchAgentBus.getInstance().notifyChanged();
    }

    private void toggleBoth() {
        boolean phoneOn = PhoneControlHelper.isAdbWifiEnabled(this);
        boolean watchEnabling = WatchAdbEnableBus.getInstance().getSnapshot().active;
        PhoneWearBridge.WatchSnapshot snap = PhoneWearBridge.fetchWatchSnapshot(this, "", "");
        boolean watchReachable = snap.selectedNode != null
                && snap.watchAppInstalled
                && snap.watchStatus != null;
        boolean watchOn = watchEnabling || (watchReachable && snap.watchStatus.adbWifiEnabled);

        boolean targetEnable = !(phoneOn && watchOn);

        String phoneError = "";
        if (phoneOn != targetEnable) {
            phoneError = PhoneControlHelper.setAdbWifiEnabled(this, targetEnable);
        }

        if (!watchReachable) {
            WatchAgentBus.getInstance().notifyChanged();
            if (!phoneError.isEmpty()) {
                showToast(phoneError);
            } else {
                showToast(getString(targetEnable
                        ? R.string.shortcut_both_phone_only_on
                        : R.string.shortcut_both_phone_only_off));
            }
            return;
        }

        String nodeId = snap.selectedNode.getId();
        if (targetEnable) {
            if (!watchOn) {
                if (!snap.watchStatus.hasWriteSecureSettings) {
                    WatchAgentBus.getInstance().notifyChanged();
                    showToast(getString(R.string.secure_perm_missing));
                    return;
                }
                WatchAdbEnableService.start(this, nodeId, "", snap.watchStatus);
            }
            WatchAgentBus.getInstance().notifyChanged();
            showToast(phoneError.isEmpty()
                    ? getString(R.string.shortcut_both_adb_enabling)
                    : phoneError);
        } else {
            if (watchEnabling) {
                WatchAdbEnableService.cancel(this);
            }
            boolean watchDisabled = true;
            if (snap.watchStatus.adbWifiEnabled) {
                WatchControlResult res = PhoneWearBridge.sendControlCommand(
                        this, nodeId, WatchProtocol.CMD_DISABLE_ADB_WIFI, "");
                watchDisabled = res.success;
                if (res.success) {
                    WatchAgentController.onManualWatchAdbDisabled(this);
                }
            }
            WatchAgentBus.getInstance().notifyChanged();
            if (!phoneError.isEmpty()) {
                showToast(phoneError);
            } else if (watchDisabled) {
                showToast(getString(R.string.shortcut_both_adb_disabled));
            } else {
                showToast(getString(R.string.shortcut_watch_toggle_failed));
            }
        }
    }

    private void showToast(String message) {
        mainHandler.post(() -> Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
