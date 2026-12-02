package com.nitsutech.watchloader.common;

import android.content.pm.PackageInstaller;

/**
 * Maps Android PackageInstaller status codes into stable protocol keys.
 */
public final class PackageStatusMapper {

    private PackageStatusMapper() {
    }

    public static String mapStatusCode(int statusCode) {
        switch (statusCode) {
            case PackageInstaller.STATUS_SUCCESS:
                return WatchProtocol.STATUS_KEY_SUCCESS;
            case PackageInstaller.STATUS_PENDING_USER_ACTION:
                return WatchProtocol.STATUS_KEY_PENDING_USER;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return WatchProtocol.STATUS_KEY_FAILURE_ABORTED;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return WatchProtocol.STATUS_KEY_FAILURE_BLOCKED;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return WatchProtocol.STATUS_KEY_FAILURE_CONFLICT;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return WatchProtocol.STATUS_KEY_FAILURE_INCOMPATIBLE;
            case PackageInstaller.STATUS_FAILURE_INVALID:
                return WatchProtocol.STATUS_KEY_FAILURE_INVALID;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return WatchProtocol.STATUS_KEY_FAILURE_STORAGE;
            case PackageInstaller.STATUS_FAILURE_TIMEOUT:
                return WatchProtocol.STATUS_KEY_FAILURE_TIMEOUT;
            case PackageInstaller.STATUS_FAILURE:
            default:
                return WatchProtocol.STATUS_KEY_FAILURE;
        }
    }
}
