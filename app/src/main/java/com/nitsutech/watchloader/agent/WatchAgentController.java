package com.nitsutech.watchloader.agent;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;
import com.nitsutech.watchloader.wearable.PhoneControlHelper;
import com.nitsutech.watchloader.wearable.PhoneNsdDiscovery;
import com.nitsutech.watchloader.wearable.PhoneWearBridge;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Coordinates synchronous Watch ADB Wi-Fi readiness, agent lease tracking,
 * and automatic 5-minute safety shutdown when activated by an agent.
 */
public final class WatchAgentController {

    public static final long DEFAULT_ENABLE_TIMEOUT_MS = 30_000L;
    private static final long MIN_ENABLE_TIMEOUT_MS = 5_000L;
    private static final long MAX_ENABLE_TIMEOUT_MS = 60_000L;
    private static final int TIMEOUT_ALARM_REQUEST_CODE = 5109;

    private static final Object OPERATION_LOCK = new Object();
    private static final ScheduledExecutorService TIMEOUT_SCHEDULER =
            Executors.newSingleThreadScheduledExecutor();
    private static final AtomicReference<ScheduledFuture<?>> IN_PROCESS_TIMEOUT =
            new AtomicReference<>();

    private WatchAgentController() {
    }

    public static final class AgentResponse {
        public final boolean ok;
        public final String errorCode;
        public final String errorMessage;
        public final boolean phoneAdbWifiEnabled;
        public final boolean agentControlEnabled;
        public final String watchModel;
        public final String nodeId;
        public final boolean wifiEnabled;
        public final boolean wifiConnected;
        public final String wifiIp;
        public final boolean adbWifiEnabled;
        public final int adbWifiPort;
        public final String mdnsServiceName;
        public final boolean wasAlreadyEnabled;
        public final boolean activatedByAgent;
        public final boolean leaseActive;
        public final long leaseRemainingSec;
        public final boolean disabled;
        public final String reason;

        private AgentResponse(Builder b) {
            this.ok = b.ok;
            this.errorCode = b.errorCode;
            this.errorMessage = b.errorMessage;
            this.phoneAdbWifiEnabled = b.phoneAdbWifiEnabled;
            this.agentControlEnabled = b.agentControlEnabled;
            this.watchModel = b.watchModel;
            this.nodeId = b.nodeId;
            this.wifiEnabled = b.wifiEnabled;
            this.wifiConnected = b.wifiConnected;
            this.wifiIp = b.wifiIp;
            this.adbWifiEnabled = b.adbWifiEnabled;
            this.adbWifiPort = b.adbWifiPort;
            this.mdnsServiceName = b.mdnsServiceName;
            this.wasAlreadyEnabled = b.wasAlreadyEnabled;
            this.activatedByAgent = b.activatedByAgent;
            this.leaseActive = b.leaseActive;
            this.leaseRemainingSec = b.leaseRemainingSec;
            this.disabled = b.disabled;
            this.reason = b.reason;
        }

        public String getEndpoint() {
            if (!wifiIp.isEmpty() && adbWifiPort > 0) {
                return wifiIp + ":" + adbWifiPort;
            }
            return "";
        }

        public String getAdbConnectCmd() {
            String endpoint = getEndpoint();
            return endpoint.isEmpty() ? "" : "adb connect " + endpoint;
        }

        public String getMdnsConnectCmd() {
            return mdnsServiceName.isEmpty() ? "" : "adb connect " + mdnsServiceName;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("ok", ok);
                obj.put("errorCode", errorCode);
                obj.put("errorMessage", errorMessage);
                obj.put("phoneAdbWifiEnabled", phoneAdbWifiEnabled);
                obj.put("agentControlEnabled", agentControlEnabled);
                obj.put("watchModel", watchModel);
                obj.put("nodeId", nodeId);
                obj.put("wifiEnabled", wifiEnabled);
                obj.put("wifiConnected", wifiConnected);
                obj.put("wifiIp", wifiIp);
                obj.put("adbWifiEnabled", adbWifiEnabled);
                obj.put("adbWifiPort", adbWifiPort);
                obj.put("endpoint", getEndpoint());
                obj.put("adbConnectCmd", getAdbConnectCmd());
                obj.put("mdnsServiceName", mdnsServiceName);
                obj.put("mdnsConnectCmd", getMdnsConnectCmd());
                obj.put("wasAlreadyEnabled", wasAlreadyEnabled);
                obj.put("activatedByAgent", activatedByAgent);
                obj.put("leaseActive", leaseActive);
                obj.put("leaseRemainingSec", leaseRemainingSec);
                obj.put("disabled", disabled);
                obj.put("reason", reason);
            } catch (JSONException ignored) {
            }
            return obj;
        }

