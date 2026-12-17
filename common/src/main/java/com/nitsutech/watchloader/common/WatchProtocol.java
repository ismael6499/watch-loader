package com.nitsutech.watchloader.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Shared Wearable Data Layer constants and stream framing helpers for Phone and Watch modules.
 */
public final class WatchProtocol {

    public static final String CAPABILITY_WATCH_APP = "watchloader_wear_app";
    public static final String CAPABILITY_PHONE_APP = "watchloader_phone_app";

    public static final String PATH_STATUS_REQUEST = "/watchloader/status";
    public static final String PATH_CONTROL_REQUEST = "/watchloader/control";
    public static final String PATH_PHONE_STATUS_REQUEST = "/watchloader/phone/status";
    public static final String PATH_PHONE_CONTROL_REQUEST = "/watchloader/phone/control";
    public static final String PATH_WIFI_PREPARE = "/watchloader/wifi/prepare";
    public static final String PATH_WIFI_CANCEL = "/watchloader/wifi/cancel";
    public static final String PATH_TRANSFER_CANCEL = "/watchloader/cancel";
    public static final String PATH_TRANSFER_PROGRESS = "/watchloader/progress";
    public static final String PATH_INSTALL_RESULT = "/watchloader/result";
    public static final String CHANNEL_INSTALL_PREFIX = "/watchloader/install/";

    public static final String CMD_ENABLE_WIFI = "ENABLE_WIFI";
    public static final String CMD_DISABLE_WIFI = "DISABLE_WIFI";
    public static final String CMD_ENABLE_ADB_WIFI = "ENABLE_ADB_WIFI";
    public static final String CMD_DISABLE_ADB_WIFI = "DISABLE_ADB_WIFI";
    public static final String CMD_OPEN_WIRELESS_DEBUGGING = "OPEN_WIRELESS_DEBUGGING";
    public static final String CMD_OPEN_WIFI_SETTINGS = "OPEN_WIFI_SETTINGS";

    public static final String BUNDLE_TYPE_APK = "apk";
    public static final String BUNDLE_TYPE_ARCHIVE = "archive";

    public static final String STAGE_RECEIVING = "RECEIVING";
    public static final String STAGE_INSTALLING = "INSTALLING";
    public static final String STAGE_PENDING_USER = "PENDING_USER";

    public static final String STATUS_KEY_SUCCESS = "SUCCESS";
    public static final String STATUS_KEY_PENDING_USER = "PENDING_USER_ACTION";
    public static final String STATUS_KEY_PERMISSION_DENIED = "PERMISSION_DENIED";
    public static final String STATUS_KEY_TRANSFER_FAILED = "TRANSFER_FAILED";
    public static final String STATUS_KEY_CANCELLED = "CANCELLED";
    public static final String STATUS_KEY_NO_COMPATIBLE_APK = "NO_COMPATIBLE_APK";
    public static final String STATUS_KEY_FAILURE = "FAILURE";
    public static final String STATUS_KEY_FAILURE_ABORTED = "FAILURE_ABORTED";
    public static final String STATUS_KEY_FAILURE_BLOCKED = "FAILURE_BLOCKED";
    public static final String STATUS_KEY_FAILURE_CONFLICT = "FAILURE_CONFLICT";
    public static final String STATUS_KEY_FAILURE_INCOMPATIBLE = "FAILURE_INCOMPATIBLE";
    public static final String STATUS_KEY_FAILURE_INVALID = "FAILURE_INVALID";
    public static final String STATUS_KEY_FAILURE_STORAGE = "FAILURE_STORAGE";
    public static final String STATUS_KEY_FAILURE_TIMEOUT = "FAILURE_TIMEOUT";

    public static final String ADB_GRANT_INSTALL_CMD =
            "adb shell appops set com.nitsutech.watchloader REQUEST_INSTALL_PACKAGES allow";
    public static final String ADB_GRANT_SECURE_CMD =
            "adb shell pm grant com.nitsutech.watchloader android.permission.WRITE_SECURE_SETTINGS";
    public static final String ADB_GRANT_NOTIF_CMD =
            "adb shell pm grant com.nitsutech.watchloader android.permission.POST_NOTIFICATIONS";
    public static final String ADB_GRANT_ALL_CMD =
            ADB_GRANT_INSTALL_CMD + " && " + ADB_GRANT_SECURE_CMD + " && " + ADB_GRANT_NOTIF_CMD;

    public static final String MDNS_ADB_CONNECT_TYPE = "_adb-tls-connect._tcp.";

    private static final int MAX_HEADER_BYTES = 256 * 1024;
    private static final int MAGIC_V1 = 0x574C3031; // "WL01"

    private WatchProtocol() {
    }

    /**
     * Writes an authentication token frame for direct Wi-Fi TCP transfers.
     */
    public static void writeAuthToken(OutputStream out, String token) throws IOException {
        byte[] bytes = (token == null ? "" : token).getBytes(StandardCharsets.UTF_8);
        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(bytes.length);
        dos.write(bytes);
        dos.flush();
    }

    /**
     * Reads an authentication token frame written by {@link #writeAuthToken(OutputStream, String)}.
     */
    public static String readAuthToken(InputStream in) throws IOException {
        DataInputStream dis = new DataInputStream(in);
        int len = dis.readInt();
        if (len <= 0 || len > 512) {
            throw new IOException("Invalid auth token length: " + len);
        }
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * Writes a framed header (magic + length + UTF-8 JSON) before streaming the APK payload.
     */
    public static void writeFramedHeader(OutputStream out, TransferMetadata metadata) throws IOException {
        byte[] jsonBytes = metadata.toJsonString().getBytes(StandardCharsets.UTF_8);
        if (jsonBytes.length > MAX_HEADER_BYTES) {
            throw new IOException("Header exceeds max size");
        }
        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(MAGIC_V1);
        dos.writeInt(jsonBytes.length);
        dos.write(jsonBytes);
        dos.flush();
    }

    /**
     * Reads the framed header written by {@link #writeFramedHeader(OutputStream, TransferMetadata)}.
     */
    public static TransferMetadata readFramedHeader(InputStream in) throws IOException {
        DataInputStream dis = new DataInputStream(in);
        int magic = dis.readInt();
        if (magic != MAGIC_V1) {
            throw new IOException("Invalid WatchLoader stream header magic");
        }
        int len = dis.readInt();
        if (len <= 0 || len > MAX_HEADER_BYTES) {
            throw new IOException("Invalid WatchLoader header length: " + len);
        }
        byte[] jsonBytes = new byte[len];
        dis.readFully(jsonBytes);
        return TransferMetadata.fromJsonString(new String(jsonBytes, StandardCharsets.UTF_8));
    }
}
