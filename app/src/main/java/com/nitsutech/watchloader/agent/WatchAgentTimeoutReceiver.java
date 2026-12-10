package com.nitsutech.watchloader.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Safety-timeout receiver that disables Watch ADB Wi-Fi if an agent-activated
 * lease expires without an explicit release.
 */
public class WatchAgentTimeoutReceiver extends BroadcastReceiver {

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        final Context appCtx = context.getApplicationContext();
        final PendingResult pending = goAsync();
        EXECUTOR.execute(() -> {
            try {
                WatchAgentController.expireLeaseIfDue(appCtx);
            } finally {
                pending.finish();
            }
        });
    }
}
