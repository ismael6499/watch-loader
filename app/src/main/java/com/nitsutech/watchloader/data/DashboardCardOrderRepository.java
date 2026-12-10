package com.nitsutech.watchloader.data;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Persists the user's preferred order of the dashboard cards using SharedPreferences.
 */
public final class DashboardCardOrderRepository {

    public static final String CARD_PHONE_ADB = "phone_adb";
    public static final String CARD_WATCH_STATUS = "watch_status";
    public static final String CARD_PACKAGE_TRANSFER = "package_transfer";

    private static final String PREFS_NAME = "watchloader_ui_prefs";
    private static final String KEY_CARD_ORDER = "dashboard_card_order";

    private static final List<String> DEFAULT_ORDER = Arrays.asList(
            CARD_PHONE_ADB,
            CARD_WATCH_STATUS,
            CARD_PACKAGE_TRANSFER
    );

    private final SharedPreferences prefs;

    public DashboardCardOrderRepository(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized List<String> getDefaultOrder() {
        return new ArrayList<>(DEFAULT_ORDER);
    }

    public synchronized List<String> getOrder() {
        String raw = prefs.getString(KEY_CARD_ORDER, "");
        if (raw == null || raw.isEmpty()) {
            return getDefaultOrder();
        }
        List<String> parsed = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                parsed.add(array.optString(i, ""));
            }
        } catch (JSONException ignored) {
            return getDefaultOrder();
        }
        return normalize(parsed);
    }

    public synchronized void saveOrder(List<String> order) {
        List<String> normalized = normalize(order);
        JSONArray array = new JSONArray();
        for (String id : normalized) {
            array.put(id);
        }
        prefs.edit().putString(KEY_CARD_ORDER, array.toString()).apply();
    }

    public synchronized List<String> reset() {
        prefs.edit().remove(KEY_CARD_ORDER).apply();
        return getDefaultOrder();
    }

    private List<String> normalize(List<String> candidate) {
        Set<String> valid = new LinkedHashSet<>();
        if (candidate != null) {
            for (String id : candidate) {
                if (DEFAULT_ORDER.contains(id)) {
                    valid.add(id);
                }
            }
        }
        for (String def : DEFAULT_ORDER) {
            valid.add(def);
        }
        return new ArrayList<>(valid);
    }
}