        public Bundle toBundle() {
            Bundle bundle = new Bundle();
            bundle.putBoolean("ok", ok);
            bundle.putString("errorCode", errorCode);
            bundle.putString("errorMessage", errorMessage);
            bundle.putBoolean("phoneAdbWifiEnabled", phoneAdbWifiEnabled);
            bundle.putBoolean("agentControlEnabled", agentControlEnabled);
            bundle.putString("watchModel", watchModel);
            bundle.putString("nodeId", nodeId);
            bundle.putBoolean("wifiEnabled", wifiEnabled);
            bundle.putBoolean("wifiConnected", wifiConnected);
            bundle.putString("wifiIp", wifiIp);
            bundle.putBoolean("adbWifiEnabled", adbWifiEnabled);
            bundle.putInt("adbWifiPort", adbWifiPort);
            bundle.putString("endpoint", getEndpoint());
            bundle.putString("adbConnectCmd", getAdbConnectCmd());
            bundle.putString("mdnsServiceName", mdnsServiceName);
            bundle.putString("mdnsConnectCmd", getMdnsConnectCmd());
            bundle.putBoolean("wasAlreadyEnabled", wasAlreadyEnabled);
            bundle.putBoolean("activatedByAgent", activatedByAgent);
            bundle.putBoolean("leaseActive", leaseActive);
            bundle.putLong("leaseRemainingSec", leaseRemainingSec);
            bundle.putBoolean("disabled", disabled);
            bundle.putString("reason", reason);
            bundle.putString("json", toJson().toString());
            return bundle;
        }

        static final class Builder {
            boolean ok;
            String errorCode = "";
            String errorMessage = "";
            boolean phoneAdbWifiEnabled;
            boolean agentControlEnabled;
            String watchModel = "";
            String nodeId = "";
            boolean wifiEnabled;
            boolean wifiConnected;
            String wifiIp = "";
            boolean adbWifiEnabled;
            int adbWifiPort = -1;
            String mdnsServiceName = "";
            boolean wasAlreadyEnabled;
            boolean activatedByAgent;
            boolean leaseActive;
            long leaseRemainingSec;
            boolean disabled;
            String reason = "";

            Builder withGates(boolean phoneAdb, boolean agentEnabled) {
                this.phoneAdbWifiEnabled = phoneAdb;
                this.agentControlEnabled = agentEnabled;
                return this;
            }

            Builder withLease(WatchAgentLeaseStore.LeaseSnapshot lease) {
                if (lease != null) {
                    this.leaseActive = lease.leaseActive;
                    this.activatedByAgent = lease.leaseActive && lease.activatedByAgent;
                    this.leaseRemainingSec = lease.getRemainingSeconds();
                }
                return this;
            }

            Builder withWatchStatus(String nodeId, @Nullable WatchStatus status, int resolvedPort) {
                this.nodeId = nodeId == null ? "" : nodeId;
                if (status != null) {
                    this.watchModel = status.watchModel;
                    this.wifiEnabled = status.wifiEnabled;
                    this.wifiConnected = status.wifiConnected;
                    this.wifiIp = status.wifiIp;
                    this.adbWifiEnabled = status.adbWifiEnabled;
                    this.adbWifiPort = resolvedPort > 0 ? resolvedPort : status.adbWifiPort;
                }
                return this;
            }

            Builder apply(Consumer<Builder> mutator) {
                if (mutator != null) {
                    mutator.accept(this);
                }
                return this;
            }

