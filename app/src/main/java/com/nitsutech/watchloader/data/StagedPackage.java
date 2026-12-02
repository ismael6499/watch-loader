package com.nitsutech.watchloader.data;

import android.graphics.drawable.Drawable;

import com.nitsutech.watchloader.common.TransferMetadata;

import java.io.File;

/**
 * Holds a locally staged APK or APKS/ZIP file ready to be streamed to the watch.
 */
public final class StagedPackage {

    public final File file;
    public final TransferMetadata metadata;
    public final Drawable icon;

    public StagedPackage(File file, TransferMetadata metadata, Drawable icon) {
        this.file = file;
        this.metadata = metadata;
        this.icon = icon;
    }
}
