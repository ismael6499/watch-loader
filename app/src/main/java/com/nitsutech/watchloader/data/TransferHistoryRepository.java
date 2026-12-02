package com.nitsutech.watchloader.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.nitsutech.watchloader.common.InstallResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists recent installation results locally using SharedPreferences JSON.
 */
public final class TransferHistoryRepository {

    private static final String PREFS_NAME = "watchloader_history";
    private static final String KEY_ITEMS = "items_json";
    private static final int MAX_ITEMS = 30;

    private final SharedPreferences prefs;

    public TransferHistoryRepository(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized List<InstallResult> getAll() {
        String raw = prefs.getString(KEY_ITEMS, "[]");
        List<InstallResult> items = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                InstallResult item = InstallResult.fromJsonObject(obj);
                if (item != null) {
                    items.add(item);
                }
            }
        } catch (JSONException ignored) {
        }
        return items;
    }

    public synchronized void add(InstallResult result) {
        if (result == null) {
            return;
        }
        List<InstallResult> current = getAll();
        List<InstallResult> updated = new ArrayList<>();
        updated.add(result);
        for (InstallResult existing : current) {
            if (!result.transferId.isEmpty() && result.transferId.equals(existing.transferId)) {
                continue;
            }
            updated.add(existing);
            if (updated.size() >= MAX_ITEMS) {
                break;
            }
        }
        save(updated);
    }

    public synchronized void clear() {
        prefs.edit().remove(KEY_ITEMS).apply();
    }

    private void save(List<InstallResult> items) {
        JSONArray array = new JSONArray();
        for (InstallResult item : items) {
            array.put(item.toJsonObject());
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply();
    }
}
