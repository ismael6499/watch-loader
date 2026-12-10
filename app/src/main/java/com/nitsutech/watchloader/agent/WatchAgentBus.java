package com.nitsutech.watchloader.agent;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * In-memory observable bus notifying UI components when agent remote control
 * state or lease ownership changes.
 */
public final class WatchAgentBus {

    public interface Listener {
        void onAgentStateChanged();
    }

    private static final WatchAgentBus INSTANCE = new WatchAgentBus();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();

    private WatchAgentBus() {
    }

    public static WatchAgentBus getInstance() {
        return INSTANCE;
    }

    public void addListener(Listener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public void notifyChanged() {
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onAgentStateChanged();
            }
        });
    }
}
