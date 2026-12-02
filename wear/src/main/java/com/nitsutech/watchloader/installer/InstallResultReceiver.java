package com.nitsutech.watchloader.installer;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.WatchWearApp;
import com.nitsutech.watchloader.common.InstallProgress;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.PackageStatusMapper;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.ui.WatchMainActivity;
import com.nitsutech.watchloader.wearable.WatchStateBus;
import com.nitsutech.watchloader.wearable.WatchWearMessenger;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Receives PackageInstaller commit callbacks, triggers user confirmation (directly in foreground or
 * via high-priority notification when in background), reports outcome to phone, and deletes temp files.
 */
public class InstallResultReceiver extends BroadcastReceiver {

    public static final String EXTRA_SOURCE_NODE_ID = "source_node_id";
    public static final String EXTRA_METADATA_JSON = "metadata_json";
    private static final int CONFIRM_NOTIFICATION_ID = 5202;

    private static final ExecutorService CALLBACK_EXECUTOR = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String sourceNodeId = intent.getStringExtra(EXTRA_SOURCE_NODE_ID);
        String metadataJson = intent.getStringExtra(EXTRA_METADATA_JSON);

        TransferMetadata meta;
        try {
            meta = TransferMetadata.fromJsonString(metadataJson);
        } catch (IOException e) {
            meta = new TransferMetadata("", "package.apk", WatchProtocol.BUNDLE_TYPE_APK,
                    "", "", "", 0L, 0L, 1, "");
        }
        final TransferMetadata finalMeta = meta;
        final String displayLabel = finalMeta.appLabel.isEmpty() ? finalMeta.fileName : finalMeta.appLabel;

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmIntent = getParcelableIntent(intent, Intent.EXTRA_INTENT);
            WatchStateBus.getInstance().setPendingConfirmation(displayLabel, confirmIntent);

            if (!WatchStateBus.getInstance().isUiInForeground() && confirmIntent != null) {
                postConfirmationNotification(context, displayLabel, confirmIntent);
            }

            PendingResult pending = goAsync();
            CALLBACK_EXECUTOR.execute(() -> {
                try {
                    WatchWearMessenger.sendProgress(
                            context.getApplicationContext(),
                            sourceNodeId,
                            new InstallProgress(finalMeta.transferId, WatchProtocol.STAGE_PENDING_USER,
                                    finalMeta.totalBytes, finalMeta.totalBytes));
                } finally {
                    pending.finish();
                }
            });
            return;
        }

        cancelConfirmationNotification(context);
        WearPackageInstaller.clearActiveSession();
        WearStorageCleanup.deleteTransferArtifacts(context, finalMeta.transferId);

        boolean success = status == PackageInstaller.STATUS_SUCCESS;
        String statusKey = PackageStatusMapper.mapStatusCode(status);
        InstallResult result = new InstallResult(
                finalMeta.transferId,
                finalMeta.packageName,
                displayLabel,
                finalMeta.versionName,
                finalMeta.versionCode,
                status,
                statusKey,
                statusMessage != null ? statusMessage : "",
                success,
                System.currentTimeMillis()
        );
        WatchStateBus.getInstance().onCompleted(result);

        PendingResult pending = goAsync();
        CALLBACK_EXECUTOR.execute(() -> {
            try {
                WatchWearMessenger.sendResult(context.getApplicationContext(), sourceNodeId, result);
            } finally {
                pending.finish();
            }
        });
    }

    private void postConfirmationNotification(Context context, String label, Intent confirmIntent) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        Intent launchIntent = WatchMainActivity.buildConfirmLaunchIntent(context, confirmIntent);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                CONFIRM_NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notification = new NotificationCompat.Builder(context, WatchWearApp.CHANNEL_CONFIRM_ID)
                .setSmallIcon(R.drawable.ic_watch_download)
                .setContentTitle(context.getString(R.string.wear_notif_confirm_title, label))
                .setContentText(context.getString(R.string.wear_notif_confirm_text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_SYSTEM)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .build();
        nm.notify(CONFIRM_NOTIFICATION_ID, notification);
    }

    public static void cancelConfirmationNotification(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(CONFIRM_NOTIFICATION_ID);
        }
    }

    @SuppressWarnings("deprecation")
    private Intent getParcelableIntent(Intent source, String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return source.getParcelableExtra(key, Intent.class);
        }
        return source.getParcelableExtra(key);
    }
}
