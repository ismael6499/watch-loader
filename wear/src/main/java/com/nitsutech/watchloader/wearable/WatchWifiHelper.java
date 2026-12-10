package com.nitsutech.watchloader.wearable;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.nitsutech.watchloader.common.WatchProtocol;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages Wear OS Wi-Fi radio activation (via ConnectivityManager NetworkRequest),
 * active IPv4 resolution, and host-filtered mDNS discovery for ADB Wi-Fi ports.
 */
public final class WatchWifiHelper {

    private static final AtomicInteger CACHED_ADB_PORT = new AtomicInteger(-1);
    private static final Object PERSISTENT_LEASE_LOCK = new Object();
    private static WifiLease activePersistentLease;

    private WatchWifiHelper() {
    }

    public static final class WifiLease {
        private final ConnectivityManager cm;
        private final ConnectivityManager.NetworkCallback callback;
        private final WifiManager.WifiLock wifiLock;
        private final AtomicReference<String> liveIp;
        private final CountDownLatch ipLatch;
        public final String ipAddress;

        WifiLease(
                ConnectivityManager cm,
                ConnectivityManager.NetworkCallback callback,
                WifiManager.WifiLock wifiLock,
                String ipAddress) {
            this(cm, callback, wifiLock, ipAddress, new AtomicReference<>(ipAddress), new CountDownLatch(1));
        }

        WifiLease(
                ConnectivityManager cm,
                ConnectivityManager.NetworkCallback callback,
                WifiManager.WifiLock wifiLock,
                String ipAddress,
                AtomicReference<String> liveIp,
                CountDownLatch ipLatch) {
            this.cm = cm;
            this.callback = callback;
            this.wifiLock = wifiLock;
            this.ipAddress = ipAddress;
            this.liveIp = liveIp;
            this.ipLatch = ipLatch;
        }

        String getLiveIp() {
            String ip = liveIp != null ? liveIp.get() : "";
            return ip != null ? ip : "";
        }

        void awaitIp(long sliceMs) throws InterruptedException {
            if (ipLatch != null) {
                ipLatch.await(sliceMs, TimeUnit.MILLISECONDS);
            }
        }

        public void release() {
            if (cm != null && callback != null) {
                try {
                    cm.unregisterNetworkCallback(callback);
                } catch (Exception ignored) {
                }
            }
            if (wifiLock != null && wifiLock.isHeld()) {
                try {
                    wifiLock.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static boolean hasWriteSecureSettings(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isWifiEnabled(Context context) {
        WifiManager wm = context.getApplicationContext().getSystemService(WifiManager.class);
        return wm != null && wm.isWifiEnabled();
    }

    public static String resolveActiveWifiIpv4(Context context) {
        if (!isWifiEnabled(context)) {
            return "";
        }
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm != null) {
            Network[] networks = cm.getAllNetworks();
            for (Network network : networks) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    LinkProperties lp = cm.getLinkProperties(network);
                    String ip = extractIpv4(lp);
                    if (!ip.isEmpty()) {
                        return ip;
                    }
                }
            }
        }
        return findWlanInterfaceIp();
    }

    private static String extractIpv4(LinkProperties lp) {
        if (lp == null) {
            return "";
        }
        for (LinkAddress la : lp.getLinkAddresses()) {
            InetAddress addr = la.getAddress();
            if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                return addr.getHostAddress();
            }
        }
        return "";
    }

    private static String findWlanInterfaceIp() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return "";
            }
            for (NetworkInterface nif : Collections.list(interfaces)) {
                String name = nif.getName();
                if (name == null || !name.startsWith("wlan") || !nif.isUp()) {
                    continue;
                }
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /**
     * Wakes Wear OS Wi-Fi radio on demand and waits up to {@code timeoutMs} for a valid IPv4 address.
     */
    public static WifiLease acquireWifiLease(Context context, long timeoutMs) {
        Context appCtx = context.getApplicationContext();
        if (hasWriteSecureSettings(appCtx) && !isWifiEnabled(appCtx)) {
            try {
                Settings.Global.putInt(appCtx.getContentResolver(), "wifi_on", 1);
            } catch (Exception ignored) {
            }
        }

        ConnectivityManager cm = appCtx.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            return null;
        }

        WifiManager wm = appCtx.getSystemService(WifiManager.class);
        WifiManager.WifiLock wifiLock = null;
        if (wm != null) {
            int lockMode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(lockMode, "WatchLoader:WifiTransfer");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }

        AtomicReference<String> resolvedIp = new AtomicReference<>(resolveActiveWifiIpv4(appCtx));
        CountDownLatch latch = new CountDownLatch(1);

        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();

        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                String ip = extractIpv4(cm.getLinkProperties(network));
                if (!ip.isEmpty()) {
                    resolvedIp.set(ip);
                    latch.countDown();
                }
            }

