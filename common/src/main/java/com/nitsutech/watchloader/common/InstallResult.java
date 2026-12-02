package com.nitsutech.watchloader.common;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Final or intermediate PackageInstaller result transmitted between watch and phone and persisted in history.
 */
public final class InstallResult {

    public final String transferId;
    public final String packageName;
    public final String appLabel;
    public final String versionName;
    public final long versionCode;
    public final int statusCode;
    public final String statusKey;
    public final String statusMessage;
    public final boolean success;
    public final long timestampMs;

    public InstallResult(
            String transferId,
            String packageName,
            String appLabel,
            String versionName,
            long versionCode,
            int statusCode,
            String statusKey,
            String statusMessage,
            boolean success,
            long timestampMs) {
        this.transferId = nonNull(transferId);
        this.packageName = nonNull(packageName);
        this.appLabel = nonNull(appLabel);
        this.versionName = nonNull(versionName);
        this.versionCode = versionCode;
        this.statusCode = statusCode;
        this.statusKey = nonNull(statusKey);
        this.statusMessage = nonNull(statusMessage);
        this.success = success;
        this.timestampMs = timestampMs;
    }

    public JSONObject toJsonObject() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("transferId", transferId);
            obj.put("packageName", packageName);
            obj.put("appLabel", appLabel);
            obj.put("versionName", versionName);
            obj.put("versionCode", versionCode);
            obj.put("statusCode", statusCode);
            obj.put("statusKey", statusKey);
            obj.put("statusMessage", statusMessage);
            obj.put("success", success);
            obj.put("timestampMs", timestampMs);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public byte[] toBytes() {
        return toJsonObject().toString().getBytes(StandardCharsets.UTF_8);
    }

    public static InstallResult fromJsonObject(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        return new InstallResult(
                obj.optString("transferId", ""),
                obj.optString("packageName", ""),
                obj.optString("appLabel", ""),
                obj.optString("versionName", ""),
                obj.optLong("versionCode", 0L),
                obj.optInt("statusCode", -1),
                obj.optString("statusKey", WatchProtocol.STATUS_KEY_FAILURE),
                obj.optString("statusMessage", ""),
                obj.optBoolean("success", false),
                obj.optLong("timestampMs", System.currentTimeMillis())
        );
    }

    public static InstallResult fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return fromJsonObject(new JSONObject(new String(bytes, StandardCharsets.UTF_8)));
        } catch (JSONException e) {
            return null;
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
