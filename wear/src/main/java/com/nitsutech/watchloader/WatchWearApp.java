package com.nitsutech.watchloader;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;

/**
 * Wear OS application entry point configuring transfer and confirmation notification channels.
 */
public class WatchWearApp extends Application {

    public static final String CHANNEL_TRANSFER_ID = "watchloader_wear_transfer";
    public static final String CHANNEL_CONFIRM_ID = "watchloader_wear_confirm";

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannels();
    }

    private void createNotificationChannels() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel transferChannel = new NotificationChannel(
                CHANNEL_TRANSFER_ID,
                getString(R.string.wear_notif_channel_transfer),
                NotificationManager.IMPORTANCE_LOW
        );
        NotificationChannel confirmChannel = new NotificationChannel(
                CHANNEL_CONFIRM_ID,
                getString(R.string.wear_notif_channel_confirm),
                NotificationManager.IMPORTANCE_HIGH
        );
        confirmChannel.enableVibration(true);
        manager.createNotificationChannel(transferChannel);
        manager.createNotificationChannel(confirmChannel);
    }
}
