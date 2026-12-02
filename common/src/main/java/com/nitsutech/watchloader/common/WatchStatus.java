package com.nitsutech.watchloader.common;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Watch capability, permission, Wi-Fi, and ADB Wi-Fi status returned via MessageClient RPC.
 */
public final class WatchStatus {

    public final boolean canInstall;
    public final boolean hasWriteSecureSettings;
    public final boolean busy;
    public final String watchModel;
    public final int sdkInt;
    public final String installedVersionName;
    public final long installedVersionCode;
    public final List<String> supportedAbis;

    public final boolean wifiEnabled;
    public final boolean wifiConnected;
    public final String wifiIp;
    public final boolean adbEnabled;
    public final boolean adbWifiEnabled;
    public final int adbWifiPort;

    public WatchStatus(
            boolean canInstall,
            boolean hasWriteSecureSettings,
            boolean busy,
            String watchModel,
            int sdkInt,
            String installedVersionName,
            long installedVersionCode,
            List<String> supportedAbis,
            boolean wifiEnabled,
            boolean wifiConnected,
            String wifiIp,
            boolean adbEnabled,
            boolean adbWifiEnabled,
            int adbWifiPort) {
        this.canInstall = canInstall;
        this.hasWriteSecureSettings = hasWriteSecureSettings;
        this.busy = busy;
        this.watchModel = watchModel == null ? "" : watchModel;
        this.sdkInt = sdkInt;
        this.installedVersionName = installedVersionName == null ? "" : installedVersionName;
        this.installedVersionCode = installedVersionCode;
        this.supportedAbis = supportedAbis == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(supportedAbis));
        this.wifiEnabled = wifiEnabled;
        this.wifiConnected = wifiConnected;
        this.wifiIp = wifiIp == null ? "" : wifiIp;
        this.adbEnabled = adbEnabled;
        this.adbWifiEnabled = adbWifiEnabled;
        this.adbWifiPort = adbWifiPort;
    }

    public boolean isTargetPackageInstalled() {
        return installedVersionCode > 0 || !installedVersionName.isEmpty();
    }

    public JSONObject toJsonObject() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("canInstall", canInstall);
            obj.put("hasWriteSecureSettings", hasWriteSecureSettings);
            obj.put("busy", busy);
            obj.put("watchModel", watchModel);
            obj.put("sdkInt", sdkInt);
            obj.put("installedVersionName", installedVersionName);
            obj.put("installedVersionCode", installedVersionCode);
            JSONArray abis = new JSONArray();
            for (String abi : supportedAbis) {
                abis.put(abi);
            }
            obj.put("supportedAbis", abis);
            obj.put("wifiEnabled", wifiEnabled);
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

    public static WatchStatus fromJsonObject(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        JSONArray abisArr = obj.optJSONArray("supportedAbis");
        List<String> abis = new ArrayList<>();
        if (abisArr != null) {
            for (int i = 0; i < abisArr.length(); i++) {
                String abi = abisArr.optString(i, "");
                if (!abi.isEmpty()) {
                    abis.add(abi);
                }
            }
        }
        return new WatchStatus(
                obj.optBoolean("canInstall", false),
                obj.optBoolean("hasWriteSecureSettings", false),
                obj.optBoolean("busy", false),
                obj.optString("watchModel", ""),
                obj.optInt("sdkInt", 0),
                obj.optString("installedVersionName", ""),
                obj.optLong("installedVersionCode", -1L),
                abis,
                obj.optBoolean("wifiEnabled", false),
                obj.optBoolean("wifiConnected", false),
                obj.optString("wifiIp", ""),
                obj.optBoolean("adbEnabled", false),
                obj.optBoolean("adbWifiEnabled", false),
                obj.optInt("adbWifiPort", -1)
        );
    }

    public static WatchStatus fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return fromJsonObject(new JSONObject(new String(bytes, StandardCharsets.UTF_8)));
        } catch (JSONException e) {
            return null;
        }
    }

    public static byte[] buildRequestBytes(String targetPackageName) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("packageName", targetPackageName == null ? "" : targetPackageName);
        } catch (JSONException ignored) {
        }
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static String parseRequestPackageName(byte[] bytes) {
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
