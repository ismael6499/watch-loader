package com.nitsutech.watchloader.wearable;

import android.content.Context;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.PhoneAdbStatus;
import com.nitsutech.watchloader.common.WatchProtocol;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Sends transfer progress, installation results, and remote phone ADB RPCs
 * from the watch to connected phone nodes.
 */
public final class WatchWearMessenger {

    public static final class PhoneRpcResult {
        public final boolean phoneConnected;
        public final PhoneAdbStatus status;

        public PhoneRpcResult(boolean phoneConnected, PhoneAdbStatus status) {
            this.phoneConnected = phoneConnected;
            this.status = status;
        }
    }

    private WatchWearMessenger() {
    }

    public static PhoneRpcResult queryPhoneAdbStatus(Context context) {
        return sendPhoneRpc(context, WatchProtocol.PATH_PHONE_STATUS_REQUEST, new byte[0]);
    }

    public static PhoneRpcResult sendPhoneAdbCommand(Context context, String command) {
        byte[] payload = PhoneAdbStatus.buildCommandBytes(command);
        return sendPhoneRpc(context, WatchProtocol.PATH_PHONE_CONTROL_REQUEST, payload);
    }

    private static PhoneRpcResult sendPhoneRpc(Context context, String path, byte[] payload) {
        try {
            List<Node> nodes = Tasks.await(
                    Wearable.getNodeClient(context).getConnectedNodes(), 4, TimeUnit.SECONDS);
            if (nodes == null || nodes.isEmpty()) {
                return new PhoneRpcResult(false, null);
            }

            Set<String> capableIds = new HashSet<>();
            try {
                CapabilityInfo capInfo = Tasks.await(
                        Wearable.getCapabilityClient(context)
                                .getCapability(WatchProtocol.CAPABILITY_PHONE_APP, CapabilityClient.FILTER_REACHABLE),
                        3, TimeUnit.SECONDS);
                if (capInfo != null && capInfo.getNodes() != null) {
                    for (Node n : capInfo.getNodes()) {
                        capableIds.add(n.getId());
                    }
                }
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    return new PhoneRpcResult(true, null);
                }
            }

            Node target = selectBestPhoneNode(nodes, capableIds);
            if (target == null) {
                return new PhoneRpcResult(false, null);
            }

            byte[] response = Tasks.await(
                    Wearable.getMessageClient(context).sendRequest(target.getId(), path, payload),
                    6, TimeUnit.SECONDS);
            return new PhoneRpcResult(true, PhoneAdbStatus.fromBytes(response));
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new PhoneRpcResult(true, null);
        }
    }

    private static Node selectBestPhoneNode(List<Node> nodes, Set<String> capableIds) {
        if (nodes == null || nodes.isEmpty()) {
            return null;
        }
        for (Node n : nodes) {
            if (capableIds.contains(n.getId()) && n.isNearby()) {
                return n;
            }
        }
        for (Node n : nodes) {
            if (capableIds.contains(n.getId())) {
                return n;
            }
        }
        for (Node n : nodes) {
            if (n.isNearby()) {
                return n;
            }
        }
        return nodes.get(0);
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
