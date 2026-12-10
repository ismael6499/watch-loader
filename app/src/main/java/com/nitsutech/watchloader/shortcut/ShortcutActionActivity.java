package com.nitsutech.watchloader.shortcut;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Toast;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.agent.WatchAgentBus;
import com.nitsutech.watchloader.ui.MainActivity;
import com.nitsutech.watchloader.wearable.PhoneControlHelper;

/**
 * Lightweight translucent activity invoked by pinned Home Screen shortcuts and dynamic launcher shortcuts.
 */
public class ShortcutActionActivity extends Activity {

    public static final String EXTRA_ACTION = "action";
    public static final String EXTRA_OPEN_APP = "open_app";

    public static final String ACTION_TOGGLE_PHONE_ADB = "toggle_phone_adb";
    public static final String ACTION_TOGGLE_WATCH_ADB = "toggle_watch_adb";
    public static final String ACTION_TOGGLE_BOTH_ADB = "toggle_both_adb";

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        String action = intent != null ? intent.getStringExtra(EXTRA_ACTION) : null;
        boolean openApp = intent != null && intent.getBooleanExtra(EXTRA_OPEN_APP, false);

        if (!TextUtils.isEmpty(action)) {
            if (ACTION_TOGGLE_PHONE_ADB.equals(action)) {
                boolean enable = !PhoneControlHelper.isAdbWifiEnabled(this);
                String err = PhoneControlHelper.setAdbWifiEnabled(this, enable);
                WatchAgentBus.getInstance().notifyChanged();
                if (!err.isEmpty()) {
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(
                            this,
                            enable ? R.string.shortcut_phone_adb_enabled : R.string.shortcut_phone_adb_disabled,
                            Toast.LENGTH_SHORT).show();
                }
            } else if (ACTION_TOGGLE_WATCH_ADB.equals(action) || ACTION_TOGGLE_BOTH_ADB.equals(action)) {
                WatchShortcutService.enqueue(this, action);
            }
        }

        if (openApp) {
            Intent main = new Intent(this, MainActivity.class);
            main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(main);
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
