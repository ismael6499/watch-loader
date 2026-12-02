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

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.ChannelClient;
import com.google.android.gms.wearable.Wearable;
import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.WatchWearApp;
import com.nitsutech.watchloader.common.FormatUtils;
import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WifiPrepareResponse;
import com.nitsutech.watchloader.installer.InstallResultReceiver;
import com.nitsutech.watchloader.installer.WearPackageInstaller;
import com.nitsutech.watchloader.installer.WearStorageCleanup;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground service keeping the watch awake while receiving an APK over Wi-Fi TCP (primary)
 * or Wearable ChannelClient Bluetooth (fallback).
 */
public class WatchTransferService extends Service {

    private static final int NOTIFICATION_ID = 5101;
    private static final int BUFFER_SIZE = 32 * 1024;
    private static final long PROGRESS_THROTTLE_MS = 300L;
    private static final int WIFI_ACCEPT_TIMEOUT_MS = 45_000;
    private static final int WIFI_READ_TIMEOUT_MS = 30_000;

    private static final String ACTION_BLUETOOTH_CHANNEL = "com.nitsutech.watchloader.BT_CHANNEL";
    private static final String ACTION_WIFI_ACCEPT = "com.nitsutech.watchloader.WIFI_ACCEPT";
    private static final String EXTRA_CHANNEL = "wear_channel";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ExecutorService CANCEL_EXECUTOR = Executors.newSingleThreadExecutor();
    private static volatile PendingWifiSession activeWifiSession;
    private static volatile ChannelClient.Channel activeBtChannel;
    private static volatile AtomicBoolean activeBtCancelled;
    private static volatile TransferMetadata activeMeta;
    private static volatile String activeSourceNodeId = "";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wakeLock;

    static final class PendingWifiSession {
        final String sourceNodeId;
        final String token;
        final TransferMetadata expectedMetadata;
        final ServerSocket serverSocket;
        final WatchWifiHelper.WifiLease wifiLease;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        volatile Socket clientSocket;

        PendingWifiSession(
                String sourceNodeId,
                String token,
                TransferMetadata expectedMetadata,
                ServerSocket serverSocket,
                WatchWifiHelper.WifiLease wifiLease) {
            this.sourceNodeId = sourceNodeId;
            this.token = token;
            this.expectedMetadata = expectedMetadata;
            this.serverSocket = serverSocket;
            this.wifiLease = wifiLease;
        }

        void closeResources() {
            if (clientSocket != null) {
                try {
                    clientSocket.close();
                } catch (IOException ignored) {
                }
            }
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            if (wifiLease != null) {
                wifiLease.release();
            }
        }
    }

    public static WifiPrepareResponse prepareWifiSession(
            Context context,
            String sourceNodeId,
            TransferMetadata expectedMetadata) {
        if (WatchStateBus.getInstance().getSnapshot().isBusy()) {
            return new WifiPrepareResponse(false, "", -1, "", "Watch is busy with another transfer");
        }
        cancelAllActive(context, null);

        WatchWifiHelper.WifiLease lease = WatchWifiHelper.acquireWifiLease(context, 12_000L);
        if (lease == null || lease.ipAddress.isEmpty()) {
            return new WifiPrepareResponse(
                    false, "", -1, "",
                    "Watch Wi-Fi is disconnected or unavailable");
        }

        try {
            ServerSocket serverSocket = new ServerSocket(0);
            serverSocket.setSoTimeout(WIFI_ACCEPT_TIMEOUT_MS);
            byte[] tokenBytes = new byte[16];
            RANDOM.nextBytes(tokenBytes);
            String token = FormatUtils.bytesToHex(tokenBytes);

            PendingWifiSession session = new PendingWifiSession(
                    sourceNodeId, token, expectedMetadata, serverSocket, lease);
            activeWifiSession = session;

            Intent intent = new Intent(context, WatchTransferService.class);
            intent.setAction(ACTION_WIFI_ACCEPT);
            context.startForegroundService(intent);

            return new WifiPrepareResponse(
                    true, lease.ipAddress, serverSocket.getLocalPort(), token, "");
        } catch (Exception e) {
            lease.release();
            return new WifiPrepareResponse(
                    false, "", -1, "",
                    e.getMessage() != null ? e.getMessage() : "Unable to start Wi-Fi receiver");
        }
    }

