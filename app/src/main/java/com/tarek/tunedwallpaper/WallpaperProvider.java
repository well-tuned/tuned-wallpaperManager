package com.tarek.tunedwallpaper;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Exposes the current wallpaper managed by tuned-wallpaper to tuned-widgets
 * so widgets can render real blurred Liquid Glass backgrounds.
 */
public class WallpaperProvider extends ContentProvider {

    public static final String AUTHORITY = "com.tarek.tunedwallpaper.provider";
    public static final Uri CURRENT_WALLPAPER_URI = Uri.parse("content://" + AUTHORITY + "/current_wallpaper");

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (getContext() == null) {
            throw new FileNotFoundException("Context unavailable");
        }
        File file = WallpaperRotator.getCurrentWallpaperFile(getContext());
        if (!file.exists()) {
            throw new FileNotFoundException("No wallpaper set yet");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "image/jpeg";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
