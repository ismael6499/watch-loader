package com.nitsutech.watchloader.common;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/**
 * Metadata sent at the head of a Wearable Channel stream describing the APK or split archive.
 */
public final class TransferMetadata {

    public final String transferId;
    public final String fileName;
    public final String bundleType;
    public final String packageName;
    public final String appLabel;
    public final String versionName;
    public final long versionCode;
    public final long totalBytes;
    public final int splitCount;
    public final String sha256;

    public TransferMetadata(
            String transferId,
            String fileName,
            String bundleType,
            String packageName,
            String appLabel,
            String versionName,
            long versionCode,
            long totalBytes,
            int splitCount,
            String sha256) {
        this.transferId = nonNull(transferId);
        this.fileName = nonNull(fileName);
        this.bundleType = nonNull(bundleType);
        this.packageName = nonNull(packageName);
        this.appLabel = nonNull(appLabel);
        this.versionName = nonNull(versionName);
        this.versionCode = versionCode;
        this.totalBytes = totalBytes;
        this.splitCount = splitCount;
        this.sha256 = nonNull(sha256);
    }

    public String toJsonString() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("transferId", transferId);
            obj.put("fileName", fileName);
            obj.put("bundleType", bundleType);
            obj.put("packageName", packageName);
            obj.put("appLabel", appLabel);
            obj.put("versionName", versionName);
            obj.put("versionCode", versionCode);
            obj.put("totalBytes", totalBytes);
            obj.put("splitCount", splitCount);
            obj.put("sha256", sha256);
        } catch (JSONException ignored) {
        }
        return obj.toString();
    }

    public static TransferMetadata fromJsonString(String json) throws IOException {
        try {
            JSONObject obj = new JSONObject(json);
            return new TransferMetadata(
                    obj.optString("transferId", ""),
                    obj.optString("fileName", "package.apk"),
                    obj.optString("bundleType", WatchProtocol.BUNDLE_TYPE_APK),
                    obj.optString("packageName", ""),
                    obj.optString("appLabel", ""),
                    obj.optString("versionName", ""),
                    obj.optLong("versionCode", 0L),
                    obj.optLong("totalBytes", 0L),
                    obj.optInt("splitCount", 1),
                    obj.optString("sha256", "")
            );
        } catch (JSONException e) {
            throw new IOException("Malformed TransferMetadata JSON", e);
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
