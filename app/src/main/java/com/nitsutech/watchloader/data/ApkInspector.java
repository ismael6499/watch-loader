package com.nitsutech.watchloader.data;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;

import com.nitsutech.watchloader.common.FormatUtils;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchProtocol;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Stages a content Uri into app cache and extracts APK / split archive metadata.
 */
public final class ApkInspector {

    private static final int BUFFER_SIZE = 16 * 1024;

    private ApkInspector() {
    }

    public static StagedPackage stageAndInspect(Context context, Uri uri) throws IOException {
        File stagingDir = new File(context.getCacheDir(), "staged");
        clearDirectory(stagingDir);
        if (!stagingDir.exists() && !stagingDir.mkdirs()) {
            throw new IOException("Unable to create staging directory");
        }

        String displayName = FormatUtils.sanitizeFileName(resolveDisplayName(context, uri));
        File stagedFile = new File(stagingDir, displayName);

        long totalBytes = 0L;
        MessageDigest digest = newSha256();
        ContentResolver resolver = context.getContentResolver();
        try (InputStream in = resolver.openInputStream(uri);
             FileOutputStream out = new FileOutputStream(stagedFile)) {
            if (in == null) {
                throw new IOException("Cannot open input stream for Uri");
            }
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (digest != null) {
                    digest.update(buffer, 0, read);
                }
                totalBytes += read;
            }
            out.flush();
        }

        if (totalBytes <= 0L) {
            throw new IOException("Empty package file");
        }

        String sha256 = digest != null ? FormatUtils.bytesToHex(digest.digest()) : "";
        String transferId = UUID.randomUUID().toString();

        PackageManager pm = context.getPackageManager();
        PackageInfo directInfo = readArchiveInfo(pm, stagedFile.getAbsolutePath());
        if (directInfo != null) {
            String pkgName = directInfo.packageName;
            String versionName = directInfo.versionName != null ? directInfo.versionName : "1.0";
            long versionCode = getLongVersionCode(directInfo);
            String label = loadLabel(pm, directInfo, stagedFile.getAbsolutePath(), displayName);
            Drawable icon = loadIcon(pm, directInfo, stagedFile.getAbsolutePath());
            TransferMetadata meta = new TransferMetadata(
                    transferId,
                    displayName,
                    WatchProtocol.BUNDLE_TYPE_APK,
                    pkgName,
                    label,
                    versionName,
                    versionCode,
                    totalBytes,
                    1,
                    sha256
            );
            return new StagedPackage(stagedFile, meta, icon);
        }

        return inspectArchive(pm, stagingDir, stagedFile, displayName, transferId, totalBytes, sha256);
    }

    private static StagedPackage inspectArchive(
            PackageManager pm,
            File stagingDir,
            File archiveFile,
            String displayName,
            String transferId,
            long totalBytes,
            String sha256) throws IOException {
        List<String> apkEntries = new ArrayList<>();
        String baseEntryName = null;
        File tempInspectApk = new File(stagingDir, "inspect_base.apk");

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(archiveFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                if (!name.toLowerCase(Locale.US).endsWith(".apk")) {
                    continue;
                }
                apkEntries.add(name);
                if (baseEntryName == null || isPreferredBaseEntry(name)) {
                    baseEntryName = name;
                    copyCurrentEntry(zis, tempInspectApk);
                }
            }
        }

        if (apkEntries.isEmpty() || !tempInspectApk.exists()) {
            deleteQuietly(tempInspectApk);
            throw new IOException("No valid APK entries found");
        }

        PackageInfo baseInfo = readArchiveInfo(pm, tempInspectApk.getAbsolutePath());
        if (baseInfo == null) {
            deleteQuietly(tempInspectApk);
            throw new IOException("Unable to parse base APK inside archive");
        }

        String pkgName = baseInfo.packageName;
        String versionName = baseInfo.versionName != null ? baseInfo.versionName : "1.0";
        long versionCode = getLongVersionCode(baseInfo);
        String label = loadLabel(pm, baseInfo, tempInspectApk.getAbsolutePath(), displayName);
        Drawable icon = loadIcon(pm, baseInfo, tempInspectApk.getAbsolutePath());
        deleteQuietly(tempInspectApk);

        TransferMetadata meta = new TransferMetadata(
                transferId,
                displayName,
                WatchProtocol.BUNDLE_TYPE_ARCHIVE,
                pkgName,
                label,
                versionName,
                versionCode,
                totalBytes,
                apkEntries.size(),
                sha256
        );
        return new StagedPackage(archiveFile, meta, icon);
    }

    private static boolean isPreferredBaseEntry(String entryName) {
        String lower = new File(entryName).getName().toLowerCase(Locale.US);
        return lower.equals("base-master.apk")
                || lower.equals("base.apk")
                || lower.startsWith("base-master");
    }

    private static void copyCurrentEntry(ZipInputStream zis, File dest) throws IOException {
        try (FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int read;
            while ((read = zis.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            out.flush();
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo readArchiveInfo(PackageManager pm, String apkPath) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(PackageManager.GET_META_DATA));
        }
        return pm.getPackageArchiveInfo(apkPath, PackageManager.GET_META_DATA);
    }

    @SuppressWarnings("deprecation")
    private static long getLongVersionCode(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return info.getLongVersionCode();
        }
        return info.versionCode;
    }

    private static String loadLabel(PackageManager pm, PackageInfo info, String apkPath, String fallback) {
        ApplicationInfo appInfo = info.applicationInfo;
        if (appInfo == null) {
            return fallback;
        }
        appInfo.sourceDir = apkPath;
        appInfo.publicSourceDir = apkPath;
        CharSequence label = appInfo.loadLabel(pm);
        return label != null && label.length() > 0 ? label.toString() : info.packageName;
    }

    private static Drawable loadIcon(PackageManager pm, PackageInfo info, String apkPath) {
        ApplicationInfo appInfo = info.applicationInfo;
        if (appInfo == null) {
            return null;
        }
        appInfo.sourceDir = apkPath;
        appInfo.publicSourceDir = apkPath;
        return appInfo.loadIcon(pm);
    }

    private static String resolveDisplayName(Context context, Uri uri) {
        if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) {
                        String name = cursor.getString(idx);
                        if (name != null && !name.trim().isEmpty()) {
                            return name;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        String lastSegment = uri.getLastPathSegment();
        return lastSegment != null ? lastSegment : "package.apk";
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    public static void clearStagingCache(Context context) {
        clearDirectory(new File(context.getCacheDir(), "staged"));
    }

    private static void clearDirectory(File dir) {
        if (!dir.exists()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    clearDirectory(child);
                }
                deleteQuietly(child);
            }
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
