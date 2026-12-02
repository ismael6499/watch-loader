package com.nitsutech.watchloader.common;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * RPC request/response for remote watch Wi-Fi and ADB Wi-Fi control commands.
 */
public final class WatchControlResult {

    public final boolean success;
    public final String errorMessage;
    public final WatchStatus status;

    public WatchControlResult(boolean success, String errorMessage, WatchStatus status) {
        this.success = success;
        this.errorMessage = errorMessage == null ? "" : errorMessage;
        this.status = status;
    }

    public byte[] toBytes() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("success", success);
            obj.put("errorMessage", errorMessage);
            if (status != null) {
                obj.put("status", status.toJsonObject());
            }
        } catch (JSONException ignored) {
        }
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static WatchControlResult fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            WatchStatus status = WatchStatus.fromJsonObject(obj.optJSONObject("status"));
            return new WatchControlResult(
                    obj.optBoolean("success", false),
                    obj.optString("errorMessage", ""),
                    status
            );
        } catch (JSONException e) {
            return null;
        }
    }

    public static byte[] buildCommandBytes(String command, String targetPackageName) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("command", command == null ? "" : command);
            obj.put("packageName", targetPackageName == null ? "" : targetPackageName);
        } catch (JSONException ignored) {
        }
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static String parseCommand(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        try {
            JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            return obj.optString("command", "");
        } catch (JSONException e) {
            return "";
        }
    }

    public static String parsePackageName(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        try {
            JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            return obj.optString("packageName", "");
        } catch (JSONException e) {
            return "";
        }
    }
}
