package com.nitsutech.watchloader.common;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Phone Wi-Fi and ADB Wi-Fi status / control RPC payload returned to the watch.
 */
public final class PhoneAdbStatus {

    public final boolean success;
    public final String errorMessage;
    public final String phoneModel;
    public final boolean hasWriteSecureSettings;
    public final boolean wifiConnected;
    public final String wifiIp;
    public final boolean adbEnabled;
    public final boolean adbWifiEnabled;
    public final int adbWifiPort;

    public PhoneAdbStatus(
            boolean success,
            String errorMessage,
            String phoneModel,
            boolean hasWriteSecureSettings,
            boolean wifiConnected,
            String wifiIp,
            boolean adbEnabled,
            boolean adbWifiEnabled,
            int adbWifiPort) {
        this.success = success;
        this.errorMessage = errorMessage == null ? "" : errorMessage;
        this.phoneModel = phoneModel == null ? "" : phoneModel;
        this.hasWriteSecureSettings = hasWriteSecureSettings;
        this.wifiConnected = wifiConnected;
        this.wifiIp = wifiIp == null ? "" : wifiIp;
        this.adbEnabled = adbEnabled;
        this.adbWifiEnabled = adbWifiEnabled;
        this.adbWifiPort = adbWifiPort;
    }

    public JSONObject toJsonObject() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("success", success);
            obj.put("errorMessage", errorMessage);
            obj.put("phoneModel", phoneModel);
            obj.put("hasWriteSecureSettings", hasWriteSecureSettings);
            obj.put("wifiConnected", wifiConnected);
            obj.put("wifiIp", wifiIp);
            obj.put("adbEnabled", adbEnabled);
            obj.put("adbWifiEnabled", adbWifiEnabled);
            obj.put("adbWifiPort", adbWifiPort);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public byte[] toBytes() {
        return toJsonObject().toString().getBytes(StandardCharsets.UTF_8);
    }

    public static PhoneAdbStatus fromJsonObject(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        return new PhoneAdbStatus(
                obj.optBoolean("success", false),
                obj.optString("errorMessage", ""),
                obj.optString("phoneModel", ""),
                obj.optBoolean("hasWriteSecureSettings", false),
                obj.optBoolean("wifiConnected", false),
                obj.optString("wifiIp", ""),
                obj.optBoolean("adbEnabled", false),
                obj.optBoolean("adbWifiEnabled", false),
                obj.optInt("adbWifiPort", -1)
        );
    }

    public static PhoneAdbStatus fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return fromJsonObject(new JSONObject(new String(bytes, StandardCharsets.UTF_8)));
        } catch (JSONException e) {
            return null;
        }
    }

    public static byte[] buildCommandBytes(String command) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("command", command == null ? "" : command);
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
}
