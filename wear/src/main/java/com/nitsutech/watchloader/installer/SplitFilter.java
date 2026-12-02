package com.nitsutech.watchloader.installer;

import android.content.Context;
import android.os.Build;
import android.util.DisplayMetrics;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Filters split APK entries inside .apks/.zip archives for compatibility with the current watch.
 */
public final class SplitFilter {

    private static final List<String> KNOWN_ABIS = Arrays.asList(
            "arm64_v8a", "arm64-v8a",
            "armeabi_v7a", "armeabi-v7a",
            "armeabi", "x86_64", "x86"
    );

    private static final List<String> KNOWN_DENSITIES = Arrays.asList(
            "xxxhdpi", "xxhdpi", "xhdpi", "tvdpi", "hdpi", "mdpi", "ldpi"
    );

    private SplitFilter() {
    }

    public static boolean isCompatibleSplitEntry(Context context, String entryName) {
        if (entryName == null) {
            return false;
        }
        String fileName = new File(entryName).getName().toLowerCase(Locale.US);
        if (!fileName.endsWith(".apk")) {
            return false;
        }
        if (fileName.equals("base.apk") || fileName.equals("base-master.apk")) {
            return true;
        }

        // Check ABI compatibility
        String matchedAbiToken = findMatchingToken(fileName, KNOWN_ABIS);
        if (matchedAbiToken != null) {
            Set<String> supported = new HashSet<>();
            for (String abi : Build.SUPPORTED_ABIS) {
                supported.add(abi.toLowerCase(Locale.US));
                supported.add(abi.toLowerCase(Locale.US).replace('-', '_'));
            }
            if (!supported.contains(matchedAbiToken) && !supported.contains(matchedAbiToken.replace('-', '_'))) {
                return false;
            }
        }

        // Check density compatibility when split is density-specific
        String matchedDensity = findMatchingToken(fileName, KNOWN_DENSITIES);
        if (matchedDensity != null) {
            String watchBucket = resolveWatchDensityBucket(context.getResources().getDisplayMetrics().densityDpi);
            return matchedDensity.equals(watchBucket);
        }

        return true;
    }

    private static String findMatchingToken(String fileName, List<String> tokens) {
        for (String token : tokens) {
            if (fileName.contains("." + token + ".")
                    || fileName.contains("-" + token + ".")
                    || fileName.contains("_" + token + ".")) {
                return token;
            }
        }
        return null;
    }

    private static String resolveWatchDensityBucket(int dpi) {
        if (dpi <= DisplayMetrics.DENSITY_LOW) {
            return "ldpi";
        }
        if (dpi <= DisplayMetrics.DENSITY_MEDIUM) {
            return "mdpi";
        }
        if (dpi <= DisplayMetrics.DENSITY_TV) {
            return "tvdpi";
        }
        if (dpi <= DisplayMetrics.DENSITY_HIGH) {
            return "hdpi";
        }
        if (dpi <= DisplayMetrics.DENSITY_XHIGH) {
            return "xhdpi";
        }
        if (dpi <= DisplayMetrics.DENSITY_XXHIGH) {
            return "xxhdpi";
        }
        return "xxxhdpi";
    }
}
