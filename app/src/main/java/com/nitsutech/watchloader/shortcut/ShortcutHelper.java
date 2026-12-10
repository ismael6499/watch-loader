package com.nitsutech.watchloader.shortcut;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.nitsutech.watchloader.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Creates dynamic launcher shortcuts (long-press app icon) and pins custom 1x1 Home Screen
 * shortcut icons for Phone and Watch ADB Wi-Fi toggles.
 */
public final class ShortcutHelper {

    public static final class ShortcutPreset {
        public final String key;
        public final @StringRes int titleRes;
        public final @StringRes int descRes;
        public final String action;
        public final @DrawableRes int iconRes;

        public ShortcutPreset(
                String key,
                @StringRes int titleRes,
                @StringRes int descRes,
                String action,
                @DrawableRes int iconRes) {
            this.key = key;
            this.titleRes = titleRes;
            this.descRes = descRes;
            this.action = action;
            this.iconRes = iconRes;
        }
    }

    private ShortcutHelper() {
    }

    public static List<ShortcutPreset> getAvailablePresets() {
        List<ShortcutPreset> list = new ArrayList<>();
        list.add(new ShortcutPreset(
                "toggle_both_adb",
                R.string.sc_toggle_both_adb,
                R.string.sc_toggle_both_adb_desc,
                ShortcutActionActivity.ACTION_TOGGLE_BOTH_ADB,
                R.drawable.ic_shortcut_both_adb));
        list.add(new ShortcutPreset(
                "toggle_phone_adb",
                R.string.sc_toggle_phone_adb,
                R.string.sc_toggle_phone_adb_desc,
                ShortcutActionActivity.ACTION_TOGGLE_PHONE_ADB,
                R.drawable.ic_shortcut_phone_adb));
        list.add(new ShortcutPreset(
                "toggle_watch_adb",
                R.string.sc_toggle_watch_adb,
                R.string.sc_toggle_watch_adb_desc,
                ShortcutActionActivity.ACTION_TOGGLE_WATCH_ADB,
                R.drawable.ic_shortcut_watch_adb));
        return list;
    }

    public static void updateDynamicShortcuts(Context context) {
        try {
            List<ShortcutInfoCompat> list = new ArrayList<>();
            for (ShortcutPreset p : getAvailablePresets()) {
                list.add(buildShortcutInfo(context, p, false));
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, list);
        } catch (Exception ignored) {
        }
    }

    public static void pinShortcut(Context context, ShortcutPreset preset, boolean openApp) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            Toast.makeText(context, R.string.shortcut_not_supported, Toast.LENGTH_SHORT).show();
            return;
        }
        ShortcutInfoCompat info = buildShortcutInfo(context, preset, openApp);
        boolean requested = ShortcutManagerCompat.requestPinShortcut(context, info, null);
        if (requested) {
            Toast.makeText(context, R.string.shortcut_pin_requested, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(context, R.string.shortcut_not_supported, Toast.LENGTH_SHORT).show();
        }
    }

    private static ShortcutInfoCompat buildShortcutInfo(
            Context context, ShortcutPreset preset, boolean openApp) {
        String label = context.getString(preset.titleRes);
        String id = "wl_" + preset.key + (openApp ? "_open" : "");

        Intent launch = new Intent(context, ShortcutActionActivity.class);
        launch.setAction(Intent.ACTION_VIEW);
        launch.putExtra(ShortcutActionActivity.EXTRA_ACTION, preset.action);
        launch.putExtra(ShortcutActionActivity.EXTRA_OPEN_APP, openApp);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);

        return new ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(IconCompat.createWithResource(context, preset.iconRes))
                .setIntent(launch)
                .build();
    }
}
