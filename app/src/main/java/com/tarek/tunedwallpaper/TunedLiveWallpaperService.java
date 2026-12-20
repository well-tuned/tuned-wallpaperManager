package com.tarek.tunedwallpaper;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;
import java.util.concurrent.CopyOnWriteArrayList;

/** Draw the centered photo once. Launcher offsets only signal a widget refresh. */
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

    private class TunedEngine extends Engine {
        private Bitmap wallpaper;
        private MediaPlayer mediaPlayer;
        private long lastFileModified = -1L;
        private boolean visible = true;

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            activeEngines.add(this);
            setOffsetNotificationsEnabled(true);
            setTouchEventsEnabled(true);
            reloadMedia();
        }

        @Override
        public void onDestroy() {
            mainHandler.removeCallbacks(publish);
            activeEngines.remove(this);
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
            if (!visible) dragging = false;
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

        private float downX, downY;
        private boolean dragging;
        private long lastFrame;

        @Override
        public void onTouchEvent(android.view.MotionEvent event) {
            if (isPreview() || mediaPlayer != null || !visible) return;
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - downX;
                    if (!dragging && (Math.abs(dx) < 24 || Math.abs(dx) < Math.abs(event.getY() - downY))) return;
                    dragging = true;
                    if (event.getEventTime() - lastFrame < 48) return;
                    lastFrame = event.getEventTime();
                    mainHandler.removeCallbacks(publish);
                    Intent frame = new Intent(ACTION_WALLPAPER_OFFSET);
                    frame.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
                    frame.putExtra("travel", dx / Math.max(1, getSurfaceHolder().getSurfaceFrame().width()));
                    sendBroadcast(frame, "com.tarek.tunedwallpaper.SYNC");
                    break;
                case android.view.MotionEvent.ACTION_CANCEL:
                case android.view.MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        mainHandler.removeCallbacks(publish);
                        mainHandler.postDelayed(publish, 180);
                    }
                    break;
            }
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
            if (dragging) return;
            mainHandler.removeCallbacks(publish);
            mainHandler.postDelayed(publish, 75);
        }

        private final Runnable publish = () -> {
            if (isPreview() || mediaPlayer != null || wallpaper == null || !visible) return;
            Intent intent = new Intent(ACTION_WALLPAPER_OFFSET);
            intent.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
            intent.putExtra(EXTRA_X_OFFSET, 0.5f);
            intent.putExtra(EXTRA_Y_OFFSET, 0.5f);
            sendBroadcast(intent);
        };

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

                    float scale = Math.max((float) cw / (float) bw, (float) ch / (float) bh);
                    int srcW = Math.min(bw, Math.round(cw / scale));
                    int srcH = Math.min(bh, Math.round(ch / scale));
                    int maxLeft = Math.max(0, bw - srcW);
                    int maxTop = Math.max(0, bh - srcH);
                    int left = Math.round(maxLeft * .5f);
                    int top = Math.round(maxTop * .5f);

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
