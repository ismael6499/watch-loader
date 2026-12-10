package com.nitsutech.watchloader.agent;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists agent remote control enablement and tracks whether Watch ADB Wi-Fi
 * was activated by an agent lease (with a 5-minute safety TTL).
 */
public final class WatchAgentLeaseStore {

    public static final long DEFAULT_LEASE_TTL_MS = 5 * 60 * 1000L;

    private static final String PREFS_NAME = "watchloader_agent_control";
    private static final String KEY_AGENT_CONTROL_ENABLED = "agent_control_enabled";
    private static final String KEY_LEASE_ACTIVE = "lease_active";
    private static final String KEY_ACTIVATED_BY_AGENT = "activated_by_agent";
    private static final String KEY_LEASE_NODE_ID = "lease_node_id";
    private static final String KEY_LEASE_EXPIRES_AT_MS = "lease_expires_at_ms";
    private static final String KEY_LEASE_TOKEN = "lease_token";

    private static final Object LOCK = new Object();

    public static final class LeaseSnapshot {
        public final boolean agentControlEnabled;
        public final boolean leaseActive;
        public final boolean activatedByAgent;
        public final String nodeId;
        public final long expiresAtWallMs;
        public final long token;

        public LeaseSnapshot(
                boolean agentControlEnabled,
                boolean leaseActive,
                boolean activatedByAgent,
                String nodeId,
                long expiresAtWallMs,
                long token) {
            this.agentControlEnabled = agentControlEnabled;
            this.leaseActive = leaseActive;
            this.activatedByAgent = activatedByAgent;
            this.nodeId = nodeId == null ? "" : nodeId;
            this.expiresAtWallMs = expiresAtWallMs;
            this.token = token;
        }

        public long getRemainingSeconds() {
            if (!leaseActive || !activatedByAgent || expiresAtWallMs <= 0L) {
                return 0L;
            }
            long remainingMs = expiresAtWallMs - System.currentTimeMillis();
            if (remainingMs <= 0L) {
                return 0L;
            }
            return (remainingMs + 999L) / 1000L;
        }

        public boolean isExpired() {
            return leaseActive
                    && activatedByAgent
                    && expiresAtWallMs > 0L
                    && System.currentTimeMillis() >= expiresAtWallMs;
        }
    }

    private WatchAgentLeaseStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isAgentControlEnabled(Context context) {
        synchronized (LOCK) {
            return prefs(context).getBoolean(KEY_AGENT_CONTROL_ENABLED, true);
        }
    }

    public static void setAgentControlEnabled(Context context, boolean enabled) {
        synchronized (LOCK) {
            prefs(context).edit()
                    .putBoolean(KEY_AGENT_CONTROL_ENABLED, enabled)
                    .commit();
        }
    }

    public static LeaseSnapshot getSnapshot(Context context) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(context);
            return new LeaseSnapshot(
                    p.getBoolean(KEY_AGENT_CONTROL_ENABLED, true),
                    p.getBoolean(KEY_LEASE_ACTIVE, false),
                    p.getBoolean(KEY_ACTIVATED_BY_AGENT, false),
                    p.getString(KEY_LEASE_NODE_ID, ""),
                    p.getLong(KEY_LEASE_EXPIRES_AT_MS, 0L),
                    p.getLong(KEY_LEASE_TOKEN, 0L)
            );
        }
    }

    public static LeaseSnapshot markActivatedLease(Context context, String nodeId, long ttlMs) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(context);
            long nextToken = p.getLong(KEY_LEASE_TOKEN, 0L) + 1L;
            long expiresAt = System.currentTimeMillis() + Math.max(1_000L, ttlMs);
            String safeNodeId = nodeId == null ? "" : nodeId;
            p.edit()
                    .putBoolean(KEY_LEASE_ACTIVE, true)
                    .putBoolean(KEY_ACTIVATED_BY_AGENT, true)
                    .putString(KEY_LEASE_NODE_ID, safeNodeId)
                    .putLong(KEY_LEASE_EXPIRES_AT_MS, expiresAt)
                    .putLong(KEY_LEASE_TOKEN, nextToken)
                    .commit();
            return getSnapshot(context);
        }
    }

    public static LeaseSnapshot renewLease(Context context, long ttlMs) {
        synchronized (LOCK) {
            LeaseSnapshot current = getSnapshot(context);
            if (!current.leaseActive || !current.activatedByAgent) {
                return current;
            }
            long expiresAt = System.currentTimeMillis() + Math.max(1_000L, ttlMs);
            prefs(context).edit()
                    .putLong(KEY_LEASE_EXPIRES_AT_MS, expiresAt)
                    .commit();
            return getSnapshot(context);
        }
    }

    public static void clearLease(Context context) {
        synchronized (LOCK) {
            prefs(context).edit()
                    .putBoolean(KEY_LEASE_ACTIVE, false)
                    .putBoolean(KEY_ACTIVATED_BY_AGENT, false)
                    .putString(KEY_LEASE_NODE_ID, "")
                    .putLong(KEY_LEASE_EXPIRES_AT_MS, 0L)
                    .commit();
        }
    }
}
