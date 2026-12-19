package com.tarek.tunedwallpaper;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.media.MediaPlayer;
import android.net.Uri;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;

/**
 * Live Wallpaper that renders:
 * - Image wallpapers (single or folder rotation) with smooth parallax scrolling
 * - Looping muted video wallpapers via MediaPlayer
 * And broadcasts real-time launcher swipe offsets (xOffset/yOffset) to tuned-widgets.
 */
public class TunedLiveWallpaperService extends WallpaperService {

    public static final String ACTION_WALLPAPER_OFFSET = "com.tarek.tunedwallpaper.ACTION_WALLPAPER_OFFSET";
    public static final String EXTRA_X_OFFSET = "x_offset";
    public static final String EXTRA_Y_OFFSET = "y_offset";

    private static volatile TunedEngine activeEngine = null;

    public static void reloadWallpaperIfRunning() {
        TunedEngine engine = activeEngine;
        if (engine != null) {
            engine.reloadMedia();
        }
    }

    @Override
    public Engine onCreateEngine() {
        return new TunedEngine();
    }

    private class TunedEngine extends Engine {
        private Bitmap wallpaper;
        private MediaPlayer mediaPlayer;
        private float xOffset = 0.5f;
        private float yOffset = 0.5f;
        private float lastSentX = -1f;
        private long lastSentMs = 0L;
        private boolean visible = true;

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            activeEngine = this;
            reloadMedia();
        }

        @Override
        public void onDestroy() {
            if (activeEngine == this) {
                activeEngine = null;
            }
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
                drawFrame();
            }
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
            this.xOffset = xOffset;
            this.yOffset = yOffset;
            if (mediaPlayer == null) {
                drawFrame();
            }

            long now = System.currentTimeMillis();
            if (Math.abs(xOffset - lastSentX) >= 0.015f || now - lastSentMs >= 160L) {
                if (Math.abs(xOffset - lastSentX) >= 0.005f) {
                    lastSentX = xOffset;
                    lastSentMs = now;
                    Intent intent = new Intent(ACTION_WALLPAPER_OFFSET);
                    intent.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
                    intent.putExtra(EXTRA_X_OFFSET, xOffset);
                    intent.putExtra(EXTRA_Y_OFFSET, yOffset);
                    sendBroadcast(intent);
                }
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

                    float scale = Math.max((float) cw / (float) bw, (float) ch / (float) bh);
                    int srcW = Math.round(cw / scale);
                    int srcH = Math.round(ch / scale);
                    int maxLeft = Math.max(0, bw - srcW);
                    int maxTop = Math.max(0, bh - srcH);
                    int left = Math.round(maxLeft * Math.max(0f, Math.min(1f, xOffset)));
                    int top = Math.round(maxTop * Math.max(0f, Math.min(1f, yOffset)));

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
    }
}
