package com.tarek.tunedwallpaper;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hybrid Live Wallpaper inspired by open-source parallax engines (LiveSlider / Pallax / Beleco):
 * - Combines launcher onOffsetsChanged() swipe offsets with SensorManager TYPE_ROTATION_VECTOR
 *   so parallax works smoothly even on Xiaomi HyperOS where wallpaper scrolling is often locked.
 * - Also supports muted looping video wallpapers via MediaPlayer.
 */
public class TunedLiveWallpaperService extends WallpaperService {

    public static final String ACTION_WALLPAPER_OFFSET = "com.tarek.tunedwallpaper.ACTION_WALLPAPER_OFFSET";
    public static final String EXTRA_X_OFFSET = "x_offset";
    public static final String EXTRA_Y_OFFSET = "y_offset";

    private static final CopyOnWriteArrayList<TunedEngine> activeEngines = new CopyOnWriteArrayList<>();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static void reloadWallpaperIfRunning() {
        mainHandler.post(() -> {
            for (TunedEngine engine : activeEngines) {
                engine.reloadMedia();
            }
        });
    }

    @Override
    public Engine onCreateEngine() {
        return new TunedEngine();
    }

    private class TunedEngine extends Engine implements SensorEventListener {
        private Bitmap wallpaper;
        private MediaPlayer mediaPlayer;
        private SensorManager sensorManager;
        private Sensor rotationSensor;
        private final float[] rotationMatrix = new float[9];
        private final float[] orientation = new float[3];

        private float launcherX = 0.5f;
        private float launcherY = 0.5f;
        private float tiltX = 0f;
        private float tiltY = 0f;
        private float smoothX = 0.5f;
        private float smoothY = 0.5f;
        private float lastSentX = -1f;
        private long lastSentMs = 0L;
        private long lastFileModified = -1L;
        private boolean visible = true;

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            activeEngines.add(this);
            sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            if (sensorManager != null) {
                rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            }
            reloadMedia();
        }

        @Override
        public void onDestroy() {
            activeEngines.remove(this);
            unregisterSensor();
            releasePlayer();
            if (wallpaper != null && !wallpaper.isRecycled()) {
                wallpaper.recycle();
                wallpaper = null;
            }
            super.onDestroy();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            this.visible = visible;
            if (visible) {
                registerSensor();
            } else {
                unregisterSensor();
            }
            if (mediaPlayer != null) {
                try {
                    if (visible) {
                        mediaPlayer.start();
                    } else if (mediaPlayer.isPlaying()) {
                        mediaPlayer.pause();
                    }
                } catch (Exception ignored) {
                }
            } else if (visible) {
                checkFileUpdated();
                drawFrame();
            }
        }

