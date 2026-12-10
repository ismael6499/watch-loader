package com.nitsutech.watchloader.wearable;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;

import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;

import java.util.Arrays;

/**
 * Builds watch status snapshots and executes remote Wi-Fi / ADB Wi-Fi control commands.
 */
public final class WatchControlHandler {

    private WatchControlHandler() {
    }

    public static WatchStatus buildStatus(Context context, String targetPkg, boolean probeMdnsIfNeeded) {
        boolean canInstall = context.getPackageManager().canRequestPackageInstalls();
        boolean hasSecure = WatchWifiHelper.hasWriteSecureSettings(context);
        boolean busy = WatchStateBus.getInstance().getSnapshot().isBusy();

        String installedVersionName = "";
        long installedVersionCode = -1L;
        if (targetPkg != null && !targetPkg.isEmpty()) {
            try {
                PackageInfo info = getInstalledPackageInfo(context, targetPkg);
                installedVersionName = info.versionName != null ? info.versionName : "";
                installedVersionCode = info.getLongVersionCode();
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }

        ContentResolver cr = context.getContentResolver();
        boolean adbEnabled = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1;
        boolean adbWifiEnabled = Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1;

        boolean wifiEnabled = WatchWifiHelper.isWifiEnabled(context);
        String wifiIp = WatchWifiHelper.resolveActiveWifiIpv4(context);
        boolean wifiConnected = !wifiIp.isEmpty();

        int adbPort = -1;
        if (adbWifiEnabled) {
            if (probeMdnsIfNeeded && wifiConnected) {
                adbPort = WatchWifiHelper.discoverAdbWifiPort(context, wifiIp, 1800L);
            } else {
                adbPort = WatchWifiHelper.getCachedAdbPort();
            }
        } else {
            WatchWifiHelper.clearCachedAdbPort();
        }

        return new WatchStatus(
                canInstall,
                hasSecure,
                busy,
                Build.MODEL,
                Build.VERSION.SDK_INT,
                installedVersionName,
                installedVersionCode,
                Arrays.asList(Build.SUPPORTED_ABIS),
                wifiEnabled,
                wifiConnected,
                wifiIp,
                adbEnabled,
                adbWifiEnabled,
                adbPort
        );
    }

    public static WatchControlResult handleCommand(Context context, String command, String targetPkg) {
        if (command == null) {
            return new WatchControlResult(false, "Empty command", buildStatus(context, targetPkg, false));
        }

        switch (command) {
            case WatchProtocol.CMD_ENABLE_WIFI: {
                try {
                    WatchWifiKeepAliveService.start(context);
                } catch (Exception ignored) {
                }
                String ip = WatchWifiHelper.setPersistentWifiActive(context, true, 5_000L);
                boolean ok = !ip.isEmpty();
                return new WatchControlResult(
                        ok,
                        ok ? "" : "Watch Wi-Fi is still connecting",
                        buildStatus(context, targetPkg, ok));
            }

            case WatchProtocol.CMD_DISABLE_WIFI:
                if (WatchWifiHelper.hasWriteSecureSettings(context)) {
                    try {
                        ContentResolver cr = context.getContentResolver();
                        Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
                        Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 0);
                        WatchWifiHelper.clearCachedAdbPort();
                    } catch (Exception ignored) {
                    }
                }
                WatchWifiKeepAliveService.stop(context);
                WatchWifiHelper.setPersistentWifiActive(context, false);
                return new WatchControlResult(true, "", buildStatus(context, targetPkg, false));

            case WatchProtocol.CMD_ENABLE_ADB_WIFI:
                return setAdbWifiEnabled(context, true, targetPkg);

            case WatchProtocol.CMD_DISABLE_ADB_WIFI:
                return setAdbWifiEnabled(context, false, targetPkg);

            case WatchProtocol.CMD_OPEN_WIRELESS_DEBUGGING: {
                boolean openedDev = openWirelessDebuggingSettings(context);
                return new WatchControlResult(
                        openedDev,
                        openedDev ? "" : "Unable to open Wireless Debugging settings",
                        buildStatus(context, targetPkg, false));
            }

            case WatchProtocol.CMD_OPEN_WIFI_SETTINGS: {
                boolean openedWifi = openWifiSettings(context);
                return new WatchControlResult(
                        openedWifi,
                        openedWifi ? "" : "Unable to open Wi-Fi settings",
                        buildStatus(context, targetPkg, false));
            }

            default:
                return new WatchControlResult(false, "Unknown command: " + command,
                        buildStatus(context, targetPkg, false));
        }
    }

