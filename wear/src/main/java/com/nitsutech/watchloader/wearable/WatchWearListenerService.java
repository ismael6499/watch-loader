package com.nitsutech.watchloader.wearable;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.wearable.ChannelClient;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;
import com.nitsutech.watchloader.common.WifiPrepareResponse;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Handles status pre-checks, remote Wi-Fi/ADB control, Wi-Fi upload preparation,
 * and fallback Bluetooth ChannelClient transfers from the phone.
 */
public class WatchWearListenerService extends WearableListenerService {

    private final ExecutorService rpcExecutor = Executors.newCachedThreadPool();

    @Override
    public Task<byte[]> onRequest(String nodeId, String path, byte[] data) {
        if (WatchProtocol.PATH_STATUS_REQUEST.equals(path)) {
            TaskCompletionSource<byte[]> tcs = new TaskCompletionSource<>();
            String targetPkg = WatchStatus.parseRequestPackageName(data);
            rpcExecutor.execute(() -> {
                WatchStatus status = WatchControlHandler.buildStatus(this, targetPkg, true);
                tcs.setResult(status.toBytes());
            });
            return tcs.getTask();
        }

        if (WatchProtocol.PATH_CONTROL_REQUEST.equals(path)) {
            TaskCompletionSource<byte[]> tcs = new TaskCompletionSource<>();
            String command = WatchControlResult.parseCommand(data);
            String targetPkg = WatchControlResult.parsePackageName(data);
            rpcExecutor.execute(() -> {
                WatchControlResult result = WatchControlHandler.handleCommand(this, command, targetPkg);
                tcs.setResult(result.toBytes());
            });
            return tcs.getTask();
        }

        if (WatchProtocol.PATH_WIFI_PREPARE.equals(path)) {
            TaskCompletionSource<byte[]> tcs = new TaskCompletionSource<>();
            rpcExecutor.execute(() -> {
                try {
                    String json = data == null ? "{}" : new String(data, StandardCharsets.UTF_8);
                    TransferMetadata meta = TransferMetadata.fromJsonString(json);
                    WifiPrepareResponse resp = WatchTransferService.prepareWifiSession(this, nodeId, meta);
                    tcs.setResult(resp.toBytes());
                } catch (Exception e) {
                    WifiPrepareResponse err = new WifiPrepareResponse(
                            false, "", -1, "",
                            e.getMessage() != null ? e.getMessage() : "Malformed request");
                    tcs.setResult(err.toBytes());
                }
            });
            return tcs.getTask();
        }

        return null;
    }

    @Override
    public void onMessageReceived(MessageEvent messageEvent) {
        String path = messageEvent.getPath();
        if (WatchProtocol.PATH_WIFI_CANCEL.equals(path) || WatchProtocol.PATH_TRANSFER_CANCEL.equals(path)) {
            WatchTransferService.cancelAllActive(this, messageEvent.getSourceNodeId());
        }
    }

    @Override
    public void onChannelOpened(ChannelClient.Channel channel) {
        if (channel != null && channel.getPath().startsWith(WatchProtocol.CHANNEL_INSTALL_PREFIX)) {
            WatchTransferService.startReceiving(this, channel);
        }
    }

    @Override
    public void onDestroy() {
        rpcExecutor.shutdownNow();
        super.onDestroy();
    }
}
