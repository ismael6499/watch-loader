package com.nitsutech.watchloader.wearable;

import android.os.Handler;
import android.os.Looper;

import com.nitsutech.watchloader.common.WatchStatus;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * In-memory observable bus tracking the Watch ADB Wi-Fi enablement flow across
 * {@link WatchAdbEnableService} and {@link com.nitsutech.watchloader.ui.MainActivity}
 * so leaving the app (e.g. pressing Home) never interrupts bringing up ADB on the watch.
 */
public final class WatchAdbEnableBus {

    public enum Phase {
        IDLE,
        WAKING_WIFI,
        CONNECTING_WIFI,
        ENABLING_ADB
    }

    public static final class Snapshot {
        public final boolean active;
        public final Phase phase;
        public final int attempt;
        public final int maxAttempts;
        public final String nodeId;
        public final WatchStatus latestStatus;

        public Snapshot(
                boolean active,
                Phase phase,
                int attempt,
                int maxAttempts,
                String nodeId,
                WatchStatus latestStatus) {
            this.active = active;
            this.phase = phase;
            this.attempt = attempt;
            this.maxAttempts = maxAttempts;
            this.nodeId = nodeId == null ? "" : nodeId;
            this.latestStatus = latestStatus;
        }
    }

    public interface Listener {
        void onWatchAdbEnableStateChanged(Snapshot snapshot);

        void onWatchAdbEnableFinished(boolean success, WatchStatus finalStatus, String errorMessage);

        void onWatchAdbEnableCancelled();
    }

    private static final WatchAdbEnableBus INSTANCE = new WatchAdbEnableBus();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private volatile Snapshot current = new Snapshot(false, Phase.IDLE, 0, 0, "", null);
    private volatile boolean uiInForeground = false;
    private volatile String pendingErrorMessage = "";

    private WatchAdbEnableBus() {
    }

    public static WatchAdbEnableBus getInstance() {
        return INSTANCE;
    }

    public void setUiInForeground(boolean inForeground) {
        this.uiInForeground = inForeground;
    }

    public boolean isUiInForeground() {
        return uiInForeground;
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
        Snapshot snap = current;
        mainHandler.post(() -> listener.onWatchAdbEnableStateChanged(snap));
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public Snapshot getSnapshot() {
        return current;
    }

    public synchronized String consumePendingError() {
        String err = pendingErrorMessage;
        pendingErrorMessage = "";
        return err;
    }

    public synchronized void start(String nodeId, Phase initialPhase, int maxAttempts, WatchStatus initialStatus) {
        pendingErrorMessage = "";
        current = new Snapshot(true, initialPhase, 1, maxAttempts, nodeId, initialStatus);
        dispatchSnapshot(current);
    }

    public synchronized void update(Phase phase, int attempt, int maxAttempts, String nodeId, WatchStatus latestStatus) {
        if (!current.active) {
            return;
        }
        WatchStatus statusToKeep = latestStatus != null ? latestStatus : current.latestStatus;
        current = new Snapshot(true, phase, attempt, maxAttempts, nodeId, statusToKeep);
        dispatchSnapshot(current);
    }

    public synchronized void finish(boolean success, WatchStatus finalStatus, String errorMessage) {
        String err = errorMessage == null ? "" : errorMessage;
        if (!success && !err.isEmpty() && !uiInForeground) {
            pendingErrorMessage = err;
        } else {
            pendingErrorMessage = "";
        }
        current = new Snapshot(false, Phase.IDLE, 0, 0, "", finalStatus);
        dispatchSnapshot(current);
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onWatchAdbEnableFinished(success, finalStatus, err);
            }
        });
    }

    public synchronized void cancel() {
        pendingErrorMessage = "";
        current = new Snapshot(false, Phase.IDLE, 0, 0, "", null);
        dispatchSnapshot(current);
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onWatchAdbEnableCancelled();
            }
        });
    }

    private void dispatchSnapshot(Snapshot snapshot) {
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onWatchAdbEnableStateChanged(snapshot);
            }
        });
    }
}