    private static WatchControlResult setAdbWifiEnabled(Context context, boolean enable, String targetPkg) {
        if (!WatchWifiHelper.hasWriteSecureSettings(context)) {
            return new WatchControlResult(
                    false,
                    "Missing WRITE_SECURE_SETTINGS permission",
                    buildStatus(context, targetPkg, false));
        }
        try {
            ContentResolver cr = context.getContentResolver();
            if (enable) {
                WatchWifiHelper.clearCachedAdbPort();
                try {
                    WatchWifiKeepAliveService.start(context);
                } catch (Exception ignored) {
                }
                String wifiIp = WatchWifiHelper.setPersistentWifiActive(context, true, 8_000L);
                if (wifiIp.isEmpty()) {
                    WatchWifiKeepAliveService.stop(context);
                    WatchWifiHelper.setPersistentWifiActive(context, false);
                    return new WatchControlResult(
                            false,
                            "Watch Wi-Fi could not connect yet. Wait a few seconds and retry.",
                            buildStatus(context, targetPkg, false));
                }
                Settings.Global.putInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1);
                Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                Settings.Global.putInt(cr, "adb_wifi_enabled", 1);

                try {
                    Thread.sleep(900L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                int discoveredPort = WatchWifiHelper.discoverAdbWifiPort(context, wifiIp, 3500L);
                return new WatchControlResult(
                        true, "", buildStatus(context, targetPkg, discoveredPort <= 0));
            } else {
                Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
                Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 0);
                WatchWifiHelper.clearCachedAdbPort();
                WatchWifiKeepAliveService.stop(context);
                WatchWifiHelper.setPersistentWifiActive(context, false);
            }
            return new WatchControlResult(true, "", buildStatus(context, targetPkg, false));
        } catch (SecurityException e) {
            return new WatchControlResult(
                    false,
                    e.getMessage() != null ? e.getMessage() : "SecurityException",
                    buildStatus(context, targetPkg, false));
        }
    }

    public static boolean openWirelessDebuggingSettings(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent[] directCandidates = new Intent[]{
                new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
                new Intent().setComponent(new ComponentName(
                        "com.google.android.apps.wearable.settings",
                        "com.google.android.clockwork.settings.development.WirelessDebuggingActivity")),
                new Intent().setComponent(new ComponentName(
                        "com.samsung.android.wearable.settings",
                        "com.android.settings.Settings$WirelessDebuggingActivity")),
                new Intent().setComponent(new ComponentName(
                        "com.android.settings",
                        "com.android.settings.Settings$WirelessDebuggingActivity"))
        };

        for (Intent candidate : directCandidates) {
            ResolveInfo info = pm.resolveActivity(candidate, 0);
            if (info != null && info.activityInfo != null && info.activityInfo.exported) {
                candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(candidate);
                    return true;
                } catch (Exception ignored) {
                }
            }
        }

        // Fallback: open Developer Options scrolled/highlighted to Wireless debugging
        Intent devIntent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        devIntent.putExtra(":settings:fragment_args_key", "toggle_adb_wireless");
        devIntent.putExtra(":settings:show_fragment",
                "com.android.settings.development.WirelessDebuggingFragment");
        devIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(devIntent);
            return true;
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean openWifiSettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo getInstalledPackageInfo(Context context, String pkgName)
            throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return context.getPackageManager().getPackageInfo(
                    pkgName, PackageManager.PackageInfoFlags.of(0));
        }
        return context.getPackageManager().getPackageInfo(pkgName, 0);
    }
}
