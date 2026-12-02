package com.nitsutech.watchloader.installer;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import com.nitsutech.watchloader.common.FormatUtils;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchProtocol;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs a received APK or compatible split APKs via Android's PackageInstaller.Session
 * and deletes temporary incoming files once committed.
 */
public final class WearPackageInstaller {

    private static final int BUFFER_SIZE = 16 * 1024;
    private static final AtomicInteger ACTIVE_SESSION_ID = new AtomicInteger(-1);

    private WearPackageInstaller() {
    }

    public static void clearActiveSession() {
        ACTIVE_SESSION_ID.set(-1);
    }

    public static void abandonActiveSession(Context context) {
        int sessionId = ACTIVE_SESSION_ID.getAndSet(-1);
        if (sessionId > 0) {
            try {
                context.getPackageManager().getPackageInstaller().abandonSession(sessionId);
            } catch (Exception ignored) {
            }
        }
    }

    public static void installReceivedFile(
            Context context,
            File incomingFile,
            TransferMetadata metadata,
            String sourceNodeId) throws IOException, NoCompatibleApkException {
        List<File> apksToInstall = new ArrayList<>();
        boolean committed = false;
        PackageInstaller.Session session = null;

        try {
            if (WatchProtocol.BUNDLE_TYPE_ARCHIVE.equals(metadata.bundleType)) {
                apksToInstall.addAll(extractCompatibleSplits(context, incomingFile, metadata.transferId));
                if (apksToInstall.isEmpty()) {
                    throw new NoCompatibleApkException("No compatible APK splits found for watch ABI/density");
                }
            } else {
                apksToInstall.add(incomingFile);
            }

            long totalApkBytes = 0L;
            for (File apk : apksToInstall) {
                totalApkBytes += apk.length();
            }

            PackageInstaller packageInstaller = context.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            if (!metadata.packageName.isEmpty()) {
                params.setAppPackageName(metadata.packageName);
            }
            if (totalApkBytes > 0L) {
                params.setSize(totalApkBytes);
            }

            int sessionId = packageInstaller.createSession(params);
            ACTIVE_SESSION_ID.set(sessionId);
            session = packageInstaller.openSession(sessionId);

            int index = 0;
            byte[] buffer = new byte[BUFFER_SIZE];
            for (File apk : apksToInstall) {
                String splitName = "split_" + (index++) + "_" + FormatUtils.sanitizeFileName(apk.getName());
                try (FileInputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite(splitName, 0, apk.length())) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    session.fsync(out);
                }
            }

            Intent callbackIntent = new Intent(context, InstallResultReceiver.class);
            callbackIntent.putExtra(InstallResultReceiver.EXTRA_SOURCE_NODE_ID, sourceNodeId);
            callbackIntent.putExtra(InstallResultReceiver.EXTRA_METADATA_JSON, metadata.toJsonString());

            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            int requestCode = metadata.transferId.hashCode();
            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    context, requestCode, callbackIntent, flags);

            session.commit(pendingIntent.getIntentSender());
            committed = true;
        } finally {
            if (session != null) {
                if (!committed) {
                    try {
                        session.abandon();
                    } catch (Exception ignored) {
                    }
                }
                try {
                    session.close();
                } catch (Exception ignored) {
                }
            }
            WearStorageCleanup.deleteTransferArtifacts(context, metadata.transferId);
        }
    }

    private static List<File> extractCompatibleSplits(Context context, File archiveFile, String transferId)
            throws IOException {
        File splitsDir = new File(WearStorageCleanup.getIncomingDir(context), transferId + "_splits");
        if (!splitsDir.exists() && !splitsDir.mkdirs()) {
            throw new IOException("Unable to create splits staging directory");
        }

        List<File> extracted = new ArrayList<>();
        byte[] buffer = new byte[BUFFER_SIZE];
        int counter = 0;

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(archiveFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String entryName = entry.getName();
                if (!SplitFilter.isCompatibleSplitEntry(context, entryName)) {
                    continue;
                }
                String safeName = (counter++) + "_" + FormatUtils.sanitizeFileName(new File(entryName).getName());
                File outFile = new File(splitsDir, safeName);
                try (FileOutputStream out = new FileOutputStream(outFile)) {
                    int read;
                    while ((read = zis.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                }
                extracted.add(outFile);
            }
        }
        return extracted;
    }

    public static final class NoCompatibleApkException extends Exception {
        public NoCompatibleApkException(String message) {
            super(message);
        }
    }
}
