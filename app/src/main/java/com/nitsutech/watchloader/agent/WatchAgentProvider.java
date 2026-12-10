package com.nitsutech.watchloader.agent;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nitsutech.watchloader.wearable.PhoneControlHelper;

import java.util.Locale;

/**
 * Synchronous ADB ContentProvider endpoint allowing an authorized agent
 * (via {@code adb shell content call --uri content://com.nitsutech.watchloader.agent --method ...})
 * to inspect, enable, renew, and release Watch ADB Wi-Fi when Phone ADB Wi-Fi is active.
 */
public class WatchAgentProvider extends ContentProvider {

    public static final String AUTHORITY = "com.nitsutech.watchloader.agent";

    public static final String METHOD_STATUS = "status";
    public static final String METHOD_ENABLE = "enable";
    public static final String METHOD_RENEW = "renew";
    public static final String METHOD_RELEASE = "release";
    public static final String METHOD_DISABLE = "disable";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        enforceAdbCaller();

        Context context = getContext();
        if (context == null) {
            Bundle err = new Bundle();
            err.putBoolean("ok", false);
            err.putString("errorCode", "NO_CONTEXT");
            err.putString("errorMessage", "Provider context unavailable.");
            return err;
        }

        long identity = Binder.clearCallingIdentity();
        try {
            String normalizedMethod = method.trim().toLowerCase(Locale.US);
            String nodeId = readStringParam(extras, "node_id", "");
            if (nodeId.isEmpty() && arg != null && !arg.trim().isEmpty()
                    && !"force".equalsIgnoreCase(arg.trim())) {
                nodeId = arg.trim();
            }

            switch (normalizedMethod) {
                case METHOD_STATUS:
                    return WatchAgentController.status(context, nodeId).toBundle();

                case METHOD_ENABLE: {
                    long timeoutMs = readLongParam(
                            extras, "timeout_ms", WatchAgentController.DEFAULT_ENABLE_TIMEOUT_MS);
                    return WatchAgentController.enable(context, nodeId, timeoutMs).toBundle();
                }

                case METHOD_RENEW:
                    return WatchAgentController.renew(context).toBundle();

                case METHOD_RELEASE: {
                    boolean force = readBooleanParam(extras, "force", false)
                            || (arg != null && "force".equalsIgnoreCase(arg.trim()));
                    return WatchAgentController.release(context, nodeId, force).toBundle();
                }

                case METHOD_DISABLE: {
                    boolean force = readBooleanParam(extras, "force", true);
                    return WatchAgentController.release(context, nodeId, force).toBundle();
                }

                default: {
                    Bundle err = new Bundle();
                    err.putBoolean("ok", false);
                    err.putString("errorCode", "UNKNOWN_METHOD");
                    err.putString("errorMessage", "Unsupported method: " + method
                            + ". Supported: status, enable, renew, release, disable.");
                    err.putBoolean("phoneAdbWifiEnabled", PhoneControlHelper.isAdbWifiEnabled(context));
                    err.putBoolean("agentControlEnabled", WatchAgentLeaseStore.isAgentControlEnabled(context));
                    return err;
                }
            }
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static void enforceAdbCaller() {
        int callingUid = Binder.getCallingUid();
        if (callingUid != Process.SHELL_UID
                && callingUid != Process.ROOT_UID
                && callingUid != Process.myUid()) {
            throw new SecurityException("WatchLoader agent endpoint is restricted to ADB shell.");
        }
    }

    private static String readStringParam(@Nullable Bundle extras, String key, String fallback) {
        if (extras == null || !extras.containsKey(key)) {
            return fallback;
        }
        String val = extras.getString(key);
        return val != null ? val.trim() : fallback;
    }

    private static boolean readBooleanParam(@Nullable Bundle extras, String key, boolean fallback) {
        if (extras == null || !extras.containsKey(key)) {
            return fallback;
        }
        Object raw = extras.get(key);
        if (raw instanceof Boolean) {
            return (Boolean) raw;
        }
        if (raw instanceof String) {
            return Boolean.parseBoolean(((String) raw).trim());
        }
        return fallback;
    }

    private static long readLongParam(@Nullable Bundle extras, String key, long fallback) {
        if (extras == null || !extras.containsKey(key)) {
            return fallback;
        }
        Object raw = extras.get(key);
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof String) {
            try {
                return Long.parseLong(((String) raw).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        enforceAdbCaller();
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        enforceAdbCaller();
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        enforceAdbCaller();
        throw new UnsupportedOperationException("Use content call");
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        enforceAdbCaller();
        throw new UnsupportedOperationException("Use content call");
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        enforceAdbCaller();
        throw new UnsupportedOperationException("Use content call");
    }
}