            AgentResponse build() {
                return new AgentResponse(this);
            }
        }
    }

    public static AgentResponse status(Context context, String preferredNodeId) {
        Context appCtx = context.getApplicationContext();
        AgentResponse gateError = checkGates(appCtx);
        if (gateError != null) {
            return gateError;
        }

        PhoneWearBridge.WatchSnapshot snapshot =
                PhoneWearBridge.fetchWatchSnapshot(appCtx, preferredNodeId, "");
        AgentResponse watchError = validateWatchSnapshot(appCtx, snapshot);
        if (watchError != null) {
            return watchError;
        }

        String nodeId = snapshot.selectedNode.getId();
        WatchStatus status = snapshot.watchStatus;
        WatchAgentLeaseStore.LeaseSnapshot lease = WatchAgentLeaseStore.getSnapshot(appCtx);

        if (!status.adbWifiEnabled && lease.leaseActive) {
            WatchAgentLeaseStore.clearLease(appCtx);
            cancelSafetyTimeout(appCtx);
            WatchAgentBus.getInstance().notifyChanged();
            lease = WatchAgentLeaseStore.getSnapshot(appCtx);
        }

        int port = status.adbWifiPort;
        String serviceName = "";
        if (status.adbWifiEnabled && status.wifiConnected && !status.wifiIp.isEmpty()) {
            NsdLookup nsdLookup = resolveViaPhoneNsd(appCtx, status.wifiIp, port > 0 ? 700L : 1_500L);
            if (nsdLookup.port > 0) {
                port = nsdLookup.port;
            }
            serviceName = nsdLookup.serviceName;
        }

        final String finalServiceName = serviceName;
        return new AgentResponse.Builder()
                .withGates(true, true)
                .withLease(lease)
                .withWatchStatus(nodeId, status, port)
                .apply(b -> {
                    b.ok = true;
                    b.mdnsServiceName = finalServiceName;
                    b.wasAlreadyEnabled = status.adbWifiEnabled;
                    b.reason = status.adbWifiEnabled ? "watch_adb_on" : "watch_adb_off";
                })
                .build();
    }

    public static AgentResponse enable(Context context, String preferredNodeId, long requestedTimeoutMs) {
        Context appCtx = context.getApplicationContext();
        long timeoutMs = clampTimeout(requestedTimeoutMs);

        synchronized (OPERATION_LOCK) {
            AgentResponse gateError = checkGates(appCtx);
            if (gateError != null) {
                return gateError;
            }

            PhoneWearBridge.WatchSnapshot snapshot =
                    PhoneWearBridge.fetchWatchSnapshot(appCtx, preferredNodeId, "");
            AgentResponse watchError = validateWatchSnapshot(appCtx, snapshot);
            if (watchError != null) {
                return watchError;
            }

            String nodeId = snapshot.selectedNode.getId();
            WatchStatus current = snapshot.watchStatus;
            WatchAgentLeaseStore.LeaseSnapshot existingLease = WatchAgentLeaseStore.getSnapshot(appCtx);
            long deadlineMs = SystemClock.elapsedRealtime() + timeoutMs;

            boolean wasAlreadyEnabled = current.adbWifiEnabled;
            boolean ownActivatedThisCall = false;

            if (wasAlreadyEnabled) {
                if (!current.wifiConnected || current.wifiIp.isEmpty()) {
                    current = ensureWatchWifiConnected(appCtx, nodeId, current, deadlineMs);
                    if (current == null || !current.wifiConnected || current.wifiIp.isEmpty()) {
                        return buildErrorResponse(
                                appCtx,
                                "WATCH_WIFI_TIMEOUT",
                                "Watch ADB Wi-Fi is enabled but watch Wi-Fi did not connect in time.",
                                nodeId,
                                current);
                    }
                }

                NsdLookup portLookup = waitForAdbPort(appCtx, nodeId, current.wifiIp, current.adbWifiPort, deadlineMs);
                int port = portLookup.port > 0 ? portLookup.port : current.adbWifiPort;
                if (port <= 0) {
                    return buildErrorResponse(
                            appCtx,
                            "WATCH_ADB_PORT_TIMEOUT",
                            "Watch ADB Wi-Fi is enabled but mDNS port was not discovered in time.",
                            nodeId,
                            current);
                }

                WatchAgentLeaseStore.LeaseSnapshot finalLease = existingLease;
                if (existingLease.leaseActive && existingLease.activatedByAgent) {
                    finalLease = WatchAgentLeaseStore.renewLease(
                            appCtx, WatchAgentLeaseStore.DEFAULT_LEASE_TTL_MS);
                    scheduleSafetyTimeout(appCtx, WatchAgentLeaseStore.DEFAULT_LEASE_TTL_MS);
                    WatchAgentBus.getInstance().notifyChanged();
                }

                final WatchAgentLeaseStore.LeaseSnapshot responseLease = finalLease;
                final int finalPort = port;
                final String finalServiceName = portLookup.serviceName;
                final WatchStatus finalStatus = current;
                return new AgentResponse.Builder()
                        .withGates(true, true)
                        .withLease(responseLease)
                        .withWatchStatus(nodeId, finalStatus, finalPort)
                        .apply(b -> {
                            b.ok = true;
                            b.mdnsServiceName = finalServiceName;
                            b.wasAlreadyEnabled = true;
                            b.reason = "already_enabled";
                        })
                        .build();
            }

            // Watch ADB Wi-Fi was OFF: ensure watch Wi-Fi is connected first.
            if (!current.wifiConnected || current.wifiIp.isEmpty()) {
                current = ensureWatchWifiConnected(appCtx, nodeId, current, deadlineMs);
                if (current == null || !current.wifiConnected || current.wifiIp.isEmpty()) {
                    return buildErrorResponse(
                            appCtx,
                            "WATCH_WIFI_TIMEOUT",
                            "Watch Wi-Fi did not connect in time.",
                            nodeId,
                            current);
                }
            }

            PhoneNsdDiscovery nsd = new PhoneNsdDiscovery(appCtx);
            final CountDownLatch portLatch = new CountDownLatch(1);
            final String watchIp = current.wifiIp;
            nsd.setListener((hostIp, port) -> {
                if (port > 0 && watchIp.equals(hostIp)) {
                    portLatch.countDown();
                }
            });
            nsd.clearHost(watchIp);
            nsd.start();

            try {
                WatchControlResult enableRes = PhoneWearBridge.sendControlCommand(
                        appCtx, nodeId, WatchProtocol.CMD_ENABLE_ADB_WIFI, "");
                if (enableRes.status != null) {
                    current = enableRes.status;
                    ownActivatedThisCall = current.adbWifiEnabled;
                }
                if (!enableRes.success) {
                    if (ownActivatedThisCall) {
                        rollbackWatchAdb(appCtx, nodeId);
                    }
                    String msg = enableRes.errorMessage.isEmpty()
                            ? "Failed to enable Watch ADB Wi-Fi."
                            : enableRes.errorMessage;
                    return buildErrorResponse(appCtx, "WATCH_ADB_ENABLE_FAILED", msg, nodeId, current);
                }
                ownActivatedThisCall = true;

                int resolvedPort = resolveBestPort(nsd, current);
                while (resolvedPort <= 0) {
                    long remainingMs = deadlineMs - SystemClock.elapsedRealtime();
                    if (remainingMs <= 0L) {
                        break;
                    }
                    try {
                        portLatch.await(Math.min(1_200L, remainingMs), TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    resolvedPort = resolveBestPort(nsd, current);
                    if (resolvedPort > 0) {
                        break;
                    }
                    PhoneWearBridge.WatchSnapshot poll =
                            PhoneWearBridge.fetchWatchSnapshot(appCtx, nodeId, "");
                    if (poll.watchStatus != null) {
                        current = poll.watchStatus;
                        resolvedPort = resolveBestPort(nsd, current);
                    }
                }

                if (current == null || !current.adbWifiEnabled || !current.wifiConnected
                        || current.wifiIp.isEmpty() || resolvedPort <= 0) {
                    if (ownActivatedThisCall) {
                        rollbackWatchAdb(appCtx, nodeId);
                    }
                    return buildErrorResponse(
                            appCtx,
                            "WATCH_ADB_PORT_TIMEOUT",
                            "Watch ADB Wi-Fi enabled but endpoint did not become ready in time.",
                            nodeId,
                            current);
                }

                WatchAgentLeaseStore.LeaseSnapshot newLease = WatchAgentLeaseStore.markActivatedLease(
                        appCtx, nodeId, WatchAgentLeaseStore.DEFAULT_LEASE_TTL_MS);
                scheduleSafetyTimeout(appCtx, WatchAgentLeaseStore.DEFAULT_LEASE_TTL_MS);
                WatchAgentBus.getInstance().notifyChanged();

                final int finalPort = resolvedPort;
                final String finalServiceName = formatMdnsServiceName(nsd.getDiscoveredServiceName(watchIp));
                final WatchStatus finalStatus = current;
                return new AgentResponse.Builder()
                        .withGates(true, true)
                        .withLease(newLease)
                        .withWatchStatus(nodeId, finalStatus, finalPort)
                        .apply(b -> {
                            b.ok = true;
                            b.mdnsServiceName = finalServiceName;
                            b.wasAlreadyEnabled = false;
                            b.reason = "activated";
                        })
                        .build();
            } finally {
                nsd.stop();
            }
        }
    }

    public static AgentResponse renew(Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (OPERATION_LOCK) {
            AgentResponse gateError = checkGates(appCtx);
            if (gateError != null) {
                return gateError;
            }

            WatchAgentLeaseStore.LeaseSnapshot lease = WatchAgentLeaseStore.getSnapshot(appCtx);
            if (lease.leaseActive && lease.activatedByAgent) {
                lease = WatchAgentLeaseStore.renewLease(
                        appCtx, WatchAgentLeaseStore.DEFAULT_LEASE_TTL_MS);
                scheduleSafetyTimeout(appCtx, WatchAgentLeaseStore.DEFAULT_LEASE_TTL_MS);
                WatchAgentBus.getInstance().notifyChanged();
                final WatchAgentLeaseStore.LeaseSnapshot updated = lease;
                return new AgentResponse.Builder()
                        .withGates(true, true)
                        .withLease(updated)
                        .apply(b -> {
                            b.ok = true;
                            b.nodeId = updated.nodeId;
                            b.reason = "renewed";
                        })
                        .build();
            }

            return new AgentResponse.Builder()
                    .withGates(true, true)
                    .withLease(lease)
                    .apply(b -> {
                        b.ok = true;
                        b.reason = "no_active_agent_lease";
                    })
                    .build();
        }
    }

    public static AgentResponse release(Context context, String preferredNodeId, boolean force) {
        Context appCtx = context.getApplicationContext();
        synchronized (OPERATION_LOCK) {
            AgentResponse gateError = checkGates(appCtx);
            if (gateError != null) {
                return gateError;
            }

            WatchAgentLeaseStore.LeaseSnapshot lease = WatchAgentLeaseStore.getSnapshot(appCtx);
            boolean hasOwnedLease = lease.leaseActive && lease.activatedByAgent;
            if (!force && !hasOwnedLease) {
                PhoneWearBridge.WatchSnapshot snap =
                        PhoneWearBridge.fetchWatchSnapshot(appCtx, preferredNodeId, "");
                String nodeId = snap.selectedNode != null ? snap.selectedNode.getId() : "";
                return new AgentResponse.Builder()
                        .withGates(true, true)
                        .withLease(lease)
                        .withWatchStatus(nodeId, snap.watchStatus, -1)
                        .apply(b -> {
                            b.ok = true;
                            b.disabled = false;
                            b.wasAlreadyEnabled = snap.watchStatus != null && snap.watchStatus.adbWifiEnabled;
                            b.reason = "not_activated_by_agent";
                        })
                        .build();
            }

            String targetNodeId = preferredNodeId != null && !preferredNodeId.isEmpty()
                    ? preferredNodeId
                    : lease.nodeId;
            if (targetNodeId.isEmpty()) {
                PhoneWearBridge.WatchSnapshot snap = PhoneWearBridge.fetchWatchSnapshot(appCtx, "", "");
                if (snap.selectedNode != null) {
                    targetNodeId = snap.selectedNode.getId();
                }
            }
            if (targetNodeId.isEmpty()) {
                return buildErrorResponse(
                        appCtx,
                        "WATCH_NOT_CONNECTED",
                        "No connected watch found to disable ADB Wi-Fi.",
                        "",
                        null);
            }

            WatchControlResult disableRes = PhoneWearBridge.sendControlCommand(
                    appCtx, targetNodeId, WatchProtocol.CMD_DISABLE_ADB_WIFI, "");
            if (disableRes.success) {
                WatchAgentLeaseStore.clearLease(appCtx);
                cancelSafetyTimeout(appCtx);
                WatchAgentBus.getInstance().notifyChanged();
            }

            WatchAgentLeaseStore.LeaseSnapshot updatedLease = WatchAgentLeaseStore.getSnapshot(appCtx);
            final String finalNodeId = targetNodeId;
            return new AgentResponse.Builder()
                    .withGates(true, true)
                    .withLease(updatedLease)
                    .withWatchStatus(finalNodeId, disableRes.status, -1)
                    .apply(b -> {
                        b.ok = disableRes.success;
                        b.disabled = disableRes.success;
                        if (!disableRes.success) {
                            b.errorCode = "DISABLE_FAILED";
                            b.errorMessage = disableRes.errorMessage.isEmpty()
                                    ? "Failed to disable Watch ADB Wi-Fi."
                                    : disableRes.errorMessage;
                        }
                        b.reason = force ? "forced" : "released";
                    })
                    .build();
        }
    }

    public static void expireLeaseIfDue(Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (OPERATION_LOCK) {
            WatchAgentLeaseStore.LeaseSnapshot lease = WatchAgentLeaseStore.getSnapshot(appCtx);
            if (!lease.isExpired()) {
                return;
            }
            String nodeId = lease.nodeId;
            if (nodeId.isEmpty()) {
                PhoneWearBridge.WatchSnapshot snap = PhoneWearBridge.fetchWatchSnapshot(appCtx, "", "");
                if (snap.selectedNode != null) {
                    nodeId = snap.selectedNode.getId();
                }
            }
            if (!nodeId.isEmpty()) {
                PhoneWearBridge.sendControlCommand(
                        appCtx, nodeId, WatchProtocol.CMD_DISABLE_ADB_WIFI, "");
            }
            WatchAgentLeaseStore.clearLease(appCtx);
            cancelSafetyTimeout(appCtx);
            WatchAgentBus.getInstance().notifyChanged();
        }
    }

    public static void onManualWatchAdbDisabled(Context context) {
        Context appCtx = context.getApplicationContext();
        WatchAgentLeaseStore.LeaseSnapshot lease = WatchAgentLeaseStore.getSnapshot(appCtx);
        if (lease.leaseActive) {
            WatchAgentLeaseStore.clearLease(appCtx);
            cancelSafetyTimeout(appCtx);
            WatchAgentBus.getInstance().notifyChanged();
        }
    }

    public static void setAgentControlEnabled(Context context, boolean enabled) {
        Context appCtx = context.getApplicationContext();
        WatchAgentLeaseStore.setAgentControlEnabled(appCtx, enabled);
        if (!enabled) {
            WatchAgentLeaseStore.clearLease(appCtx);
            cancelSafetyTimeout(appCtx);
        }
        WatchAgentBus.getInstance().notifyChanged();
    }

    private static AgentResponse checkGates(Context appCtx) {
        boolean phoneAdb = PhoneControlHelper.isAdbWifiEnabled(appCtx);
        boolean agentEnabled = WatchAgentLeaseStore.isAgentControlEnabled(appCtx);
        if (!phoneAdb) {
            return new AgentResponse.Builder()
                    .withGates(false, agentEnabled)
                    .withLease(WatchAgentLeaseStore.getSnapshot(appCtx))
                    .apply(b -> {
                        b.ok = false;
                        b.errorCode = "PHONE_ADB_WIFI_DISABLED";
                        b.errorMessage = "Phone ADB Wi-Fi must be enabled to use WatchLoader agent control.";
                    })
                    .build();
        }
        if (!agentEnabled) {
            return new AgentResponse.Builder()
                    .withGates(true, false)
                    .withLease(WatchAgentLeaseStore.getSnapshot(appCtx))
                    .apply(b -> {
                        b.ok = false;
                        b.errorCode = "AGENT_CONTROL_DISABLED";
                        b.errorMessage = "Agent remote control is disabled in WatchLoader.";
                    })
                    .build();
        }
        return null;
    }

    private static AgentResponse validateWatchSnapshot(
            Context appCtx,
            PhoneWearBridge.WatchSnapshot snapshot) {
        if (snapshot == null || snapshot.selectedNode == null) {
            return buildErrorResponse(
                    appCtx,
                    "WATCH_NOT_CONNECTED",
                    "No Wear OS watch is connected via Bluetooth.",
                    "",
                    null);
        }
        String nodeId = snapshot.selectedNode.getId();
        if (!snapshot.watchAppInstalled) {
            return buildErrorResponse(
                    appCtx,
                    "WATCH_APP_MISSING",
                    "WatchLoader is not installed on the connected watch.",
                    nodeId,
                    null);
        }
        if (snapshot.watchStatus == null) {
            return buildErrorResponse(
                    appCtx,
                    "WATCH_STATUS_UNAVAILABLE",
                    "Watch did not respond to status request.",
                    nodeId,
                    null);
        }
        if (!snapshot.watchStatus.hasWriteSecureSettings) {
            return buildErrorResponse(
                    appCtx,
                    "WATCH_MISSING_SECURE_SETTINGS",
                    "WatchLoader on the watch is missing WRITE_SECURE_SETTINGS permission.",
                    nodeId,
                    snapshot.watchStatus);
        }
        return null;
    }

    private static AgentResponse buildErrorResponse(
            Context appCtx,
            String errorCode,
            String errorMessage,
            String nodeId,
            @Nullable WatchStatus status) {
        return new AgentResponse.Builder()
                .withGates(
                        PhoneControlHelper.isAdbWifiEnabled(appCtx),
                        WatchAgentLeaseStore.isAgentControlEnabled(appCtx))
                .withLease(WatchAgentLeaseStore.getSnapshot(appCtx))
                .withWatchStatus(nodeId, status, -1)
                .apply(b -> {
                    b.ok = false;
                    b.errorCode = errorCode;
                    b.errorMessage = errorMessage;
                })
                .build();
    }

    private static WatchStatus ensureWatchWifiConnected(
            Context appCtx,
            String nodeId,
            WatchStatus initial,
            long deadlineMs) {
        WatchStatus current = initial;
        int attempt = 0;
        while (current == null || !current.wifiConnected || current.wifiIp.isEmpty()) {
            long remainingMs = deadlineMs - SystemClock.elapsedRealtime();
            if (remainingMs <= 0L) {
                break;
            }
            attempt++;
            if (attempt == 1 || current == null || !current.wifiEnabled) {
                WatchControlResult res = PhoneWearBridge.sendControlCommand(
                        appCtx, nodeId, WatchProtocol.CMD_ENABLE_WIFI, "");
                if (res.status != null) {
                    current = res.status;
                }
            } else {
                PhoneWearBridge.WatchSnapshot poll =
                        PhoneWearBridge.fetchWatchSnapshot(appCtx, nodeId, "");
                if (poll.watchStatus != null) {
                    current = poll.watchStatus;
                }
            }
            if (current != null && current.wifiConnected && !current.wifiIp.isEmpty()) {
                break;
            }
            long sleepMs = Math.min(1_200L, Math.max(0L, deadlineMs - SystemClock.elapsedRealtime()));
            if (sleepMs <= 0L) {
                break;
            }
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return current;
    }

    private static final class NsdLookup {
        final int port;
        final String serviceName;

        NsdLookup(int port, String serviceName) {
            this.port = port;
            this.serviceName = serviceName == null ? "" : serviceName;
        }
    }

    private static String formatMdnsServiceName(String rawInstanceName) {
        if (rawInstanceName == null || rawInstanceName.isEmpty()) {
            return "";
        }
        if (rawInstanceName.endsWith("._adb-tls-connect._tcp")) {
            return rawInstanceName;
        }
        return rawInstanceName + "._adb-tls-connect._tcp";
    }

    private static NsdLookup waitForAdbPort(
            Context appCtx,
            String nodeId,
            String watchIp,
            int knownPort,
            long deadlineMs) {
        PhoneNsdDiscovery nsd = new PhoneNsdDiscovery(appCtx);
        final CountDownLatch portLatch = new CountDownLatch(1);
        nsd.setListener((hostIp, port) -> {
            if (port > 0 && watchIp.equals(hostIp)) {
                portLatch.countDown();
            }
        });
        nsd.start();
        try {
            int port = nsd.getDiscoveredPort(watchIp);
            String svcName = formatMdnsServiceName(nsd.getDiscoveredServiceName(watchIp));
            if (port > 0 && !svcName.isEmpty()) {
                return new NsdLookup(port, svcName);
            }
            if (knownPort > 0) {
                try {
                    portLatch.await(Math.min(700L, Math.max(0L, deadlineMs - SystemClock.elapsedRealtime())),
                            TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                int nsdPort = nsd.getDiscoveredPort(watchIp);
                String nsdSvc = formatMdnsServiceName(nsd.getDiscoveredServiceName(watchIp));
                return new NsdLookup(nsdPort > 0 ? nsdPort : knownPort, nsdSvc);
            }
            while (port <= 0) {
                long remainingMs = deadlineMs - SystemClock.elapsedRealtime();
                if (remainingMs <= 0L) {
                    break;
                }
                try {
                    portLatch.await(Math.min(1_200L, remainingMs), TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                port = nsd.getDiscoveredPort(watchIp);
                svcName = formatMdnsServiceName(nsd.getDiscoveredServiceName(watchIp));
                if (port > 0) {
                    break;
                }
                PhoneWearBridge.WatchSnapshot poll =
                        PhoneWearBridge.fetchWatchSnapshot(appCtx, nodeId, "");
                if (poll.watchStatus != null && poll.watchStatus.adbWifiPort > 0) {
                    port = poll.watchStatus.adbWifiPort;
                    break;
                }
            }
            return new NsdLookup(port, svcName);
        } finally {
            nsd.stop();
        }
    }

    private static NsdLookup resolveViaPhoneNsd(Context appCtx, String watchIp, long timeoutMs) {
        if (watchIp == null || watchIp.isEmpty()) {
            return new NsdLookup(-1, "");
        }
        PhoneNsdDiscovery nsd = new PhoneNsdDiscovery(appCtx);
        CountDownLatch latch = new CountDownLatch(1);
        nsd.setListener((hostIp, port) -> {
            if (port > 0 && watchIp.equals(hostIp)) {
                latch.countDown();
            }
        });
        nsd.start();
        try {
            int immediate = nsd.getDiscoveredPort(watchIp);
            if (immediate > 0) {
                return new NsdLookup(immediate, formatMdnsServiceName(nsd.getDiscoveredServiceName(watchIp)));
            }
            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new NsdLookup(
                    nsd.getDiscoveredPort(watchIp),
                    formatMdnsServiceName(nsd.getDiscoveredServiceName(watchIp)));
        } finally {
            nsd.stop();
        }
    }

    private static int resolveBestPort(PhoneNsdDiscovery nsd, @Nullable WatchStatus status) {
        if (status != null && !status.wifiIp.isEmpty()) {
            int nsdPort = nsd.getDiscoveredPort(status.wifiIp);
            if (nsdPort > 0) {
                return nsdPort;
            }
        }
        return status != null ? status.adbWifiPort : -1;
    }

    private static void rollbackWatchAdb(Context appCtx, String nodeId) {
        try {
            PhoneWearBridge.sendControlCommand(
                    appCtx, nodeId, WatchProtocol.CMD_DISABLE_ADB_WIFI, "");
        } catch (Exception ignored) {
        }
        WatchAgentLeaseStore.clearLease(appCtx);
        cancelSafetyTimeout(appCtx);
        WatchAgentBus.getInstance().notifyChanged();
    }

    private static void scheduleSafetyTimeout(Context appCtx, long ttlMs) {
        cancelInProcessTimeout();
        ScheduledFuture<?> future = TIMEOUT_SCHEDULER.schedule(
                () -> expireLeaseIfDue(appCtx),
                ttlMs,
                TimeUnit.MILLISECONDS);
        IN_PROCESS_TIMEOUT.set(future);

        AlarmManager am = appCtx.getSystemService(AlarmManager.class);
        if (am != null) {
            PendingIntent pi = buildTimeoutPendingIntent(appCtx);
            long triggerAt = SystemClock.elapsedRealtime() + ttlMs;
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
        }
    }

    private static void cancelSafetyTimeout(Context appCtx) {
        cancelInProcessTimeout();
        AlarmManager am = appCtx.getSystemService(AlarmManager.class);
        if (am != null) {
            am.cancel(buildTimeoutPendingIntent(appCtx));
        }
    }

    private static void cancelInProcessTimeout() {
        ScheduledFuture<?> prev = IN_PROCESS_TIMEOUT.getAndSet(null);
        if (prev != null) {
            prev.cancel(false);
        }
    }

    private static PendingIntent buildTimeoutPendingIntent(Context appCtx) {
        Intent intent = new Intent(appCtx, WatchAgentTimeoutReceiver.class);
        return PendingIntent.getBroadcast(
                appCtx,
                TIMEOUT_ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static long clampTimeout(long requestedTimeoutMs) {
        if (requestedTimeoutMs <= 0L) {
            return DEFAULT_ENABLE_TIMEOUT_MS;
        }
        return Math.max(MIN_ENABLE_TIMEOUT_MS, Math.min(MAX_ENABLE_TIMEOUT_MS, requestedTimeoutMs));
    }
}
