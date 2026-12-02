package com.nitsutech.watchloader.wearable;

import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.data.TransferHistoryRepository;

/**
 * Receives real-time progress and final PackageInstaller results from the watch.
 */
public class PhoneWearListenerService extends WearableListenerService {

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
}
