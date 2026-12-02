package com.nitsutech.watchloader.common;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Progress event sent from the watch back to the phone during reception and installation.
 */
public final class InstallProgress {

    public final String transferId;
    public final String stage;
    public final long bytesReceived;
    public final long totalBytes;

    public InstallProgress(String transferId, String stage, long bytesReceived, long totalBytes) {
        this.transferId = transferId == null ? "" : transferId;
        this.stage = stage == null ? "" : stage;
        this.bytesReceived = bytesReceived;
        this.totalBytes = totalBytes;
    }

    public int getPercent() {
        if (totalBytes <= 0L) {
            return 0;
        }
        int pct = (int) ((bytesReceived * 100L) / totalBytes);
        return Math.max(0, Math.min(100, pct));
    }

    public byte[] toBytes() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("transferId", transferId);
            obj.put("stage", stage);
            obj.put("bytesReceived", bytesReceived);
            obj.put("totalBytes", totalBytes);
        } catch (JSONException ignored) {
        }
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static InstallProgress fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            return new InstallProgress(
                    obj.optString("transferId", ""),
                    obj.optString("stage", ""),
                    obj.optLong("bytesReceived", 0L),
                    obj.optLong("totalBytes", 0L)
            );
        } catch (JSONException e) {
            return null;
        }
    }
}
