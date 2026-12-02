package com.nitsutech.watchloader.wearable;

import android.content.Context;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.ChannelClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;
import com.nitsutech.watchloader.common.WifiPrepareResponse;
import com.nitsutech.watchloader.data.StagedPackage;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Wraps Wearable Data Layer discovery, status/control RPCs, Wi-Fi TCP streaming (primary),
 * and Bluetooth ChannelClient streaming (secondary fallback).
 */
public final class PhoneWearBridge {

    private static final int BT_BUFFER_BYTES = 16 * 1024;
    private static final int WIFI_BUFFER_BYTES = 32 * 1024;
    private static final long PROGRESS_THROTTLE_MS = 100L;

    public interface StreamProgressCallback {
        void onProgress(long bytesSent, long totalBytes);
    }

    public static final class WatchSnapshot {
        public final List<Node> connectedNodes;
        public final Node selectedNode;
        public final boolean watchAppInstalled;
        public final WatchStatus watchStatus;

        public WatchSnapshot(
                List<Node> connectedNodes,
                Node selectedNode,
                boolean watchAppInstalled,
                WatchStatus watchStatus) {
            this.connectedNodes = connectedNodes;
            this.selectedNode = selectedNode;
            this.watchAppInstalled = watchAppInstalled;
            this.watchStatus = watchStatus;
        }
    }

    private PhoneWearBridge() {
    }

    public static WatchSnapshot fetchWatchSnapshot(
            Context context,
            String preferredNodeId,
            String targetPackageName) {
        try {
            List<Node> connectedNodes = Tasks.await(
                    Wearable.getNodeClient(context).getConnectedNodes(), 5, TimeUnit.SECONDS);
            CapabilityInfo capabilityInfo = Tasks.await(
                    Wearable.getCapabilityClient(context)
                            .getCapability(WatchProtocol.CAPABILITY_WATCH_APP, CapabilityClient.FILTER_REACHABLE),
                    5, TimeUnit.SECONDS);

            Set<String> capableNodeIds = new HashSet<>();
            if (capabilityInfo != null && capabilityInfo.getNodes() != null) {
                for (Node n : capabilityInfo.getNodes()) {
                    capableNodeIds.add(n.getId());
                }
            }

            List<Node> nodes = connectedNodes != null ? connectedNodes : new ArrayList<>();
            Node selected = selectBestNode(nodes, capableNodeIds, preferredNodeId);
            if (selected == null) {
                return new WatchSnapshot(nodes, null, false, null);
            }

            boolean hasWatchApp = capableNodeIds.contains(selected.getId());
            WatchStatus status = queryWatchStatus(context, selected.getId(), targetPackageName);
            if (status != null) {
                hasWatchApp = true;
            }
            return new WatchSnapshot(nodes, selected, hasWatchApp, status);
        } catch (ExecutionException | InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new WatchSnapshot(new ArrayList<>(), null, false, null);
        }
    }

    private static Node selectBestNode(
            List<Node> nodes,
            Set<String> capableNodeIds,
            String preferredNodeId) {
        if (nodes.isEmpty()) {
            return null;
        }
        if (preferredNodeId != null && !preferredNodeId.isEmpty()) {
            for (Node node : nodes) {
                if (preferredNodeId.equals(node.getId())) {
                    return node;
                }
            }
        }
        for (Node node : nodes) {
            if (capableNodeIds.contains(node.getId()) && node.isNearby()) {
                return node;
            }
        }
        for (Node node : nodes) {
            if (capableNodeIds.contains(node.getId())) {
                return node;
            }
        }
        for (Node node : nodes) {
            if (node.isNearby()) {
                return node;
            }
        }
        return nodes.get(0);
    }