        private void registerSensor() {
            if (sensorManager != null && rotationSensor != null) {
                sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_UI);
            }
        }

        private void unregisterSensor() {
            if (sensorManager != null) {
                sensorManager.unregisterListener(this);
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (!visible || mediaPlayer != null || event.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) {
                return;
            }
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values);
            SensorManager.getOrientation(rotationMatrix, orientation);

            // Roll -> horizontal parallax, Pitch -> subtle vertical parallax
            tiltX = clamp(-orientation[2] * 0.65f, -0.5f, 0.5f);
            tiltY = clamp((orientation[1] + 0.55f) * 0.35f, -0.35f, 0.35f);

            float targetX = clamp(launcherX + tiltX, 0f, 1f);
            float targetY = clamp(launcherY + tiltY, 0f, 1f);
            smoothX += (targetX - smoothX) * 0.18f;
            smoothY += (targetY - smoothY) * 0.18f;
            drawFrame();
            maybeBroadcastOffset(smoothX, smoothY);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            reloadMedia();
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            if (mediaPlayer == null) {
                drawFrame();
            }
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            unregisterSensor();
            releasePlayer();
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onOffsetsChanged(
                float xOffset,
                float yOffset,
                float xOffsetStep,
                float yOffsetStep,
                int xPixelOffset,
                int yPixelOffset
        ) {
            // Keep wallpaper perfectly CENTERED when launcher reports non-scrolling (xOffsetStep == 0).
            if (xOffsetStep > 0f && !Float.isNaN(xOffset)) {
                launcherX = clamp(xOffset, 0f, 1f);
            } else {
                launcherX = 0.5f;
            }
            if (yOffsetStep > 0f && !Float.isNaN(yOffset)) {
                launcherY = clamp(yOffset, 0f, 1f);
            } else {
                launcherY = 0.5f;
            }
            smoothX = clamp(launcherX + tiltX, 0f, 1f);
            smoothY = clamp(launcherY + tiltY, 0f, 1f);
            if (mediaPlayer == null) {
                checkFileUpdated();
                drawFrame();
            }
            maybeBroadcastOffset(smoothX, smoothY);
        }

        private void maybeBroadcastOffset(float x, float y) {
            long now = System.currentTimeMillis();
            if (Math.abs(x - lastSentX) >= 0.025f && now - lastSentMs >= 180L) {
                lastSentX = x;
                lastSentMs = now;
                Intent intent = new Intent(ACTION_WALLPAPER_OFFSET);
                intent.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
                intent.putExtra(EXTRA_X_OFFSET, x);
                intent.putExtra(EXTRA_Y_OFFSET, y);
                sendBroadcast(intent);
            }
        }

        private void checkFileUpdated() {
            File file = WallpaperRotator.getCurrentWallpaperFile(TunedLiveWallpaperService.this);
            if (file.exists() && file.lastModified() != lastFileModified) {
                reloadMedia();
            }
        }

        void reloadMedia() {
            int mode = WallpaperPrefs.getMediaMode(TunedLiveWallpaperService.this);
            String videoUriStr = WallpaperPrefs.getVideoUri(TunedLiveWallpaperService.this);
            if (mode == WallpaperPrefs.MODE_VIDEO && videoUriStr != null && !videoUriStr.isEmpty()) {
                startVideo(Uri.parse(videoUriStr));
                return;
            }
            releasePlayer();
            File file = WallpaperRotator.getCurrentWallpaperFile(TunedLiveWallpaperService.this);
            if (file.exists()) {
                lastFileModified = file.lastModified();
                Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (decoded != null) {
                    Bitmap old = wallpaper;
                    wallpaper = decoded;
                    if (old != null && !old.isRecycled() && old != decoded) {
                        old.recycle();
                    }
                    drawFrame();
                }
            }
        }

        private void startVideo(Uri uri) {
            releasePlayer();
            SurfaceHolder holder = getSurfaceHolder();
            if (holder == null || holder.getSurface() == null || !holder.getSurface().isValid()) {
                return;
            }
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setSurface(holder.getSurface());
                mp.setDataSource(TunedLiveWallpaperService.this, uri);
                mp.setLooping(true);
                mp.setVolume(0f, 0f);
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
                mp.setOnPreparedListener(player -> {
                    if (visible) {
                        player.start();
                    }
                });
                mp.prepareAsync();
                mediaPlayer = mp;
            } catch (Exception ignored) {
                releasePlayer();
            }
        }

        private void releasePlayer() {
            if (mediaPlayer != null) {
                try {
                    mediaPlayer.stop();
                } catch (Exception ignored) {
                }
                try {
                    mediaPlayer.release();
                } catch (Exception ignored) {
                }
                mediaPlayer = null;
            }
        }

        private void drawFrame() {
            SurfaceHolder holder = getSurfaceHolder();
            if (holder == null) {
                return;
            }
            Canvas canvas = null;
            try {
                canvas = holder.lockCanvas();
                if (canvas == null) {
                    return;
                }
                int cw = canvas.getWidth();
                int ch = canvas.getHeight();
                canvas.drawColor(0xFF0D0D14);

                if (wallpaper != null && !wallpaper.isRecycled()) {
                    int bw = wallpaper.getWidth();
                    int bh = wallpaper.getHeight();

                    // Slight zoom (1.08x) so gyroscope parallax always has clean overflow room without black borders.
                    float scale = Math.max((float) cw / (float) bw, (float) ch / (float) bh) * 1.08f;
                    int srcW = Math.min(bw, Math.round(cw / scale));
                    int srcH = Math.min(bh, Math.round(ch / scale));
                    int maxLeft = Math.max(0, bw - srcW);
                    int maxTop = Math.max(0, bh - srcH);
                    int left = Math.round(maxLeft * smoothX);
                    int top = Math.round(maxTop * smoothY);

                    Rect src = new Rect(left, top, Math.min(bw, left + srcW), Math.min(bh, top + srcH));
                    Rect dst = new Rect(0, 0, cw, ch);
                    canvas.drawBitmap(wallpaper, src, dst, null);
                }
            } catch (Exception ignored) {
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas);
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        private float clamp(float v, float min, float max) {
            return Math.max(min, Math.min(max, v));
        }
    }
}