    public static void cancelAllActive(Context context, String notifyNodeId) {
        Context appCtx = context.getApplicationContext();

        PendingWifiSession wifiSession = activeWifiSession;
        if (wifiSession != null) {
            activeWifiSession = null;
            wifiSession.cancelled.set(true);
            wifiSession.closeResources();
        }

        AtomicBoolean btFlag = activeBtCancelled;
        if (btFlag != null) {
            btFlag.set(true);
        }
        ChannelClient.Channel btChannel = activeBtChannel;
        if (btChannel != null) {
            activeBtChannel = null;
            try {
                Wearable.getChannelClient(appCtx).close(btChannel);
            } catch (Exception ignored) {
            }
        }

        WearPackageInstaller.abandonActiveSession(appCtx);
        InstallResultReceiver.cancelConfirmationNotification(appCtx);

        TransferMetadata meta = activeMeta;
        if (meta == null && wifiSession != null) {
            meta = wifiSession.expectedMetadata;
        }
        if (meta != null) {
            WearStorageCleanup.deleteTransferArtifacts(appCtx, meta.transferId);
        } else {
            WearStorageCleanup.clearAllIncoming(appCtx);
        }

        String targetNode = (notifyNodeId != null && !notifyNodeId.isEmpty())
                ? notifyNodeId
                : activeSourceNodeId;

        WatchStateBus.Snapshot snap = WatchStateBus.getInstance().getSnapshot();
        if (snap.stage != WatchStateBus.Stage.IDLE) {
            String label = meta != null && !meta.appLabel.isEmpty()
                    ? meta.appLabel
                    : snap.packageLabel;
            InstallResult cancelledResult = new InstallResult(
                    meta != null ? meta.transferId : "",
                    meta != null ? meta.packageName : "",
                    label,
                    meta != null ? meta.versionName : "",
                    meta != null ? meta.versionCode : 0L,
                    -1,
                    WatchProtocol.STATUS_KEY_CANCELLED,
                    "Cancelled",
                    false,
                    System.currentTimeMillis()
            );
            WatchStateBus.getInstance().onCompleted(cancelledResult);
            CANCEL_EXECUTOR.execute(() -> WatchWearMessenger.sendResult(appCtx, targetNode, cancelledResult));
        }
        activeMeta = null;
    }

