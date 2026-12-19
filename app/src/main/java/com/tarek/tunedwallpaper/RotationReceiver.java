package com.tarek.tunedwallpaper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class RotationReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            WallpaperRotator.scheduleRotation(context);
        } else if (WallpaperRotator.ACTION_ROTATE_TICK.equals(action)) {
            if (!WallpaperPrefs.isAutoRotateEnabled(context)) {
                return;
            }
            PendingResult result = goAsync();
            new Thread(() -> {
                try {
                    WallpaperRotator.applyNextWallpaper(context);
                } finally {
                    result.finish();
                }
            }).start();
        }
    }
}
