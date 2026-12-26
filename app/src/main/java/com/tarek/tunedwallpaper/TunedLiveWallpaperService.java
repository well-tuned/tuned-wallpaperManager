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
            // tuned-widgets treats a missing RESULT_OK as "live glass disabled" and swaps
            // every widget to its static fallback, so a scene that arrives mid-swipe is
            // accepted and applied once the swipe settles instead of being dropped.
            boolean accepted = false;
            for (TunedEngine engine : activeEngines) accepted |= engine.acceptGlass(intent);
            if (accepted && isOrderedBroadcast()) setResultCode(android.app.Activity.RESULT_OK);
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

        private final Runnable rotationCheck = new Runnable() {
            @Override
            public void run() {
                if (!visible) return;
                WallpaperRotator.checkAndRotateIfDue(TunedLiveWallpaperService.this, null);
                long nextAt = WallpaperPrefs.getNextChangeAt(TunedLiveWallpaperService.this);
                if (nextAt > 0L && WallpaperRotator.canAutoRotate(TunedLiveWallpaperService.this)) {
                    long delay = Math.max(1000L, Math.min(nextAt - System.currentTimeMillis(), 60_000L));
                    mainHandler.removeCallbacks(this);
                    mainHandler.postDelayed(this, delay);
                }
            }
        };

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            activeEngines.add(this);
            setOffsetNotificationsEnabled(true);
            setTouchEventsEnabled(true);
            WallpaperRotator.checkAndRotateIfDue(TunedLiveWallpaperService.this, null);
            reloadMedia();
        }

        @Override
        public void onDestroy() {
            mainHandler.removeCallbacks(rotationCheck);
            mainHandler.removeCallbacks(publish);
            mainHandler.removeCallbacks(offsetTimeout);
            android.view.Choreographer.getInstance().removeFrameCallback(frame);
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
            trace = android.util.Log.isLoggable(TRACE, android.util.Log.DEBUG);
            if (!visible) {
                mainHandler.removeCallbacks(rotationCheck);
                dragging = false;
                if (offsetDriven) settleOn(Math.round(travel));
            } else {
                mainHandler.removeCallbacks(rotationCheck);
                mainHandler.post(rotationCheck);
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
        private float travel, base;
        private final float slop = android.view.ViewConfiguration.get(TunedLiveWallpaperService.this).getScaledTouchSlop();
        private boolean offsetsTrusted, offsetDriven;
        private Intent pendingGlass;
        // Swipe telemetry: adb shell setprop log.tag.TunedGlassSync DEBUG, then toggle the wallpaper visibility.
        private static final String TRACE = "TunedGlassSync";
        private boolean trace;
        private float lastXOffset = .5f, lastXStep;
        private int lastXPixel;
        private boolean framePending;
        // Touch events reach the wallpaper unbatched (up to the panel's sampling rate);
        // render at most once per vsync so lockHardwareCanvas never backs up the queue.
        private final android.view.Choreographer.FrameCallback frame = frameTimeNanos -> {
            framePending = false;
            drawFrame();
        };

        private void requestFrame() {
            if (framePending) return;
            framePending = true;
            android.view.Choreographer.getInstance().postFrameCallback(frame);
        }

        private boolean moving() {
            return dragging || offsetDriven || (settle != null && settle.isRunning());
        }

        boolean acceptGlass(Intent intent) {
            if (isPreview() || mediaPlayer != null || wallpaper == null) return false;
            if (moving()) {
                pendingGlass = intent;
                return true;
            }
            pendingGlass = null;
            travel = 0;
            glass.update(intent);
            verifyOffsets();
            return drawFrame();
        }

        @Override
        public void onTouchEvent(android.view.MotionEvent event) {
            if (isPreview() || mediaPlayer != null || !visible) return;
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) velocity.clear();
            velocity.addMovement(event);
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    base = 0;
                    if (settle != null && settle.isRunning()) {
                        // The launcher catches a settling page where it is, so the glass
                        // continues from its current position instead of jumping to the target.
                        base = travel;
                        settle.removeAllListeners();
                        settle.cancel();
                        settle = null;
                        startDrag();
                    }
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        float dx = event.getX() - downX;
                        if (Math.abs(dx) < slop || Math.abs(dx) < Math.abs(event.getY() - downY)) return;
                        // The launcher starts scrolling from the point where it detected the
                        // drag, not from touch-down, so the slop distance is never applied.
                        downX = event.getX();
                        startDrag();
                    }
                    if (offsetDriven) return;
                    travel = clampTravel(base + (event.getX() - downX) / Math.max(1, getSurfaceHolder().getSurfaceFrame().width()));
                    requestFrame();
                    break;
                case android.view.MotionEvent.ACTION_CANCEL:
                case android.view.MotionEvent.ACTION_UP:
                    if (!dragging) break;
                    dragging = false;
                    mainHandler.removeCallbacks(publish);
                    if (offsetDriven) {
                        // The launcher's own settle animation keeps arriving through onOffsetsChanged.
                        mainHandler.postDelayed(publish, 600);
                        mainHandler.removeCallbacks(offsetTimeout);
                        mainHandler.postDelayed(offsetTimeout, 1500);
                        break;
                    }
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
                            settleOn(end);
                        }
                    });
                    settle.start();
                    mainHandler.postDelayed(publish, 310);
                    break;
            }
        }

        // Never stay offset-driven if a launcher stops reporting before reaching a page.
        private final Runnable offsetTimeout = () -> {
            if (offsetDriven && !dragging) settleOn(Math.round(travel));
        };

        private void startDrag() {
            dragging = true;
            mainHandler.removeCallbacks(publish);
            Intent start = new Intent(ACTION_WALLPAPER_OFFSET);
            start.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            start.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
            start.putExtra("dragging", true);
            sendBroadcast(start, "com.tarek.tunedwallpaper.SYNC");
        }

        private float clampTravel(float t) {
            return Math.max(-1f, Math.min(1f, t));
        }

        /** Commits a finished swipe: the page moves by {@code end} and travel returns to rest. */
        private void settleOn(float end) {
            glass.finish(end);
            travel = 0;
            offsetDriven = false;
            if (pendingGlass != null) {
                glass.update(pendingGlass);
                pendingGlass = null;
            }
            verifyOffsets();
            drawFrame();
        }

        /** Offsets drive the glass only while the launcher's resting offset matches the glass page. */
        private void verifyOffsets() {
            float position = glass.offsetTravel(lastXOffset, lastXStep);
            offsetsTrusted = !Float.isNaN(position) && Math.abs(position) < .01f;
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
            lastXOffset = xOffset;
            lastXStep = xOffsetStep;
            lastXPixel = xPixelOffset;
            if (trace) android.util.Log.d(TRACE, "offset t=" + android.os.SystemClock.uptimeMillis()
                    + " x=" + xOffset + " step=" + xOffsetStep + " px=" + xPixelOffset + " drag=" + dragging);
            // When the launcher scrolls its wallpaper, xOffset is the exact position it rendered,
            // including its own drag ratio, spring and fling curve. Follow it 1:1 instead of
            // predicting the motion from touch. Launchers that keep the wallpaper centred never
            // move xOffset away from the resting page, so they stay on the touch path.
            float position = glass.offsetTravel(xOffset, xOffsetStep);
            boolean moving = dragging || (settle != null && settle.isRunning());
            if (!Float.isNaN(position)) {
                if (offsetsTrusted && (offsetDriven || Math.abs(position) > .002f)) {
                    if (settle != null) {
                        settle.removeAllListeners();
                        settle.cancel();
                        settle = null;
                    }
                    offsetDriven = true;
                    travel = clampTravel(position);
                    drawFrame();
                    float rounded = Math.round(travel);
                    if (!dragging && Math.abs(travel - rounded) < .001f) {
                        settleOn(rounded);
                        mainHandler.removeCallbacks(publish);
                        mainHandler.postDelayed(publish, 75);
                    }
                    return;
                }
                if (!moving) offsetsTrusted = Math.abs(position) < .01f;
            }
            if (moving) return;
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

        private final Rect src = new Rect(), dst = new Rect();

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

                    src.set(left, top, Math.min(bw, left + srcW), Math.min(bh, top + srcH));
                    dst.set(0, 0, cw, ch);
                    canvas.drawBitmap(wallpaper, src, dst, null);
                    if (!isPreview()) glass.draw(canvas, wallpaper, src, dst, travel);
                    if (trace) android.util.Log.d(TRACE, "frame t=" + android.os.SystemClock.uptimeMillis()
                            + " x=" + lastXOffset + " step=" + lastXStep + " px=" + lastXPixel
                            + " travel=" + travel + " panelX=" + glass.firstPanelX(travel, cw)
                            + " drag=" + dragging + " settle=" + (settle != null));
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