    public static void startReceiving(Context context, ChannelClient.Channel channel) {
        Intent intent = new Intent(context, WatchTransferService.class);
        intent.setAction(ACTION_BLUETOOTH_CHANNEL);
        intent.putExtra(EXTRA_CHANNEL, channel);
        context.startForegroundService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchLoader:WatchTransfer");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        Notification notif = new NotificationCompat.Builder(this, WatchWearApp.CHANNEL_TRANSFER_ID)
                .setSmallIcon(R.drawable.ic_watch_download)
                .setContentTitle(getString(R.string.wear_notif_receiving_title))
                .setContentText(getString(R.string.wear_notif_receiving_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(10 * 60 * 1000L);
        }

        String action = intent.getAction();
        if (ACTION_WIFI_ACCEPT.equals(action)) {
            PendingWifiSession session = activeWifiSession;
            if (session == null) {
                finishForeground(startId);
                return START_NOT_STICKY;
            }
            executor.execute(() -> handleWifiSession(session, startId));
        } else {
            ChannelClient.Channel channel = getChannelExtra(intent);
            if (channel == null) {
                finishForeground(startId);
                return START_NOT_STICKY;
            }
            executor.execute(() -> handleBluetoothChannel(channel, startId));
        }
        return START_NOT_STICKY;
    }

    private void handleWifiSession(PendingWifiSession session, int startId) {
        TransferMetadata meta = session.expectedMetadata;
        activeMeta = meta;
        activeSourceNodeId = session.sourceNodeId;
        File incomingFile = null;

        try {
            Socket socket = session.serverSocket.accept();
            session.clientSocket = socket;
            socket.setSoTimeout(WIFI_READ_TIMEOUT_MS);

            InputStream rawIn = new BufferedInputStream(socket.getInputStream(), BUFFER_SIZE);
            String providedToken = WatchProtocol.readAuthToken(rawIn);
            if (!MessageDigest.isEqual(
                    providedToken.getBytes(StandardCharsets.UTF_8),
                    session.token.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Unauthorized Wi-Fi transfer token");
            }

            meta = WatchProtocol.readFramedHeader(rawIn);
            activeMeta = meta;
            incomingFile = receiveStreamAndInstall(rawIn, meta, session.sourceNodeId, false, session.cancelled);
        } catch (Exception e) {
            handleTransferException(e, meta, incomingFile, session.sourceNodeId, session.cancelled.get());
        } finally {
            if (activeWifiSession == session) {
                activeWifiSession = null;
            }
            session.closeResources();
            finishForeground(startId);
        }
    }

    private void handleBluetoothChannel(ChannelClient.Channel channel, int startId) {
        ChannelClient channelClient = Wearable.getChannelClient(this);
        String sourceNodeId = channel.getNodeId();
        activeSourceNodeId = sourceNodeId;
        activeBtChannel = channel;
        AtomicBoolean cancelled = new AtomicBoolean(false);
        activeBtCancelled = cancelled;
        TransferMetadata meta = null;
        File incomingFile = null;

        try {
            InputStream in = Tasks.await(channelClient.getInputStream(channel), 10, TimeUnit.SECONDS);
            meta = WatchProtocol.readFramedHeader(in);
            activeMeta = meta;
            incomingFile = receiveStreamAndInstall(in, meta, sourceNodeId, true, cancelled);
        } catch (Exception e) {
            handleTransferException(e, meta, incomingFile, sourceNodeId, cancelled.get());
        } finally {
            if (activeBtChannel == channel) {
                activeBtChannel = null;
                activeBtCancelled = null;
            }
            try {
                Tasks.await(channelClient.close(channel), 3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            finishForeground(startId);
        }
    }

    private File receiveStreamAndInstall(
            InputStream in,
            TransferMetadata meta,
            String sourceNodeId,
            boolean sendRemoteProgress,
            AtomicBoolean cancelledFlag)
            throws IOException, WearPackageInstaller.NoCompatibleApkException {
        String label = meta.appLabel.isEmpty() ? meta.fileName : meta.appLabel;
        File dir = WearStorageCleanup.getIncomingDir(this);
        String safeFile = meta.transferId + "_" + FormatUtils.sanitizeFileName(meta.fileName);
        File incomingFile = new File(dir, safeFile);

        MessageDigest digest = newSha256();
        long received = 0L;
        long lastNotifyMs = 0L;
        byte[] buffer = new byte[BUFFER_SIZE];

        try (InputStream stream = in; FileOutputStream out = new FileOutputStream(incomingFile)) {
            int read;
            while ((read = stream.read(buffer)) != -1) {
                if (cancelledFlag.get()) {
                    throw new IOException("Transfer cancelled");
                }
                out.write(buffer, 0, read);
                if (digest != null) {
                    digest.update(buffer, 0, read);
                }
                received += read;
                long now = System.currentTimeMillis();
                if (now - lastNotifyMs >= PROGRESS_THROTTLE_MS || received >= meta.totalBytes) {
                    lastNotifyMs = now;
                    WatchStateBus.getInstance().updateProgress(
                            WatchStateBus.Stage.RECEIVING, meta, received, meta.totalBytes);
                    if (sendRemoteProgress) {
                        WatchWearMessenger.sendProgress(this, sourceNodeId, new InstallProgress(
                                meta.transferId, WatchProtocol.STAGE_RECEIVING, received, meta.totalBytes));
                    }
                }
            }
            out.flush();
        }

        if (cancelledFlag.get()) {
            throw new IOException("Transfer cancelled");
        }
        if (meta.totalBytes > 0L && received != meta.totalBytes) {
            throw new IOException("Incomplete transfer: expected " + meta.totalBytes + ", got " + received);
        }
        if (digest != null && !meta.sha256.isEmpty()) {
            String actualSha = FormatUtils.bytesToHex(digest.digest());
            if (!meta.sha256.equalsIgnoreCase(actualSha)) {
                throw new IOException("SHA-256 checksum mismatch");
            }
        }

        if (!getPackageManager().canRequestPackageInstalls()) {
            WearStorageCleanup.deleteTransferArtifacts(this, meta.transferId);
            reportImmediateFailure(sourceNodeId, meta, label,
                    WatchProtocol.STATUS_KEY_PERMISSION_DENIED,
                    "REQUEST_INSTALL_PACKAGES is not granted");
            return incomingFile;
        }

        WatchStateBus.getInstance().updateProgress(
                WatchStateBus.Stage.INSTALLING, meta, meta.totalBytes, meta.totalBytes);
        WatchWearMessenger.sendProgress(this, sourceNodeId, new InstallProgress(
                meta.transferId, WatchProtocol.STAGE_INSTALLING, meta.totalBytes, meta.totalBytes));

        WearPackageInstaller.installReceivedFile(this, incomingFile, meta, sourceNodeId);
        return incomingFile;
    }

    private void handleTransferException(
            Exception e,
            TransferMetadata meta,
            File incomingFile,
            String sourceNodeId,
            boolean cancelled) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        if (meta != null) {
            WearStorageCleanup.deleteTransferArtifacts(this, meta.transferId);
            String label = meta.appLabel.isEmpty() ? meta.fileName : meta.appLabel;
            if (cancelled) {
                reportImmediateFailure(sourceNodeId, meta, label,
                        WatchProtocol.STATUS_KEY_CANCELLED, "Cancelled");
            } else if (e instanceof WearPackageInstaller.NoCompatibleApkException) {
                reportImmediateFailure(sourceNodeId, meta, label,
                        WatchProtocol.STATUS_KEY_NO_COMPATIBLE_APK, e.getMessage());
            } else {
                reportImmediateFailure(sourceNodeId, meta, label,
                        WatchProtocol.STATUS_KEY_TRANSFER_FAILED,
                        e.getMessage() != null ? e.getMessage() : "Transfer failed");
            }
        } else if (incomingFile != null) {
            WearStorageCleanup.deleteRecursively(incomingFile);
        }
    }

    private void reportImmediateFailure(
            String sourceNodeId,
            TransferMetadata meta,
            String label,
            String statusKey,
            String detailMessage) {
        InstallResult result = new InstallResult(
                meta.transferId,
                meta.packageName,
                label,
                meta.versionName,
                meta.versionCode,
                -1,
                statusKey,
                detailMessage == null ? "" : detailMessage,
                false,
                System.currentTimeMillis()
        );
        WatchStateBus.getInstance().onCompleted(result);
        WatchWearMessenger.sendResult(this, sourceNodeId, result);
    }

    private void finishForeground(int startId) {
        releaseWakeLock();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(startId);
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private ChannelClient.Channel getChannelExtra(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(EXTRA_CHANNEL, ChannelClient.Channel.class);
        }
        return intent.getParcelableExtra(EXTRA_CHANNEL);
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
