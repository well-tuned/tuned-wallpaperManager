package com.tarek.tunedwallpaper;

import android.content.Context;
import android.content.SharedPreferences;

public final class WallpaperPrefs {

    public static final String PREFS_NAME = "tuned_wallpaper_prefs";
    public static final String KEY_FOLDER_URI = "folder_uri";
    public static final String KEY_INTERVAL_MIN = "interval_min";
    public static final String KEY_AUTO_ROTATE = "auto_rotate";
    public static final String KEY_CURRENT_INDEX = "current_index";
    public static final String KEY_CURRENT_NAME = "current_name";
    public static final String KEY_TOTAL_COUNT = "total_count";
    public static final String KEY_MEDIA_MODE = "media_mode"; // 0=folder, 1=single_image, 2=video
    public static final String KEY_VIDEO_URI = "video_uri";
    public static final String KEY_NEXT_CHANGE_AT = "next_change_at";

    public static final int MODE_FOLDER = 0;
    public static final int MODE_SINGLE_IMAGE = 1;
    public static final int MODE_VIDEO = 2;

    public static final int[] INTERVAL_MINUTES = new int[]{
            0, 15, 30, 60, 180, 360, 720, 1440
    };

    public static final String[] INTERVAL_LABELS = new String[]{
            "Manual only",
            "Every 15 minutes",
            "Every 30 minutes",
            "Every 1 hour",
            "Every 3 hours",
            "Every 6 hours",
            "Every 12 hours",
            "Daily (24 hours)"
    };

    private WallpaperPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getFolderUri(Context context) {
        return prefs(context).getString(KEY_FOLDER_URI, null);
    }

    public static void setFolderUri(Context context, String uri) {
        prefs(context).edit()
                .putString(KEY_FOLDER_URI, uri)
                .putInt(KEY_CURRENT_INDEX, -1)
                .apply();
    }

    public static int getIntervalMinutes(Context context) {
        return prefs(context).getInt(KEY_INTERVAL_MIN, 60);
    }

    public static void setIntervalMinutes(Context context, int minutes) {
        prefs(context).edit().putInt(KEY_INTERVAL_MIN, minutes).apply();
    }

    public static boolean isAutoRotateEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_ROTATE, true);
    }

    public static void setAutoRotateEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_ROTATE, enabled).apply();
    }

    public static int getCurrentIndex(Context context) {
        return prefs(context).getInt(KEY_CURRENT_INDEX, -1);
    }

    public static void setCurrentState(Context context, int index, String name, int totalCount) {
        prefs(context).edit()
                .putInt(KEY_CURRENT_INDEX, index)
                .putString(KEY_CURRENT_NAME, name)
                .putInt(KEY_TOTAL_COUNT, totalCount)
                .apply();
    }

    public static String getCurrentName(Context context) {
        return prefs(context).getString(KEY_CURRENT_NAME, "None selected");
    }

    public static int getTotalCount(Context context) {
        return prefs(context).getInt(KEY_TOTAL_COUNT, 0);
    }

    public static String getIntervalLabel(int minutes) {
        for (int i = 0; i < INTERVAL_MINUTES.length; i++) {
            if (INTERVAL_MINUTES[i] == minutes) {
                return INTERVAL_LABELS[i];
            }
        }
        return "Every " + minutes + " min";
    }

    public static int getMediaMode(Context context) {
        return prefs(context).getInt(KEY_MEDIA_MODE, MODE_FOLDER);
    }

    public static void setMediaMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_MEDIA_MODE, mode).apply();
    }

    public static String getVideoUri(Context context) {
        return prefs(context).getString(KEY_VIDEO_URI, null);
    }

    public static void setVideoUri(Context context, String uri) {
        prefs(context).edit().putString(KEY_VIDEO_URI, uri).apply();
    }

    public static long getNextChangeAt(Context context) {
        return prefs(context).getLong(KEY_NEXT_CHANGE_AT, 0L);
    }

    public static void setNextChangeAt(Context context, long timestampMs) {
        prefs(context).edit().putLong(KEY_NEXT_CHANGE_AT, timestampMs).apply();
    }
}
