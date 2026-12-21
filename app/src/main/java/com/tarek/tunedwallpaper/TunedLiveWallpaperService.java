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

/** The photo stays centered. Only glass masks travel between launcher pages. */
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

    private final android.content.BroadcastReceiver geometry = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            for (TunedEngine engine : activeEngines) {
                if (!engine.isPreview() && !engine.dragging && (engine.settle == null || !engine.settle.isRunning()) && engine.mediaPlayer == null) {
                    if (engine.settle != null) engine.settle.cancel();
                    engine.travel = 0;
                    engine.glass.update(intent);
                    if (engine.drawFrame() && isOrderedBroadcast()) setResultCode(android.app.Activity.RESULT_OK);
                }
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        android.content.IntentFilter filter = new android.content.IntentFilter("com.tarek.tunedwallpaper.GLASS");
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(geometry, filter, "com.tarek.tunedwallpaper.SYNC", mainHandler, RECEIVER_EXPORTED);
        } else {
            registerReceiver(geometry, filter, "com.tarek.tunedwallpaper.SYNC", mainHandler);
        }
    }

    @Override public void onDestroy() {
        unregisterReceiver(geometry);
        super.onDestroy();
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
            if (settle != null) settle.cancel();
            velocity.recycle();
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
                mainHandler.post(publish);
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

        private final android.view.VelocityTracker velocity = android.view.VelocityTracker.obtain();
        private float downX, downY;
        private boolean dragging;
        private final GlassSurface glass = new GlassSurface(TunedLiveWallpaperService.this);
        private android.animation.ValueAnimator settle;
        private float travel;

        @Override
        public void onTouchEvent(android.view.MotionEvent event) {
            if (isPreview() || mediaPlayer != null || !visible) return;
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) velocity.clear();
            velocity.addMovement(event);
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (settle != null && settle.isRunning()) settle.end();
                    downX = event.getX();
                    downY = event.getY();
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - downX;
                    if (!dragging && (Math.abs(dx) < 24 || Math.abs(dx) < Math.abs(event.getY() - downY))) return;
                    if (!dragging) {
                        Intent start = new Intent(ACTION_WALLPAPER_OFFSET);
                        start.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                        start.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
                        start.putExtra("dragging", true);
                        sendBroadcast(start, "com.tarek.tunedwallpaper.SYNC");
                        dragging = true;
                    }
                    mainHandler.removeCallbacks(publish);
                    travel = dx / Math.max(1, getSurfaceHolder().getSurfaceFrame().width());
                    drawFrame();
                    break;
                case android.view.MotionEvent.ACTION_CANCEL:
                case android.view.MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        mainHandler.removeCallbacks(publish);
                        velocity.computeCurrentVelocity(1000);
                        float speed = velocity.getXVelocity() / getResources().getDisplayMetrics().density;
                        float end = releaseTarget(travel, speed, event.getActionMasked());
                        settle = android.animation.ValueAnimator.ofFloat(travel, end);
                        settle.setDuration(300);
                        settle.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
                        settle.addUpdateListener(animation -> {
                            travel = (float) animation.getAnimatedValue();
                            drawFrame();
                        });
                        settle.addListener(new android.animation.AnimatorListenerAdapter() {
                            @Override public void onAnimationEnd(android.animation.Animator animation) {
                                settle = null;
                                glass.finish(end);
                                travel = 0;
                            }
                        });
                        settle.start();
                        mainHandler.postDelayed(publish, 310);
                    }
                    break;
            }
        }

        // HyperOS snaps a slow drag back until the next page occupies half the screen.
        // A deliberate fling can cross that boundary or reverse the current drag.
        private float releaseTarget(float distance, float speedDp, int action) {
            if (action == android.view.MotionEvent.ACTION_CANCEL || !glass.canMove(distance)) return 0;
            if (Math.abs(speedDp) >= 400 && Math.abs(distance) > .06f) {
                return distance * speedDp > 0 ? Math.signum(distance) : 0;
            }
            return Math.abs(distance) >= .5f ? Math.signum(distance) : 0;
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
            if (dragging || (settle != null && settle.isRunning())) return;
            mainHandler.removeCallbacks(publish);
            mainHandler.postDelayed(publish, 75);
        }

        private final Runnable publish = () -> {
            if (isPreview() || mediaPlayer != null || wallpaper == null || !visible) return;
            Intent intent = new Intent(ACTION_WALLPAPER_OFFSET);
            intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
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

        private boolean drawFrame() {
            SurfaceHolder holder = getSurfaceHolder();
            if (holder == null) {
                return false;
            }
            Canvas canvas = null;
            try {
                canvas = holder.lockHardwareCanvas();
                if (canvas == null) {
                    return false;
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
                    if (!isPreview()) glass.draw(canvas, wallpaper, src, dst, travel);
                    return true;
                }
            } catch (Exception ignored) {
                android.util.Log.e("TunedWallpaper", "Could not draw glass frame", ignored);
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas);
                    } catch (Exception ignored) {
                    }
                }
            }
            return false;
        }
    }
}
