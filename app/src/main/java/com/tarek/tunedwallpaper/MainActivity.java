package com.tarek.tunedwallpaper;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_PICK_FOLDER = 2001;
    private static final int REQ_PICK_IMAGE = 2002;
    private static final int REQ_PICK_VIDEO = 2003;

    private TextView statusText;
    private TextView folderInfoText;
    private TextView countdownText;
    private ImageView previewImage;
    private Button intervalBtn;
    private Button autoToggleBtn;
    private final Handler countdownHandler = new Handler(Looper.getMainLooper());
    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            updateCountdownText();
            countdownHandler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.status_text);
        folderInfoText = findViewById(R.id.folder_info_text);
        countdownText = findViewById(R.id.countdown_text);
        previewImage = findViewById(R.id.wallpaper_preview);
        Button pickFolderBtn = findViewById(R.id.btn_pick_folder);
        intervalBtn = findViewById(R.id.btn_interval);
        Button nextBtn = findViewById(R.id.btn_next_wallpaper);
        autoToggleBtn = findViewById(R.id.btn_toggle_auto);
        Button openWidgetsBtn = findViewById(R.id.btn_open_widgets);

        pickFolderBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_FOLDER);
        });

        findViewById(R.id.btn_pick_image).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_IMAGE);
        });

        findViewById(R.id.btn_pick_video).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("video/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_VIDEO);
        });

        intervalBtn.setOnClickListener(v -> showIntervalPicker());

        nextBtn.setOnClickListener(v -> applyNextAsync());

        autoToggleBtn.setOnClickListener(v -> {
            boolean newState = !WallpaperPrefs.isAutoRotateEnabled(this);
            WallpaperPrefs.setAutoRotateEnabled(this, newState);
            WallpaperRotator.scheduleRotation(this);
            updateUI();
        });

        findViewById(R.id.btn_set_live).setOnClickListener(v -> {
            if (WallpaperRotator.isLiveWallpaperActive(this)) {
                boolean ok = WallpaperRotator.disableLiveWallpaper(this);
                Toast.makeText(this, ok ? "Switched back to Static Wallpaper" : "Failed to switch back", Toast.LENGTH_SHORT).show();
                updateUI();
            } else {
                Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
                intent.putExtra(
                        WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                        new ComponentName(this, TunedLiveWallpaperService.class)
                );
                startActivity(intent);
            }
        });

        openWidgetsBtn.setOnClickListener(v -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(WallpaperRotator.WIDGETS_PACKAGE);
            if (launch != null) {
                startActivity(launch);
            } else {
                Toast.makeText(this, "tuned-widgets app is not installed", Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btn_check_update).setOnClickListener(v -> AppUpdater.checkForUpdates(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        WallpaperRotator.checkAndRotateIfDue(this, () -> runOnUiThread(this::updateUI));
        updateUI();
        countdownHandler.removeCallbacks(countdownTick);
        countdownHandler.post(countdownTick);
    }

    @Override
    protected void onPause() {
        countdownHandler.removeCallbacks(countdownTick);
        super.onPause();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        if (requestCode == REQ_PICK_FOLDER) {
            WallpaperPrefs.setMediaMode(this, WallpaperPrefs.MODE_FOLDER);
            WallpaperPrefs.setFolderUri(this, uri.toString());
            WallpaperRotator.scheduleRotation(this);
            applyNextAsync();
        } else if (requestCode == REQ_PICK_IMAGE) {
            new Thread(() -> {
                boolean ok = WallpaperRotator.applySingleImage(this, uri);
                runOnUiThread(() -> {
                    Toast.makeText(this, ok ? "Image set & synced to Tuned Widgets" : "Failed to load image", Toast.LENGTH_SHORT).show();
                    updateUI();
                });
            }).start();
        } else if (requestCode == REQ_PICK_VIDEO) {
            statusText.setText("Preparing video frame for Liquid Glass...");
            new Thread(() -> {
                boolean ok = WallpaperRotator.applyVideoWallpaper(this, uri);
                runOnUiThread(() -> {
                    Toast.makeText(this, ok ? "Video ready! Tap 'Set as Live Wallpaper'" : "Failed to load video", Toast.LENGTH_LONG).show();
                    updateUI();
                });
            }).start();
        }
    }

    private void showIntervalPicker() {
        int current = WallpaperPrefs.getIntervalMinutes(this);
        int checked = 0;
        for (int i = 0; i < WallpaperPrefs.INTERVAL_MINUTES.length; i++) {
            if (WallpaperPrefs.INTERVAL_MINUTES[i] == current) {
                checked = i;
                break;
            }
        }

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Wallpaper Rotation Interval")
                .setSingleChoiceItems(WallpaperPrefs.INTERVAL_LABELS, checked, (dialog, which) -> {
                    WallpaperPrefs.setIntervalMinutes(this, WallpaperPrefs.INTERVAL_MINUTES[which]);
                    WallpaperRotator.scheduleRotation(this);
                    updateUI();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyNextAsync() {
        statusText.setText("Applying wallpaper...");
        statusText.setTextColor(0xFFFFB4C8);
        new Thread(() -> {
            List<WallpaperRotator.ImageEntry> images = WallpaperRotator.listFolderImages(this);
            boolean ok = !images.isEmpty() && WallpaperRotator.applyNextWallpaper(this);
            if (ok) {
                WallpaperRotator.scheduleRotation(this);
            }
            runOnUiThread(() -> {
                if (ok) {
                    Toast.makeText(this, "Wallpaper updated & synced to Tuned Widgets", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, images.isEmpty() ? "Pick a folder with images first" : "Failed to apply wallpaper", Toast.LENGTH_SHORT).show();
                }
                updateUI();
            });
        }).start();
    }

    private void updateUI() {
        String folderUri = WallpaperPrefs.getFolderUri(this);
        boolean autoEnabled = WallpaperPrefs.isAutoRotateEnabled(this);
        int interval = WallpaperPrefs.getIntervalMinutes(this);

        intervalBtn.setText("Rotation: " + WallpaperPrefs.getIntervalLabel(interval));
        autoToggleBtn.setText(autoEnabled ? "Auto-Rotate: ON" : "Auto-Rotate: OFF");

        Button liveBtn = findViewById(R.id.btn_set_live);
        boolean liveActive = WallpaperRotator.isLiveWallpaperActive(this);
        liveBtn.setText(liveActive
                ? "Disable Live Wallpaper (Back to Static)"
                : "Set as Live Wallpaper (3D Parallax)");

        if (folderUri == null) {
            statusText.setText("Pick a wallpaper folder to link with Tuned Widgets");
            statusText.setTextColor(0xFFFFB4C8);
            folderInfoText.setText("No folder selected yet");
        } else {
            int total = WallpaperPrefs.getTotalCount(this);
            String current = WallpaperPrefs.getCurrentName(this);
            statusText.setText("Linked to Tuned Widgets (Liquid Glass Ready)");
            statusText.setTextColor(0xFF4ADE80);
            folderInfoText.setText("Current: " + current + (total > 0 ? " (" + total + " images)" : ""));
        }

        updateCountdownText();

        File file = WallpaperRotator.getCurrentWallpaperFile(this);
        if (file.exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp != null) {
                previewImage.setImageBitmap(bmp);
            }
        }
    }

    private void updateCountdownText() {
        if (countdownText == null) {
            return;
        }
        String folderUri = WallpaperPrefs.getFolderUri(this);
        if (folderUri == null) {
            countdownText.setText("Next change: No folder selected");
            return;
        }
        if (!WallpaperPrefs.isAutoRotateEnabled(this)) {
            countdownText.setText("Next change: OFF");
            return;
        }
        int interval = WallpaperPrefs.getIntervalMinutes(this);
        if (interval <= 0) {
            countdownText.setText("Next change: Manual only");
            return;
        }
        long nextAt = WallpaperPrefs.getNextChangeAt(this);
        if (nextAt <= 0L) {
            WallpaperRotator.scheduleRotation(this);
            nextAt = WallpaperPrefs.getNextChangeAt(this);
        }
        long remainingMs = nextAt - System.currentTimeMillis();
        if (remainingMs <= 0L) {
            countdownText.setText("Next change: Rotating now...");
            WallpaperRotator.checkAndRotateIfDue(this, () -> runOnUiThread(this::updateUI));
            return;
        }
        long totalSec = (remainingMs + 999L) / 1000L;
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0) {
            countdownText.setText(String.format(Locale.US, "Next change in: %02d:%02d:%02d (Random)", hours, mins, secs));
        } else {
            countdownText.setText(String.format(Locale.US, "Next change in: %02d:%02d (Random)", mins, secs));
        }
    }
}