            @Override
            public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties lp) {
                String ip = extractIpv4(lp);
                if (!ip.isEmpty()) {
                    resolvedIp.set(ip);
                    latch.countDown();
                }
            }
        };

        try {
            cm.requestNetwork(request, callback);
        } catch (Exception e) {
            Log.e("WatchWifiHelper", "requestNetwork failed in acquireWifiLease", e);
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
            return null;
        }

        if (resolvedIp.get().isEmpty()) {
            long deadlineMs = SystemClock.elapsedRealtime() + Math.max(0L, timeoutMs);
            while (resolvedIp.get().isEmpty()) {
                long remainingMs = deadlineMs - SystemClock.elapsedRealtime();
                if (remainingMs <= 0L) {
                    break;
                }
                try {
                    latch.await(Math.min(400L, remainingMs), TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (resolvedIp.get().isEmpty()) {
                    String polled = resolveActiveWifiIpv4(appCtx);
                    if (!polled.isEmpty()) {
                        resolvedIp.set(polled);
                        break;
                    }
                }
            }
        }
        if (resolvedIp.get().isEmpty()) {
            resolvedIp.set(resolveActiveWifiIpv4(appCtx));
        }
        if (resolvedIp.get().isEmpty()) {
            WifiLease failed = new WifiLease(cm, callback, wifiLock, "");
            failed.release();
            return null;
        }
        return new WifiLease(cm, callback, wifiLock, resolvedIp.get());
    }

    /**
     * Registers a non-blocking persistent Wi-Fi request that stays active until released.
     */
    public static WifiLease holdWifiNetworkAsync(Context context) {
        Context appCtx = context.getApplicationContext();
        if (hasWriteSecureSettings(appCtx) && !isWifiEnabled(appCtx)) {
            try {
                Settings.Global.putInt(appCtx.getContentResolver(), "wifi_on", 1);
            } catch (Exception ignored) {
            }
        }
        ConnectivityManager cm = appCtx.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            return null;
        }
        WifiManager wm = appCtx.getSystemService(WifiManager.class);
        WifiManager.WifiLock wifiLock = null;
        if (wm != null) {
            int lockMode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(lockMode, "WatchLoader:WifiKeepAlive");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
        AtomicReference<String> liveIp = new AtomicReference<>(resolveActiveWifiIpv4(appCtx));
        CountDownLatch ipLatch = new CountDownLatch(liveIp.get().isEmpty() ? 1 : 0);
        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                String ip = extractIpv4(cm.getLinkProperties(network));
                if (!ip.isEmpty()) {
                    liveIp.set(ip);
                    ipLatch.countDown();
                }
            }

            @Override
            public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties lp) {
                String ip = extractIpv4(lp);
                if (!ip.isEmpty()) {
                    liveIp.set(ip);
                    ipLatch.countDown();
                }
            }
        };
        try {
            cm.requestNetwork(request, callback);
            return new WifiLease(cm, callback, wifiLock, liveIp.get(), liveIp, ipLatch);
        } catch (Exception e) {
            Log.e("WatchWifiHelper", "requestNetwork failed in holdWifiNetworkAsync", e);
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
            return null;
        }
    }

    public static String setPersistentWifiActive(Context context, boolean enable) {
        return setPersistentWifiActive(context, enable, 5_000L);
    }

    public static String setPersistentWifiActive(Context context, boolean enable, long waitTimeoutMs) {
        Context appCtx = context.getApplicationContext();
        if (!enable) {
            WifiLease toRelease;
            synchronized (PERSISTENT_LEASE_LOCK) {
                toRelease = activePersistentLease;
                activePersistentLease = null;
            }
            if (toRelease != null) {
                toRelease.release();
            }
            return "";
        }

        WifiLease lease;
        synchronized (PERSISTENT_LEASE_LOCK) {
            if (activePersistentLease == null) {
                activePersistentLease = holdWifiNetworkAsync(appCtx);
            }
            lease = activePersistentLease;
        }

        String currentIp = resolveActiveWifiIpv4(appCtx);
        if (!currentIp.isEmpty()) {
            return currentIp;
        }
        if (lease == null) {
            return "";
        }

        long deadlineMs = SystemClock.elapsedRealtime() + Math.max(0L, waitTimeoutMs);
        while (true) {
            synchronized (PERSISTENT_LEASE_LOCK) {
                if (activePersistentLease != lease) {
                    return "";
                }
            }
            String live = lease.getLiveIp();
            if (!live.isEmpty()) {
                return live;
            }
            String polled = resolveActiveWifiIpv4(appCtx);
            if (!polled.isEmpty()) {
                return polled;
            }
            long remainingMs = deadlineMs - SystemClock.elapsedRealtime();
            if (remainingMs <= 0L) {
                break;
            }
            try {
                lease.awaitIp(Math.min(350L, remainingMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return resolveActiveWifiIpv4(appCtx);
    }

    public static int getCachedAdbPort() {
        return CACHED_ADB_PORT.get();
    }

    public static void clearCachedAdbPort() {
        CACHED_ADB_PORT.set(-1);
    }

    /**
     * Discovers the dynamic ADB-over-Wi-Fi port via mDNS (_adb-tls-connect._tcp.),
     * strictly matching {@code expectedHostIp} so other devices on the LAN (like the phone)
     * are never mistaken for the watch.
     */
    @SuppressWarnings("deprecation")
    public static int discoverAdbWifiPort(Context context, String expectedHostIp, long timeoutMs) {
        if (expectedHostIp == null || expectedHostIp.isEmpty()) {
            return -1;
        }
        NsdManager nsdManager = context.getApplicationContext().getSystemService(NsdManager.class);
        if (nsdManager == null) {
            return CACHED_ADB_PORT.get();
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
                                CACHED_ADB_PORT.set(port);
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
        return foundPort.get() > 0 ? foundPort.get() : CACHED_ADB_PORT.get();
    }
}
