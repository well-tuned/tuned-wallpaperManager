package com.tarek.tunedwallpaper;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class WallpaperRotator {

    public static final String ACTION_ROTATE_TICK = "com.tarek.tunedwallpaper.ACTION_ROTATE_TICK";
    public static final String ACTION_WALLPAPER_CHANGED = "com.tarek.tunedwallpaper.ACTION_WALLPAPER_CHANGED";
    public static final String WIDGETS_PACKAGE = "com.tarek.tunedwidgets";
    public static final String CURRENT_FILE_NAME = "current_wallpaper.jpg";

    public static final class ImageEntry {
        public final Uri uri;
        public final String name;

        public ImageEntry(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }
    }

    private WallpaperRotator() {
    }

    public static File getCurrentWallpaperFile(Context context) {
        return new File(context.getFilesDir(), CURRENT_FILE_NAME);
    }

    public static List<ImageEntry> listFolderImages(Context context) {
        List<ImageEntry> results = new ArrayList<>();
        String folderUriStr = WallpaperPrefs.getFolderUri(context);
        if (folderUriStr == null || folderUriStr.isEmpty()) {
            return results;
        }

        Uri treeUri = Uri.parse(folderUriStr);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
        );

        String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };

        try (Cursor cursor = context.getContentResolver().query(childrenUri, projection, null, null, null)) {
            if (cursor == null) {
                return results;
            }
            while (cursor.moveToNext()) {
                String docId = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (mime != null && mime.startsWith("image/")) {
                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    results.add(new ImageEntry(docUri, name == null ? docId : name));
                }
            }
        } catch (Exception ignored) {
        }

        results.sort(Comparator.comparing(e -> e.name.toLowerCase()));
        return results;
    }

    public static boolean disableLiveWallpaper(Context context) {
        try {
            File file = getCurrentWallpaperFile(context);
            if (!file.exists()) {
                return false;
            }
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp == null) {
                return false;
            }
            WallpaperManager wm = WallpaperManager.getInstance(context);
            wm.setBitmap(bmp, null, true, WallpaperManager.FLAG_SYSTEM);
            bmp.recycle();
            notifyWidgetsApp(context);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean isLiveWallpaperActive(Context context) {
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            android.app.WallpaperInfo info = wm.getWallpaperInfo();
            return info != null && context.getPackageName().equals(info.getPackageName());
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean applySingleImage(Context context, Uri imageUri) {
        try {
            Bitmap bitmap = decodeScaledBitmap(context, imageUri);
            if (bitmap == null) {
                return false;
            }
            // Only overwrite system wallpaper with static bitmap if Live Wallpaper isn't active!
            if (!isLiveWallpaperActive(context)) {
                WallpaperManager wm = WallpaperManager.getInstance(context);
                wm.setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM);
            }

            File outFile = getCurrentWallpaperFile(context);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
            }
            bitmap.recycle();

            WallpaperPrefs.setMediaMode(context, WallpaperPrefs.MODE_SINGLE_IMAGE);
            WallpaperPrefs.setCurrentState(context, 0, "Single image", 1);
            TunedLiveWallpaperService.reloadWallpaperIfRunning();
            notifyWidgetsApp(context);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean applyVideoWallpaper(Context context, Uri videoUri) {
        try {
            // Extract a crisp representative frame so tuned-widgets can render Liquid Glass!
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            retriever.setDataSource(context, videoUri);
            Bitmap frame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) {
                frame = retriever.getFrameAtTime(0L);
            }
            retriever.release();

            if (frame != null) {
                File outFile = getCurrentWallpaperFile(context);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    frame.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                    fos.flush();
                }
                frame.recycle();
            }

            WallpaperPrefs.setVideoUri(context, videoUri.toString());
            WallpaperPrefs.setMediaMode(context, WallpaperPrefs.MODE_VIDEO);
            WallpaperPrefs.setCurrentState(context, 0, "Video wallpaper", 1);
            TunedLiveWallpaperService.reloadWallpaperIfRunning();
            notifyWidgetsApp(context);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean applyNextWallpaper(Context context) {
        List<ImageEntry> images = listFolderImages(context);
        if (images.isEmpty()) {
            WallpaperPrefs.setCurrentState(context, -1, "No images in folder", 0);
            return false;
        }

        int nextIndex = (WallpaperPrefs.getCurrentIndex(context) + 1) % images.size();
        ImageEntry entry = images.get(nextIndex);

        try {
            Bitmap bitmap = decodeScaledBitmap(context, entry.uri);
            if (bitmap == null) {
                return false;
            }

            // Only overwrite system wallpaper with static bitmap if Live Wallpaper isn't active!
            if (!isLiveWallpaperActive(context)) {
                WallpaperManager wm = WallpaperManager.getInstance(context);
                wm.setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM);
            }

            // Save local copy for ContentProvider bridge to tuned-widgets.
            File outFile = getCurrentWallpaperFile(context);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
            }

            bitmap.recycle();
            WallpaperPrefs.setCurrentState(context, nextIndex, entry.name, images.size());
            TunedLiveWallpaperService.reloadWallpaperIfRunning();
            notifyWidgetsApp(context);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static void notifyWidgetsApp(Context context) {
        Intent intent = new Intent(ACTION_WALLPAPER_CHANGED);
        intent.setPackage(WIDGETS_PACKAGE);
        context.sendBroadcast(intent);
    }

    public static void scheduleRotation(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }

        PendingIntent pi = createAlarmPendingIntent(context);
        am.cancel(pi);

        int minutes = WallpaperPrefs.getIntervalMinutes(context);
        if (!WallpaperPrefs.isAutoRotateEnabled(context) || minutes <= 0 || WallpaperPrefs.getFolderUri(context) == null) {
            return;
        }

        long intervalMs = minutes * 60L * 1000L;
        long triggerAt = System.currentTimeMillis() + intervalMs;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            if (am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        }
    }

    private static PendingIntent createAlarmPendingIntent(Context context) {
        Intent intent = new Intent(context, RotationReceiver.class);
        intent.setAction(ACTION_ROTATE_TICK);
        return PendingIntent.getBroadcast(
                context,
                1001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static Bitmap decodeScaledBitmap(Context context, Uri uri) {
        try {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int width = dm != null ? dm.widthPixels : 0;
            int height = dm != null ? dm.heightPixels : 0;
            try {
                WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        android.graphics.Rect boundsRect = wm.getMaximumWindowMetrics().getBounds();
                        if (boundsRect.width() > 0 && boundsRect.height() > 0) {
                            width = boundsRect.width();
                            height = boundsRect.height();
                        }
                    } else {
                        DisplayMetrics realDm = new DisplayMetrics();
                        wm.getDefaultDisplay().getRealMetrics(realDm);
                        if (realDm.widthPixels > 0 && realDm.heightPixels > 0) {
                            width = realDm.widthPixels;
                            height = realDm.heightPixels;
                        }
                    }
                }
            } catch (Exception ignored) {
                // Non-visual contexts (e.g. BroadcastReceiver) cannot query WindowManager display.
            }
            int reqW = Math.max(720, width > 0 ? width : 1080);
            int reqH = Math.max(1280, height > 0 ? height : 2400);

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
            }

            int sample = 1;
            while (bounds.outWidth / sample > reqW * 2 || bounds.outHeight / sample > reqH * 2) {
                sample *= 2;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                return BitmapFactory.decodeStream(is, null, opts);
            }
        } catch (Exception ignored) {
            return null;
        }
    }
}
