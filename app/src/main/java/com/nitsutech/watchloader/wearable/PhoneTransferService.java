package com.nitsutech.watchloader.wearable;

import android.app.Notification;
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
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WifiPrepareResponse;
import com.nitsutech.watchloader.data.StagedPackage;
import com.nitsutech.watchloader.data.TransferHistoryRepository;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground service keeping APK transfers alive via Wi-Fi TCP (primary) or Bluetooth fallback.
 */
public class PhoneTransferService extends Service {

    private static final int NOTIFICATION_ID = 4101;
    private static final String EXTRA_NODE_ID = "node_id";
    private static final String EXTRA_FILE_PATH = "file_path";
    private static final String EXTRA_METADATA_JSON = "metadata_json";
    private static final String EXTRA_USE_WIFI = "use_wifi";

    private static volatile AtomicBoolean activeCancelFlag;
    private static volatile PhoneWearBridge.SocketHolder activeSocketHolder;
    private static volatile PhoneWearBridge.ChannelHolder activeChannelHolder;
    private static volatile String activeNodeId = "";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wakeLock;

    public static void startTransfer(Context context, String nodeId, StagedPackage staged, boolean useWifi) {
        Intent intent = new Intent(context, PhoneTransferService.class);
        intent.putExtra(EXTRA_NODE_ID, nodeId);
        intent.putExtra(EXTRA_FILE_PATH, staged.file.getAbsolutePath());
        intent.putExtra(EXTRA_METADATA_JSON, staged.metadata.toJsonString());
        intent.putExtra(EXTRA_USE_WIFI, useWifi);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void cancelActiveTransfer(Context context, String fallbackNodeId) {
        Context appCtx = context.getApplicationContext();
        AtomicBoolean flag = activeCancelFlag;
        if (flag != null) {
            flag.set(true);
        }
        PhoneWearBridge.SocketHolder holder = activeSocketHolder;
        if (holder != null) {
            holder.closeQuietly();
        }
        PhoneWearBridge.ChannelHolder chHolder = activeChannelHolder;
        if (chHolder != null) {
            chHolder.closeQuietly(appCtx);
        }
        TransferStateBus bus = TransferStateBus.getInstance();
        String node = !activeNodeId.isEmpty()
                ? activeNodeId
                : (!bus.getActiveNodeId().isEmpty() ? bus.getActiveNodeId() : fallbackNodeId);
        if (node != null && !node.isEmpty()) {
            PhoneWearBridge.sendCancelTransfer(appCtx, node);
        }
        TransferStateBus.Snapshot snap = bus.getSnapshot();
        if (snap.isBusy()) {
            InstallResult cancelledResult = new InstallResult(
                    snap.transferId,
                    "",
                    "",
                    "",
                    0L,
                    -1,
                    WatchProtocol.STATUS_KEY_CANCELLED,
                    "Cancelled",
                    false,
                    System.currentTimeMillis()
            );
            bus.onInstallResult(cancelledResult);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchLoader:PhoneTransfer");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String nodeId = intent.getStringExtra(EXTRA_NODE_ID);
        String filePath = intent.getStringExtra(EXTRA_FILE_PATH);
        String metaJson = intent.getStringExtra(EXTRA_METADATA_JSON);
        boolean useWifi = intent.getBooleanExtra(EXTRA_USE_WIFI, true);

        TransferMetadata metadata;
        try {
            metadata = TransferMetadata.fromJsonString(metaJson);
        } catch (IOException e) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        String displayLabel = metadata.appLabel.isEmpty() ? metadata.fileName : metadata.appLabel;
        Notification notif = buildNotification(displayLabel);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(10 * 60 * 1000L);
        }

        AtomicBoolean cancelled = new AtomicBoolean(false);
        PhoneWearBridge.SocketHolder socketHolder = new PhoneWearBridge.SocketHolder();
        PhoneWearBridge.ChannelHolder channelHolder = new PhoneWearBridge.ChannelHolder();
        activeCancelFlag = cancelled;
        activeSocketHolder = socketHolder;
        activeChannelHolder = channelHolder;
        activeNodeId = nodeId;
        TransferStateBus.getInstance().setActiveNodeId(nodeId);

        executor.execute(() -> {
            TransferStateBus bus = TransferStateBus.getInstance();
            try {
                StagedPackage staged = new StagedPackage(new File(filePath), metadata, null);
                if (useWifi) {
                    bus.updateLocalPhase(
                            TransferStateBus.Phase.PREPARING_WIFI,
                            metadata.transferId,
                            0L,
                            metadata.totalBytes);
                    WifiPrepareResponse endpoint = PhoneWearBridge.prepareWifiUpload(this, nodeId, metadata);
                    if (cancelled.get()) {
                        throw new IOException("Transfer cancelled");
                    }
                    if (!endpoint.ready) {
                        String msg = endpoint.errorMessage.isEmpty()
                                ? "Watch Wi-Fi unavailable"
                                : endpoint.errorMessage;
                        throw new IOException(msg);
                    }
                    PhoneWearBridge.sendWifiPackage(
                            endpoint,
                            staged,
                            cancelled,
                            socketHolder,
                            (sent, total) -> bus.updateLocalPhase(
                                    TransferStateBus.Phase.SENDING_FILE, metadata.transferId, sent, total));
                } else {
                    bus.updateLocalPhase(
                            TransferStateBus.Phase.OPENING_CHANNEL,
                            metadata.transferId,
                            0L,
                            metadata.totalBytes);
                    PhoneWearBridge.sendBluetoothPackage(
                            this,
                            nodeId,
                            staged,
                            cancelled,
                            channelHolder,
                            (sent, total) -> bus.updateLocalPhase(
                                    TransferStateBus.Phase.SENDING_FILE, metadata.transferId, sent, total));
                }
                bus.onStreamSent(metadata.transferId, metadata.totalBytes);
            } catch (IOException e) {
                boolean wasCancelled = cancelled.get();
                InstallResult failure = new InstallResult(
                        metadata.transferId,
                        metadata.packageName,
                        displayLabel,
                        metadata.versionName,
                        metadata.versionCode,
                        -1,
                        wasCancelled ? WatchProtocol.STATUS_KEY_CANCELLED : WatchProtocol.STATUS_KEY_TRANSFER_FAILED,
                        e.getMessage() != null ? e.getMessage() : "",
                        false,
                        System.currentTimeMillis()
                );
                if (!wasCancelled) {
                    new TransferHistoryRepository(this).add(failure);
                }
                bus.onInstallResult(failure);
            } finally {
                if (activeCancelFlag == cancelled) {
                    activeCancelFlag = null;
                    activeSocketHolder = null;
                    activeChannelHolder = null;
                    activeNodeId = "";
                }
                releaseWakeLock();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf(startId);
            }
        });

        return START_NOT_STICKY;
    }

    private Notification buildNotification(String label) {
        return new NotificationCompat.Builder(this, WatchLoaderApp.CHANNEL_TRANSFER_ID)
                .setSmallIcon(R.drawable.ic_upload)
                .setContentTitle(getString(R.string.notif_sending_title))
                .setContentText(getString(R.string.notif_sending_text, label))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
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
        releaseWakeLock();
        executor.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
