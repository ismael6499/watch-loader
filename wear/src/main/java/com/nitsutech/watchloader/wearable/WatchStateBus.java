package com.nitsutech.watchloader.wearable;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.TransferMetadata;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Thread-safe state hub for the watch UI and background transfer/installer components.
 */
public final class WatchStateBus {

    public enum Stage {
        IDLE,
        RECEIVING,
        INSTALLING,
        PENDING_USER
    }

    public interface Listener {
        void onWatchStateChanged(Snapshot snapshot);

        void onConfirmationRequested(Intent confirmIntent);
    }

    public static final class Snapshot {
        public final Stage stage;
        public final String packageLabel;
        public final long bytesReceived;
        public final long totalBytes;
        public final Intent pendingConfirmIntent;
        public final InstallResult lastResult;

        public Snapshot(
                Stage stage,
                String packageLabel,
                long bytesReceived,
                long totalBytes,
                Intent pendingConfirmIntent,
                InstallResult lastResult) {
            this.stage = stage;
            this.packageLabel = packageLabel == null ? "" : packageLabel;
            this.bytesReceived = bytesReceived;
            this.totalBytes = totalBytes;
            this.pendingConfirmIntent = pendingConfirmIntent;
            this.lastResult = lastResult;
        }

        public boolean isBusy() {
            return stage == Stage.RECEIVING || stage == Stage.INSTALLING;
        }

        public int getPercent() {
            if (totalBytes <= 0L) {
                return 0;
            }
            int pct = (int) ((bytesReceived * 100L) / totalBytes);
            return Math.max(0, Math.min(100, pct));
        }
    }

    private static final WatchStateBus INSTANCE = new WatchStateBus();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private volatile Snapshot current = new Snapshot(Stage.IDLE, "", 0L, 0L, null, null);
    private volatile boolean uiInForeground = false;

    private WatchStateBus() {
    }

    public static WatchStateBus getInstance() {
        return INSTANCE;
    }

    public void setUiInForeground(boolean inForeground) {
        this.uiInForeground = inForeground;
    }

    public boolean isUiInForeground() {
        return uiInForeground;
    }

    public Snapshot getSnapshot() {
        return current;
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
        mainHandler.post(() -> listener.onWatchStateChanged(current));
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public synchronized void updateProgress(Stage stage, TransferMetadata meta, long received, long total) {
        String label = meta == null ? "" : (meta.appLabel.isEmpty() ? meta.fileName : meta.appLabel);
        current = new Snapshot(stage, label, received, total, null, current.lastResult);
        dispatchState();
    }

    public synchronized void setPendingConfirmation(String label, Intent confirmIntent) {
        current = new Snapshot(Stage.PENDING_USER, label, 0L, 0L, confirmIntent, current.lastResult);
        dispatchState();
        if (uiInForeground && confirmIntent != null) {
            mainHandler.post(() -> {
                for (Listener listener : listeners) {
                    listener.onConfirmationRequested(confirmIntent);
                }
            });
        }
    }

    public synchronized void onCompleted(InstallResult result) {
        current = new Snapshot(Stage.IDLE, "", 0L, 0L, null, result);
        dispatchState();
    }

    private void dispatchState() {
        Snapshot snap = current;
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onWatchStateChanged(snap);
            }
        });
    }
}
