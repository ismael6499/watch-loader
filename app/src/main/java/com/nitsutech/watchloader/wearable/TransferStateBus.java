package com.nitsutech.watchloader.wearable;

import android.os.Handler;
import android.os.Looper;

import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * In-memory observable bus synchronizing transfer progress and results across services and UI.
 */
public final class TransferStateBus {

    public enum Phase {
        IDLE,
        PREPARING_WIFI,
        OPENING_CHANNEL,
        SENDING_FILE,
        WATCH_RECEIVING,
        WATCH_INSTALLING,
        PENDING_USER
    }

    public interface Listener {
        void onTransferStateChanged(Snapshot snapshot);

        void onInstallCompleted(InstallResult result);

        void onWatchTopologyChanged();
    }

    public static final class Snapshot {
        public final Phase phase;
        public final String transferId;
        public final long bytesTransferred;
        public final long totalBytes;

        public Snapshot(Phase phase, String transferId, long bytesTransferred, long totalBytes) {
            this.phase = phase;
            this.transferId = transferId == null ? "" : transferId;
            this.bytesTransferred = bytesTransferred;
            this.totalBytes = totalBytes;
        }

        public boolean isBusy() {
            return phase != Phase.IDLE;
        }

        public int getPercent() {
            if (totalBytes <= 0L) {
                return 0;
            }
            int pct = (int) ((bytesTransferred * 100L) / totalBytes);
            return Math.max(0, Math.min(100, pct));
        }
    }

    private static final TransferStateBus INSTANCE = new TransferStateBus();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private volatile Snapshot current = new Snapshot(Phase.IDLE, "", 0L, 0L);
    private volatile String activeNodeId = "";

    private TransferStateBus() {
    }

    public static TransferStateBus getInstance() {
        return INSTANCE;
    }

    public void setActiveNodeId(String nodeId) {
        this.activeNodeId = nodeId == null ? "" : nodeId;
    }

    public String getActiveNodeId() {
        return activeNodeId;
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
        mainHandler.post(() -> listener.onTransferStateChanged(current));
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public Snapshot getSnapshot() {
        return current;
    }

    public synchronized void updateLocalPhase(Phase phase, String transferId, long bytesSent, long totalBytes) {
        current = new Snapshot(phase, transferId, bytesSent, totalBytes);
        dispatchSnapshot(current);
    }

    public synchronized void onStreamSent(String transferId, long totalBytes) {
        if (!transferId.equals(current.transferId) || current.phase == Phase.IDLE) {
            return;
        }
        if (current.phase == Phase.PREPARING_WIFI
                || current.phase == Phase.OPENING_CHANNEL
                || current.phase == Phase.SENDING_FILE) {
            current = new Snapshot(Phase.WATCH_INSTALLING, transferId, totalBytes, totalBytes);
            dispatchSnapshot(current);
        }
    }

    public synchronized void onWatchProgress(InstallProgress progress) {
        if (progress == null || progress.transferId.isEmpty()) {
            return;
        }
        if (!current.transferId.isEmpty() && !progress.transferId.equals(current.transferId)) {
            return;
        }
        Phase phase = Phase.WATCH_RECEIVING;
        if ("INSTALLING".equals(progress.stage)) {
            phase = Phase.WATCH_INSTALLING;
        } else if ("PENDING_USER".equals(progress.stage)) {
            phase = Phase.PENDING_USER;
        }
        current = new Snapshot(phase, progress.transferId, progress.bytesReceived, progress.totalBytes);
        dispatchSnapshot(current);
    }

    public synchronized void onInstallResult(InstallResult result) {
        if (result == null) {
            return;
        }
        if (current.transferId.isEmpty() || result.transferId.isEmpty()
                || current.transferId.equals(result.transferId)) {
            current = new Snapshot(Phase.IDLE, "", 0L, 0L);
            dispatchSnapshot(current);
        }
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onInstallCompleted(result);
            }
        });
    }

    public void notifyWatchTopologyChanged() {
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onWatchTopologyChanged();
            }
        });
    }

    private void dispatchSnapshot(Snapshot snapshot) {
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onTransferStateChanged(snapshot);
            }
        });
    }
}
