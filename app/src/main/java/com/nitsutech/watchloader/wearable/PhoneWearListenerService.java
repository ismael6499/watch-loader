package com.nitsutech.watchloader.wearable;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.PhoneAdbStatus;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.data.TransferHistoryRepository;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Receives real-time progress, final PackageInstaller results, and remote phone ADB RPCs
 * from the watch.
 */
public class PhoneWearListenerService extends WearableListenerService {

    private final ExecutorService rpcExecutor = Executors.newCachedThreadPool();

    @Override
    public Task<byte[]> onRequest(String nodeId, String path, byte[] data) {
        if (WatchProtocol.PATH_PHONE_STATUS_REQUEST.equals(path)) {
            TaskCompletionSource<byte[]> tcs = new TaskCompletionSource<>();
            rpcExecutor.execute(() -> {
                PhoneAdbStatus status = PhoneControlHelper.buildPhoneAdbStatus(this, true, "", 1400L);
                tcs.setResult(status.toBytes());
            });
            return tcs.getTask();
        }

        if (WatchProtocol.PATH_PHONE_CONTROL_REQUEST.equals(path)) {
            TaskCompletionSource<byte[]> tcs = new TaskCompletionSource<>();
            String command = PhoneAdbStatus.parseCommand(data);
            rpcExecutor.execute(() -> {
                PhoneAdbStatus result = PhoneControlHelper.handleRemoteAdbCommand(this, command);
                tcs.setResult(result.toBytes());
            });
            return tcs.getTask();
        }

        return null;
    }

    @Override
    public void onMessageReceived(MessageEvent messageEvent) {
        String path = messageEvent.getPath();
        if (WatchProtocol.PATH_TRANSFER_PROGRESS.equals(path)) {
            InstallProgress progress = InstallProgress.fromBytes(messageEvent.getData());
            TransferStateBus.getInstance().onWatchProgress(progress);
        } else if (WatchProtocol.PATH_INSTALL_RESULT.equals(path)) {
            InstallResult result = InstallResult.fromBytes(messageEvent.getData());
            if (result != null) {
                new TransferHistoryRepository(this).add(result);
                TransferStateBus.getInstance().onInstallResult(result);
            }
        }
    }

    @Override
    public void onCapabilityChanged(CapabilityInfo capabilityInfo) {
        TransferStateBus.getInstance().notifyWatchTopologyChanged();
    }

    @Override
    public void onDestroy() {
        rpcExecutor.shutdownNow();
        super.onDestroy();
    }
}
