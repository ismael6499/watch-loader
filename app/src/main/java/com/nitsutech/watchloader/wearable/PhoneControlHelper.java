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
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.nitsutech.watchloader.agent.WatchAgentBus;
import com.nitsutech.watchloader.common.PhoneAdbStatus;
import com.nitsutech.watchloader.common.WatchProtocol;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

    public static boolean isAdbEnabled(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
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

    @SuppressWarnings("deprecation")
    public static int discoverAdbWifiPort(Context context, String expectedHostIp, long timeoutMs) {
        if (expectedHostIp == null || expectedHostIp.isEmpty()) {
            return -1;
        }
        NsdManager nsdManager = context.getApplicationContext().getSystemService(NsdManager.class);
        if (nsdManager == null) {
            return -1;
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger foundPort = new AtomicInteger(-1);

        NsdManager.DiscoveryListener discoveryListener = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                latch.countDown();
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }

            @Override
            public void onDiscoveryStarted(String serviceType) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                try {
                    nsdManager.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                        }

                        @Override
                        public void onServiceResolved(NsdServiceInfo info) {
                            InetAddress host = info.getHost();
                            String hostIp = host != null ? host.getHostAddress() : "";
                            int port = info.getPort();
                            if (port > 0 && expectedHostIp.equals(hostIp)) {
                                foundPort.set(port);
                                latch.countDown();
                            }
                        }
                    });
                } catch (Exception ignored) {
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
            }
        };

        try {
            nsdManager.discoverServices(
                    WatchProtocol.MDNS_ADB_CONNECT_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    discoveryListener);
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            try {
                nsdManager.stopServiceDiscovery(discoveryListener);
            } catch (Exception ignored) {
            }
        }
        return foundPort.get();
    }

    public static PhoneAdbStatus buildPhoneAdbStatus(
            Context context,
            boolean success,
            String errorMessage,
            long mdnsProbeMs) {
        boolean hasSecure = hasWriteSecureSettings(context);
        String wifiIp = resolveActiveWifiIpv4(context);
        boolean wifiConnected = !wifiIp.isEmpty();
        boolean adbEnabled = isAdbEnabled(context);
        boolean adbWifiEnabled = isAdbWifiEnabled(context);
        int adbPort = -1;
        if (adbWifiEnabled && wifiConnected && mdnsProbeMs > 0L) {
            adbPort = discoverAdbWifiPort(context, wifiIp, mdnsProbeMs);
        }
        return new PhoneAdbStatus(
                success,
                errorMessage,
                Build.MODEL,
                hasSecure,
                wifiConnected,
                wifiIp,
                adbEnabled,
                adbWifiEnabled,
                adbPort
        );
    }

    public static PhoneAdbStatus handleRemoteAdbCommand(Context context, String command) {
        if (WatchProtocol.CMD_ENABLE_ADB_WIFI.equals(command)) {
            String err = setAdbWifiEnabled(context, true);
            WatchAgentBus.getInstance().notifyChanged();
            if (!err.isEmpty()) {
                return buildPhoneAdbStatus(context, false, err, 0L);
            }
            return buildPhoneAdbStatus(context, true, "", 2200L);
        }
        if (WatchProtocol.CMD_DISABLE_ADB_WIFI.equals(command)) {
            String err = setAdbWifiEnabled(context, false);
            WatchAgentBus.getInstance().notifyChanged();
            if (!err.isEmpty()) {
                return buildPhoneAdbStatus(context, false, err, 0L);
            }
            return buildPhoneAdbStatus(context, true, "", 0L);
        }
        return buildPhoneAdbStatus(context, false, "Unsupported command: " + command, 0L);
    }
}
