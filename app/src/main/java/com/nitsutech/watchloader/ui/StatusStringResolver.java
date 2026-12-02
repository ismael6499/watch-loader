package com.nitsutech.watchloader.ui;

import android.content.Context;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.common.WatchProtocol;

/**
 * Maps protocol status keys into localized human-readable explanations.
 */
public final class StatusStringResolver {

    private StatusStringResolver() {
    }

    public static String describeStatus(Context context, String statusKey) {
        if (statusKey == null) {
            return context.getString(R.string.status_desc_failure);
        }
        switch (statusKey) {
            case WatchProtocol.STATUS_KEY_SUCCESS:
                return context.getString(R.string.status_desc_success);
            case WatchProtocol.STATUS_KEY_FAILURE_ABORTED:
                return context.getString(R.string.status_desc_aborted);
            case WatchProtocol.STATUS_KEY_FAILURE_BLOCKED:
                return context.getString(R.string.status_desc_blocked);
            case WatchProtocol.STATUS_KEY_FAILURE_CONFLICT:
                return context.getString(R.string.status_desc_conflict);
            case WatchProtocol.STATUS_KEY_FAILURE_INCOMPATIBLE:
                return context.getString(R.string.status_desc_incompatible);
            case WatchProtocol.STATUS_KEY_FAILURE_INVALID:
                return context.getString(R.string.status_desc_invalid);
            case WatchProtocol.STATUS_KEY_FAILURE_STORAGE:
                return context.getString(R.string.status_desc_storage);
            case WatchProtocol.STATUS_KEY_FAILURE_TIMEOUT:
                return context.getString(R.string.status_desc_timeout);
            case WatchProtocol.STATUS_KEY_PERMISSION_DENIED:
                return context.getString(R.string.status_desc_permission_denied);
            case WatchProtocol.STATUS_KEY_NO_COMPATIBLE_APK:
                return context.getString(R.string.status_desc_no_compatible_apk);
            case WatchProtocol.STATUS_KEY_TRANSFER_FAILED:
                return context.getString(R.string.status_desc_transfer_failed);
            case WatchProtocol.STATUS_KEY_CANCELLED:
                return context.getString(R.string.status_desc_cancelled);
            default:
                return context.getString(R.string.status_desc_failure);
        }
    }
}
