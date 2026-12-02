package com.nitsutech.watchloader.wearable;

import android.content.Context;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.WatchProtocol;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Sends transfer progress and installation results from the watch back to connected phone nodes.
 */
public final class WatchWearMessenger {

    private WatchWearMessenger() {
    }

    public static void sendProgress(Context context, String sourceNodeId, InstallProgress progress) {
        sendBytes(context, sourceNodeId, WatchProtocol.PATH_TRANSFER_PROGRESS, progress.toBytes());
    }

    public static void sendResult(Context context, String sourceNodeId, InstallResult result) {
        sendBytes(context, sourceNodeId, WatchProtocol.PATH_INSTALL_RESULT, result.toBytes());
    }

    private static void sendBytes(Context context, String sourceNodeId, String path, byte[] payload) {
        MessageClient client = Wearable.getMessageClient(context);
        if (sourceNodeId != null && !sourceNodeId.isEmpty()) {
            try {
                Tasks.await(client.sendMessage(sourceNodeId, path, payload), 4, TimeUnit.SECONDS);
                return;
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        try {
            List<Node> nodes = Tasks.await(Wearable.getNodeClient(context).getConnectedNodes(), 4, TimeUnit.SECONDS);
            if (nodes != null) {
                for (Node node : nodes) {
                    client.sendMessage(node.getId(), path, payload);
                }
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
