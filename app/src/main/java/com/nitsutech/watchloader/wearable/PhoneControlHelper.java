package com.nitsutech.watchloader.wearable;

import android.Manifest;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import java.net.Inet4Address;
import java.net.InetAddress;

/**
 * Local phone Wi-Fi IP, ADB Wi-Fi toggle, and Wireless Debugging shortcut helpers.
 */
public final class PhoneControlHelper {

    private PhoneControlHelper() {
    }

    public static boolean hasWriteSecureSettings(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isAdbWifiEnabled(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", 0) == 1;
    }

    public static String resolveActiveWifiIpv4(Context context) {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            return "";
        }
        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                LinkProperties lp = cm.getLinkProperties(network);
                if (lp != null) {
                    for (LinkAddress la : lp.getLinkAddresses()) {
                        InetAddress addr = la.getAddress();
                        if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                            return addr.getHostAddress();
                        }
                    }
                }
            }
        }
        return "";
    }

    public static String setAdbWifiEnabled(Context context, boolean enable) {
        if (!hasWriteSecureSettings(context)) {
            return "Missing WRITE_SECURE_SETTINGS on phone";
        }
        try {
            ContentResolver cr = context.getContentResolver();
            if (enable) {
                Settings.Global.putInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1);
                Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                Settings.Global.putInt(cr, "adb_wifi_enabled", 1);
            } else {
                Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
            }
            return "";
        } catch (SecurityException e) {
            return e.getMessage() != null ? e.getMessage() : "SecurityException";
        }
    }

    public static boolean openWirelessDebuggingSettings(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent[] directCandidates = new Intent[]{
                new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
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
}