    private static WatchStatus queryWatchStatus(Context context, String nodeId, String targetPackageName) {
        try {
            byte[] req = WatchStatus.buildRequestBytes(targetPackageName);
            byte[] response = Tasks.await(
                    Wearable.getMessageClient(context).sendRequest(nodeId, WatchProtocol.PATH_STATUS_REQUEST, req),
                    5, TimeUnit.SECONDS);
            return WatchStatus.fromBytes(response);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    public static WatchControlResult sendControlCommand(
            Context context,
            String nodeId,
            String command,
            String targetPackageName) {
        try {
            byte[] req = WatchControlResult.buildCommandBytes(command, targetPackageName);
            byte[] resp = Tasks.await(
                    Wearable.getMessageClient(context).sendRequest(nodeId, WatchProtocol.PATH_CONTROL_REQUEST, req),
                    25, TimeUnit.SECONDS);
            WatchControlResult result = WatchControlResult.fromBytes(resp);
            return result != null ? result : new WatchControlResult(false, "Empty response", null);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new WatchControlResult(
                    false, e.getMessage() != null ? e.getMessage() : "Control RPC failed", null);
        }
    }

    public static WifiPrepareResponse prepareWifiUpload(
            Context context,
            String nodeId,
            TransferMetadata metadata) throws IOException {
        try {
            byte[] req = metadata.toJsonString().getBytes(StandardCharsets.UTF_8);
            byte[] resp = Tasks.await(
                    Wearable.getMessageClient(context).sendRequest(nodeId, WatchProtocol.PATH_WIFI_PREPARE, req),
                    18, TimeUnit.SECONDS);
            WifiPrepareResponse parsed = WifiPrepareResponse.fromBytes(resp);
            if (parsed == null) {
                throw new IOException("Invalid Wi-Fi prepare response from watch");
            }
            return parsed;
        } catch (ExecutionException | InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("Timed out preparing watch Wi-Fi upload", e);
        }
    }

    public static void sendWifiPackage(
            WifiPrepareResponse endpoint,
            StagedPackage stagedPackage,
            AtomicBoolean cancelled,
            SocketHolder socketHolder,
            StreamProgressCallback progressCallback) throws IOException {
        TransferMetadata metadata = stagedPackage.metadata;
        Socket socket = new Socket();
        socketHolder.set(socket);
        try {
            socket.connect(new InetSocketAddress(endpoint.host, endpoint.port), 10_000);
            socket.setSoTimeout(30_000);
            BufferedOutputStream out = new BufferedOutputStream(socket.getOutputStream(), WIFI_BUFFER_BYTES);
            WatchProtocol.writeAuthToken(out, endpoint.token);
            WatchProtocol.writeFramedHeader(out, metadata);

            streamFile(stagedPackage, metadata.totalBytes, out, WIFI_BUFFER_BYTES, cancelled, progressCallback);
            out.flush();
        } finally {
            socketHolder.clear();
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    public static void sendCancelTransfer(Context context, String nodeId) {
        if (nodeId == null || nodeId.isEmpty()) {
            return;
        }
        try {
            Wearable.getMessageClient(context).sendMessage(nodeId, WatchProtocol.PATH_TRANSFER_CANCEL, new byte[0]);
        } catch (Exception ignored) {
        }
    }

    public static void sendBluetoothPackage(
            Context context,
            String nodeId,
            StagedPackage stagedPackage,
            AtomicBoolean cancelled,
            ChannelHolder channelHolder,
            StreamProgressCallback progressCallback) throws IOException {
        ChannelClient channelClient = Wearable.getChannelClient(context);
        TransferMetadata metadata = stagedPackage.metadata;
        String channelPath = WatchProtocol.CHANNEL_INSTALL_PREFIX + metadata.transferId;

        ChannelClient.Channel channel;
        try {
            channel = Tasks.await(channelClient.openChannel(nodeId, channelPath), 10, TimeUnit.SECONDS);
        } catch (ExecutionException | InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("Failed to open Wearable channel", e);
        }
        if (channelHolder != null) {
            channelHolder.set(channel);
        }

        OutputStream out = null;
        try {
            out = Tasks.await(channelClient.getOutputStream(channel), 10, TimeUnit.SECONDS);
            WatchProtocol.writeFramedHeader(out, metadata);
            streamFile(stagedPackage, metadata.totalBytes, out, BT_BUFFER_BYTES, cancelled, progressCallback);
            out.flush();
        } catch (ExecutionException | InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("Failed to stream package over Bluetooth channel", e);
        } finally {
            if (channelHolder != null) {
                channelHolder.clear();
            }
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            try {
                Tasks.await(channelClient.close(channel), 3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
    }

    private static void streamFile(
            StagedPackage stagedPackage,
            long totalBytes,
            OutputStream out,
            int bufferSize,
            AtomicBoolean cancelled,
            StreamProgressCallback progressCallback) throws IOException {
        long sent = 0L;
        long lastNotifyMs = 0L;
        byte[] buffer = new byte[bufferSize];

        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(stagedPackage.file))) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (cancelled != null && cancelled.get()) {
                    throw new IOException("Transfer cancelled");
                }
                out.write(buffer, 0, read);
                sent += read;
                long now = System.currentTimeMillis();
                if (progressCallback != null && (now - lastNotifyMs >= PROGRESS_THROTTLE_MS || sent >= totalBytes)) {
                    lastNotifyMs = now;
                    progressCallback.onProgress(sent, totalBytes);
                }
            }
        }
    }

    public static final class SocketHolder {
        private volatile Socket socket;

        public void set(Socket s) {
            this.socket = s;
        }

        public void clear() {
            this.socket = null;
        }

        public void closeQuietly() {
            Socket s = this.socket;
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    public static final class ChannelHolder {
        private volatile ChannelClient.Channel channel;

        public void set(ChannelClient.Channel c) {
            this.channel = c;
        }

        public void clear() {
            this.channel = null;
        }

        public void closeQuietly(Context context) {
            ChannelClient.Channel c = this.channel;
            if (c != null) {
                try {
                    Wearable.getChannelClient(context).close(c);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
