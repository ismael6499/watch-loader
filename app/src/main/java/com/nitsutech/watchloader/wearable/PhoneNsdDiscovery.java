package com.nitsutech.watchloader.wearable;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import com.nitsutech.watchloader.common.WatchProtocol;

import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Discovers _adb-tls-connect._tcp services on the phone's Wi-Fi network,
 * keyed strictly by host IPv4 address.
 */
public final class PhoneNsdDiscovery {

    public interface PortListener {
        void onAdbPortDiscovered(String hostIp, int port);
    }

    private final NsdManager nsdManager;
    private final Map<String, Integer> hostToPort = new ConcurrentHashMap<>();
    private final Map<String, String> hostToServiceName = new ConcurrentHashMap<>();
    private final Map<String, String> serviceNameToIp = new ConcurrentHashMap<>();
    private NsdManager.DiscoveryListener discoveryListener;
    private PortListener portListener;

    public PhoneNsdDiscovery(Context context) {
        this.nsdManager = context.getApplicationContext().getSystemService(NsdManager.class);
    }

    public void setListener(PortListener listener) {
        this.portListener = listener;
    }

    public int getDiscoveredPort(String hostIp) {
        if (hostIp == null || hostIp.isEmpty()) {
            return -1;
        }
        Integer port = hostToPort.get(hostIp);
        return port != null ? port : -1;
    }

    public String getDiscoveredServiceName(String hostIp) {
        if (hostIp == null || hostIp.isEmpty()) {
            return "";
        }
        String name = hostToServiceName.get(hostIp);
        return name != null ? name : "";
    }

    public void clearHost(String hostIp) {
        if (hostIp != null && !hostIp.isEmpty()) {
            hostToPort.remove(hostIp);
            hostToServiceName.remove(hostIp);
        }
    }

    public void refresh() {
        stop();
        start();
    }

    @SuppressWarnings("deprecation")
    public void start() {
        if (nsdManager == null || discoveryListener != null) {
            return;
        }
        discoveryListener = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                discoveryListener = null;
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
                            int port = info.getPort();
                            if (host != null && port > 0) {
                                String ip = host.getHostAddress();
                                if (ip != null) {
                                    hostToPort.put(ip, port);
                                    if (info.getServiceName() != null) {
                                        hostToServiceName.put(ip, info.getServiceName());
                                        serviceNameToIp.put(info.getServiceName(), ip);
                                    }
                                    if (portListener != null) {
                                        portListener.onAdbPortDiscovered(ip, port);
                                    }
                                }
                            }
                        }
                    });
                } catch (Exception ignored) {
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                if (serviceInfo != null && serviceInfo.getServiceName() != null) {
                    String ip = serviceNameToIp.remove(serviceInfo.getServiceName());
                    if (ip != null) {
                        hostToPort.remove(ip);
                        hostToServiceName.remove(ip);
                        if (portListener != null) {
                            portListener.onAdbPortDiscovered(ip, -1);
                        }
                    }
                }
            }
        };

        try {
            nsdManager.discoverServices(
                    WatchProtocol.MDNS_ADB_CONNECT_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    discoveryListener);
        } catch (Exception ignored) {
            discoveryListener = null;
        }
    }

    public void stop() {
        if (nsdManager != null && discoveryListener != null) {
            try {
                nsdManager.stopServiceDiscovery(discoveryListener);
            } catch (Exception ignored) {
            }
            discoveryListener = null;
        }
    }
}
