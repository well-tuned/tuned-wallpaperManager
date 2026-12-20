package com.tarek.tunedwallpaper;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.os.Build;
import android.util.Log;
import android.view.MotionEvent;
import android.view.animation.DecelerateInterpolator;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;
import java.util.concurrent.CopyOnWriteArrayList;

/** Draw the centered photo and signature-authorized optical shapes during launcher swipes. */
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
        private boolean visible;
        private static final String SYNC = "com.tarek.tunedwallpaper.SYNC";
        private static final String GLASS = "com.tarek.tunedwallpaper.GLASS";
        private LiveGlassRenderer glass;
        private boolean receiverRegistered;
        private float travel, lastOffset = 0.5f, anchorOffset = 0.5f;
        private boolean haveOffset, offsetMoving, offsetsDuringTouch;
        private float offsetStep;
        private boolean preferHardware = Build.VERSION.SDK_INT >= 33;
        private boolean runtimeShaderFailed;
        private ValueAnimator settle;
        private boolean lastReady;
        private long lastAck = -1;
        private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final BroadcastReceiver glassReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (glass == null || isPreview() || !visible) return;
                int oldPage = glass.page();
                boolean hadPanels = glass.hasPanels();
                try {
                    android.graphics.Rect frame = getSurfaceHolder().getSurfaceFrame();
                    glass.configure(intent, frame.width(), frame.height());
                    if (!hadPanels || oldPage != glass.page() || (!dragging && !offsetMoving && settle == null)) {
                        stopSettling();
                        travel = 0f;
                        anchorOffset = lastOffset;
                    }
                    renderAndAck(true);
                } catch (Exception e) {
                    Log.w("TunedLiveGlass", "Invalid glass request", e);
                    glass.clear();
                    acknowledge(false, true);
                }
            }
        };

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            activeEngines.add(this);
            setOffsetNotificationsEnabled(true);
            setTouchEventsEnabled(true);
            if (!isPreview() && Build.VERSION.SDK_INT >= 33) {
                glass = new LiveGlassRenderer();
                TunedLiveWallpaperService.this.registerReceiver(glassReceiver, new IntentFilter(GLASS),
                        SYNC, mainHandler, Context.RECEIVER_EXPORTED);
                receiverRegistered = true;
            }
            reloadMedia();
        }

        @Override
        public void onDestroy() {
            mainHandler.removeCallbacks(publish);
            stopSettling();
            if (visible) acknowledge(false, true);
            if (receiverRegistered) TunedLiveWallpaperService.this.unregisterReceiver(glassReceiver);
            if (glass != null) glass.clear();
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
            if (!visible) {
                dragging = false;
                offsetMoving = false;
                stopSettling();
                travel = 0f;
                mainHandler.removeCallbacks(publish);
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
                renderAndAck(false);
                // Rebind/resume can happen without receiving any launcher offset.
                scheduleSettled(80);
            }
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            preferHardware = Build.VERSION.SDK_INT >= 33;
            runtimeShaderFailed = false;
            reloadMedia();
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            if (mediaPlayer == null) {
                renderAndAck(false);
                if (visible) scheduleSettled(80);
            }
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            releasePlayer();
            if (visible) acknowledge(false, false);
            super.onSurfaceDestroyed(holder);
        }

        private float downX, downY;
        private boolean dragging;
        private long lastFrame, lastSignal;

        private void stopSettling() {
            if (settle != null) {
                settle.removeAllListeners();
                settle.removeAllUpdateListeners();
                settle.cancel();
                settle = null;
            }
        }

        private void scheduleSettled(long delay) {
            mainHandler.removeCallbacks(publish);
            mainHandler.postDelayed(publish, delay);
        }

        private void signalSwipe(boolean moving) {
            if (isPreview() || !visible) return;
            Intent frame = new Intent(ACTION_WALLPAPER_OFFSET);
            frame.setPackage(WallpaperRotator.WIDGETS_PACKAGE);
            frame.putExtra("travel", travel).putExtra("dragging", moving);
            frame.putExtra(EXTRA_X_OFFSET, lastOffset).putExtra(EXTRA_Y_OFFSET, 0.5f);
            if (offsetStep > 0f && offsetStep <= 1f) {
                int count = SwipePosition.count(offsetStep);
                int page = SwipePosition.page(lastOffset, offsetStep);
                frame.putExtra("page", page).putExtra("count", count);
            }
            sendBroadcast(frame, SYNC);
        }

        @Override
        public void onTouchEvent(MotionEvent event) {
            if (isPreview() || mediaPlayer != null || !visible) return;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    stopSettling();
                    dragging = false;
                    offsetsDuringTouch = false;
                    downX = event.getX(); downY = event.getY();
                    lastFrame = 0;
                    scheduleSettled(350);
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - downX;
                    if (!dragging && (Math.abs(dx) < 24 || Math.abs(dx) < Math.abs(event.getY() - downY))) return;
                    dragging = true;
                    // Prefer the launcher's exact animated offsets; touch is a backup
                    // for launchers that keep their wallpaper centered at a constant offset.
                    if (!offsetsDuringTouch) {
                        int width = glass != null && glass.hasPanels() ? glass.screenWidth()
                                : getSurfaceHolder().getSurfaceFrame().width();
                        travel = SwipePosition.clamp(dx / Math.max(1, width));
                        if (event.getEventTime() - lastFrame >= 16) {
                            lastFrame = event.getEventTime();
                            if (glass != null && glass.hasPanels()) renderAndAck(false);
                        }
                    }
                    if (event.getEventTime() - lastSignal >= 40) {
                        lastSignal = event.getEventTime();
                        signalSwipe(true);
                    }
                    // Recover even if the launcher does not deliver an UP/CANCEL.
                    scheduleSettled(350);
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    boolean wasDragging = dragging;
                    dragging = false;
                    if (!wasDragging || offsetsDuringTouch || offsetMoving) {
                        scheduleSettled(120);
                        return;
                    }
                    float target = event.getActionMasked() == MotionEvent.ACTION_CANCEL || Math.abs(travel) < 0.25f
                            ? 0f : Math.signum(travel);
                    if (glass != null && (glass.page() + (int)(-target) < 1 || glass.page() + (int)(-target) > glass.count())) target = 0f;
                    mainHandler.removeCallbacks(publish);
                    stopSettling();
                    settle = ValueAnimator.ofFloat(travel, target);
                    settle.setDuration(140);
                    settle.setInterpolator(new DecelerateInterpolator());
                    settle.addUpdateListener(anim -> {
                        travel = (float) anim.getAnimatedValue();
                        if (glass != null && glass.hasPanels()) renderAndAck(false);
                    });
                    settle.addListener(new android.animation.AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(android.animation.Animator animator) {
                            settle = null;
                            scheduleSettled(30);
                        }
                    });
                    settle.start();
                    break;
            }
        }

        @Override
        public void onOffsetsChanged(float xOffset, float yOffset, float xOffsetStep,
                float yOffsetStep, int xPixelOffset, int yPixelOffset) {
            // Some launchers repeatedly report the same offset. A duplicate callback
            // is not a swipe and must not freeze accessibility scanning.
            if (!Float.isFinite(xOffset) || !visible || isPreview() || mediaPlayer != null) return;
            boolean first = !haveOffset;
            boolean changed = !first && SwipePosition.changed(lastOffset, xOffset);
            if (first) {
                haveOffset = true;
                anchorOffset = xOffset;
            }
            lastOffset = xOffset;
            if (Float.isFinite(xOffsetStep) && xOffsetStep > 0f && xOffsetStep <= 1f) offsetStep = xOffsetStep;
            if (!changed || offsetStep <= 0f) {
                if (first && !dragging && !offsetMoving && settle == null) scheduleSettled(100);
                return;
            }
            offsetMoving = true;
            offsetsDuringTouch = dragging || offsetsDuringTouch;
            stopSettling();
            travel = SwipePosition.travel(anchorOffset, xOffset, offsetStep);
            if (glass != null && glass.hasPanels()) renderAndAck(false);
            signalSwipe(true);
            scheduleSettled(120);
        }

        private final Runnable publish = () -> {
            if (isPreview() || !visible) return;
            dragging = false;
            offsetMoving = false;
            offsetsDuringTouch = false;
            // Keep the final travel until the widgets confirm their new page/bounds,
            // so the panel does not jump back halfway through the launcher animation.
            signalSwipe(false);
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
                acknowledge(false, false);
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
                    renderAndAck(false);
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

        private void acknowledge(boolean ready, boolean force) {
            if (glass == null || glass.sequence() < 0 || !visible) return;
            if (!force && lastAck == glass.sequence() && lastReady == ready) return;
            Intent reply = new Intent("com.tarek.tunedwallpaper.GLASS_READY")
                    .setPackage(WallpaperRotator.WIDGETS_PACKAGE);
            reply.putExtra("protocol", 2).putExtra("sequence", glass.sequence()).putExtra("ready", ready);
            reply.putExtra("ready_styles", ready ? glass.styles() : new int[0]);
            sendBroadcast(reply, SYNC);
            lastAck = glass.sequence(); lastReady = ready;
        }

        private void renderAndAck(boolean force) {
            boolean ready = mediaPlayer == null && WallpaperPrefs.getMediaMode(TunedLiveWallpaperService.this) != WallpaperPrefs.MODE_VIDEO && drawFrame();
            acknowledge(ready, force);
        }

        private void drawPhoto(Canvas canvas) {
            canvas.drawColor(0xFF0D0D14);
            if (wallpaper == null || wallpaper.isRecycled()) return;
            float cw = canvas.getWidth(), ch = canvas.getHeight();
            float scale = Math.max(cw / wallpaper.getWidth(), ch / wallpaper.getHeight());
            Matrix matrix = new Matrix();
            matrix.setScale(scale, scale);
            matrix.postTranslate((cw-wallpaper.getWidth()*scale)/2f, (ch-wallpaper.getHeight()*scale)/2f);
            canvas.drawBitmap(wallpaper, matrix, photoPaint);
        }

        /** Return true only after the hardware glass frame was posted successfully. */
        private boolean drawFrame() {
            SurfaceHolder holder = getSurfaceHolder();
            if (holder == null || !holder.getSurface().isValid()) return false;
            Canvas canvas = null;
            boolean ready = false;
            try {
                boolean optical = glass != null && glass.hasPanels() && wallpaper != null && !wallpaper.isRecycled();
                if (preferHardware) {
                    try { canvas = holder.lockHardwareCanvas(); }
                    catch (Exception e) {
                        preferHardware = false;
                        Log.w("TunedLiveGlass", "Hardware canvas unavailable; using canvas glass", e);
                    }
                }
                if (canvas == null) canvas = holder.lockCanvas();
                if (canvas == null) return false;
                drawPhoto(canvas);
                if (optical) {
                    float density = getResources().getDisplayMetrics().density;
                    if (canvas.isHardwareAccelerated() && !runtimeShaderFailed) {
                        try {
                            glass.draw(canvas, wallpaper, travel, density);
                            ready = true;
                        } catch (Exception e) {
                            runtimeShaderFailed = true;
                            Log.w("TunedLiveGlass", "Runtime shader unavailable; using canvas glass", e);
                            drawPhoto(canvas);
                        }
                    }
                    if (!ready) {
                        glass.drawFallback(canvas, wallpaper, travel, density);
                        ready = true;
                    }
                }
            } catch (Exception e) {
                Log.w("TunedLiveGlass", "Wallpaper frame unavailable", e);
                ready = false;
            } finally {
                if (canvas != null) {
                    try { holder.unlockCanvasAndPost(canvas); }
                    catch (Exception e) { ready = false; }
                }
            }
            return ready;
        }
    }
}
