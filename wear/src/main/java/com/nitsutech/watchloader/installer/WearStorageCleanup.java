package com.nitsutech.watchloader.installer;

import android.content.Context;

import java.io.File;

/**
 * Deletes temporary incoming APK and split files immediately after installation or failure
 * so watch storage stays clean.
 */
public final class WearStorageCleanup {

    private WearStorageCleanup() {
    }

    public static File getIncomingDir(Context context) {
        File dir = new File(context.getCacheDir(), "incoming");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static void deleteTransferArtifacts(Context context, String transferId) {
        if (transferId == null || transferId.isEmpty()) {
            return;
        }
        File incomingDir = new File(context.getCacheDir(), "incoming");
        if (!incomingDir.exists()) {
            return;
        }
        File[] files = incomingDir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.getName().startsWith(transferId)) {
                deleteRecursively(f);
            }
        }
    }

    public static void clearAllIncoming(Context context) {
        File incomingDir = new File(context.getCacheDir(), "incoming");
        deleteRecursively(incomingDir);
    }

    public static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
