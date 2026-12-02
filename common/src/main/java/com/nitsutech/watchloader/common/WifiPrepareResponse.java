package com.nitsutech.watchloader.common;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Response from the watch after preparing an ephemeral Wi-Fi TCP upload socket.
 */
public final class WifiPrepareResponse {

    public final boolean ready;
    public final String host;
    public final int port;
    public final String token;
    public final String errorMessage;

    public WifiPrepareResponse(
            boolean ready,
            String host,
            int port,
            String token,
            String errorMessage) {
        this.ready = ready;
        this.host = host == null ? "" : host;
        this.port = port;
        this.token = token == null ? "" : token;
        this.errorMessage = errorMessage == null ? "" : errorMessage;
    }

    public byte[] toBytes() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ready", ready);
            obj.put("host", host);
            obj.put("port", port);
            obj.put("token", token);
            obj.put("errorMessage", errorMessage);
        } catch (JSONException ignored) {
        }
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static WifiPrepareResponse fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            return new WifiPrepareResponse(
                    obj.optBoolean("ready", false),
                    obj.optString("host", ""),
                    obj.optInt("port", -1),
                    obj.optString("token", ""),
                    obj.optString("errorMessage", "")
            );
        } catch (JSONException e) {
            return null;
        }
    }
}
