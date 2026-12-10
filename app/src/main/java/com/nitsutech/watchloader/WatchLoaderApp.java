package com.nitsutech.watchloader;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;

import com.google.android.material.color.DynamicColors;

/**
 * Application entry point enabling Material 3 dynamic colors and notification channels.
 */
public class WatchLoaderApp extends Application {

    public static final String CHANNEL_TRANSFER_ID = "watchloader_transfer";
    public static final String CHANNEL_CONTROL_ID = "watchloader_control";

    @Override
    public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);
        createNotificationChannels();
    }

    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) {
                return;
            }
            NotificationChannel transferChannel = new NotificationChannel(
                    CHANNEL_TRANSFER_ID,
                    getString(R.string.notif_channel_transfer),
                    NotificationManager.IMPORTANCE_LOW
            );
            manager.createNotificationChannel(transferChannel);

            NotificationChannel controlChannel = new NotificationChannel(
                    CHANNEL_CONTROL_ID,
                    getString(R.string.notif_channel_control),
                    NotificationManager.IMPORTANCE_LOW
            );
            manager.createNotificationChannel(controlChannel);
        }
    }
}
