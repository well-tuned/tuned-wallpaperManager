package com.tarek.tunedwallpaper;

import android.annotation.TargetApi;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.LinearGradient;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/**
 * A single real-time optical shader for cards and frameless digits. The glyph mask carries
 * only the alpha shape of the widget's time, not a photograph. The shader samples the
 * centered wallpaper at the panel's current on-screen position, including swipe travel.
 */
@TargetApi(33)
final class LiveGlassRenderer {
    private static final String OPTICS =
            "uniform shader photo;\n" +
            "uniform shader silhouette;\n" +
            "uniform float2 origin, extent;\n" +
            "uniform float radius, glyph, bend, blur, dispersion, tint, frost;\n" +
            "float coverage(float2 p) {\n" +
            "  if (glyph > 0.5) return float(silhouette.eval(p).a);\n" +
            "  float2 q = abs(p-origin-extent*0.5) - (extent*0.5-float2(radius));\n" +
            "  float sd = length(max(q, float2(0.0))) + min(max(q.x,q.y),0.0)-radius;\n" +
            "  return clamp(0.5-sd,0.0,1.0);\n" +
            "}\n" +
            "half4 main(float2 p) {\n" +
            "  float a = coverage(p);\n" +
            "  if (a <= 0.001) return half4(0.0);\n" +
            "  float sampleStep = clamp(min(extent.x,extent.y)*0.035, 2.0, 11.0);\n" +
            "  float l=coverage(p-float2(sampleStep,0.0)), r=coverage(p+float2(sampleStep,0.0));\n" +
            "  float t=coverage(p-float2(0.0,sampleStep)), b=coverage(p+float2(0.0,sampleStep));\n" +
            "  float edge=clamp(a-min(min(l,r),min(t,b)),0.0,1.0);\n" +
            "  float2 gradient=float2(r-l,b-t);\n" +
            "  float2 n=gradient/(length(gradient)+0.001);\n" +
            "  float2 lens=(p-origin-extent*0.5)/max(extent,float2(1.0));\n" +
            "  float2 refracted=p+n*edge*bend-lens*bend*0.22;\n" +
            "  float d=max(0.5,blur);\n" +
            "  float3 c=float3(photo.eval(refracted).rgb)*0.40;\n" +
            "  c+=float3(photo.eval(refracted+float2(d,0.0)).rgb)*0.15;\n" +
            "  c+=float3(photo.eval(refracted-float2(d,0.0)).rgb)*0.15;\n" +
            "  c+=float3(photo.eval(refracted+float2(0.0,d)).rgb)*0.15;\n" +
            "  c+=float3(photo.eval(refracted-float2(0.0,d)).rgb)*0.15;\n" +
            "  float2 ca=n*edge*dispersion;\n" +
            "  c.r=mix(c.r,float(photo.eval(refracted+ca).r),0.35);\n" +
            "  c.b=mix(c.b,float(photo.eval(refracted-ca).b),0.35);\n" +
            "  float light=clamp(dot(n,float2(0.54,0.84)),0.0,1.0);\n" +
            "  float dark=clamp(-dot(n,float2(0.54,0.84)),0.0,1.0);\n" +
            "  c=mix(c,float3(0.92,0.95,1.0),clamp(tint+frost*0.075,0.0,0.65));\n" +
            "  c=mix(c,float3(1.0),clamp(edge*(0.18+0.42*light),0.0,0.75));\n" +
            "  c*=1.0-0.16*dark*edge;\n" +
            "  return half4(half3(clamp(c,0.0,1.0)*a),half(a));\n" +
            "}";

    private static final class Panel {
        int page, style, left, top, right, bottom, radius;
        Bitmap mask;
    }
    private final List<Panel> panels = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private RuntimeShader shader;
    private int page = 1, count = 1, screenWidth = 1, screenHeight = 1;
    private float blur, bend, dispersion, tint, frost;
    private long sequence = -1;

    long sequence() { return sequence; }
    boolean hasPanels() { return !panels.isEmpty(); }
    int page() { return page; }
    int count() { return count; }
    int screenWidth() { return screenWidth; }

    int[] styles() {
        int[] ids = new int[panels.size()];
        for (int i=0;i<ids.length;i++) ids[i]=panels.get(i).style;
        return ids;
    }

    void clear() {
        panels.clear();
    }

    void configure(Intent intent, int fallbackWidth, int fallbackHeight) {
        clear();
        sequence = intent.getLongExtra("sequence", -1);
        page = intent.getIntExtra("page", 1);
        count = Math.max(1, intent.getIntExtra("count", 1));
        screenWidth = Math.max(1, intent.getIntExtra("screen_width", fallbackWidth));
        screenHeight = Math.max(1, intent.getIntExtra("screen_height", fallbackHeight));
        blur = Math.max(0, Math.min(40, intent.getIntExtra("blur", 8)));
        bend = Math.max(0, Math.min(100, intent.getIntExtra("bend", 60))) * 0.28f;
        dispersion = Math.max(0, Math.min(100, intent.getIntExtra("dispersion", 0))) * 0.09f;
        tint = Math.max(0, Math.min(100, intent.getIntExtra("tint", 0))) * 0.005f;
        frost = intent.getBooleanExtra("frost", false) ? 1f : 0f;
        int[] data = intent.getIntArrayExtra("panels");
        int[] ids = intent.getIntArrayExtra("panel_styles");
        Bundle masks = intent.getBundleExtra("glyph_masks");
        if (data == null || data.length % 6 != 0) return;
        for (int i = 0; i < data.length && panels.size() < 24; i += 6) {
            Panel p = new Panel();
            p.page=data[i]; p.left=data[i+1]; p.top=data[i+2]; p.right=data[i+3]; p.bottom=data[i+4]; p.radius=data[i+5];
            p.style=ids != null && i/6 < ids.length ? ids[i/6] : -1;
            if (p.right <= p.left || p.bottom <= p.top || p.left < -screenWidth || p.right > screenWidth * 2
                    || p.top < 0 || p.bottom > screenHeight * 2) continue;
            if (p.radius < 0) {
                if (masks == null) continue;
                byte[] bytes = masks.getByteArray("mask_" + (-p.radius));
                if (bytes == null || bytes.length > 128000) continue;
                BitmapFactory.Options probe = new BitmapFactory.Options();
                probe.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes,0,bytes.length,probe);
                if (probe.outWidth <= 0 || probe.outHeight <= 0 || probe.outWidth > 1024 || probe.outHeight > 1024) continue;
                p.mask=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                if (p.mask == null) continue;
            }
            panels.add(p);
        }
    }

    void draw(Canvas canvas, Bitmap wallpaper, float travel, float density) {
        if (!hasPanels() || wallpaper == null || wallpaper.isRecycled()) return;
        if (!canvas.isHardwareAccelerated()) throw new IllegalStateException("Live glass requires a hardware Canvas");
        if (shader == null) shader = new RuntimeShader(OPTICS);
        float cw=canvas.getWidth(), ch=canvas.getHeight();
        float scale = Math.max(cw/wallpaper.getWidth(), ch/wallpaper.getHeight());
        Matrix photoMatrix = new Matrix();
        photoMatrix.setScale(scale,scale);
        photoMatrix.postTranslate((cw-wallpaper.getWidth()*scale)/2f,(ch-wallpaper.getHeight()*scale)/2f);
        BitmapShader photo = new BitmapShader(wallpaper,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        photo.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        photo.setLocalMatrix(photoMatrix);
        shader.setInputShader("photo",photo);
        shader.setFloatUniform("blur",blur*density*0.7f);
        shader.setFloatUniform("bend",bend*density);
        shader.setFloatUniform("dispersion",dispersion*density);
        shader.setFloatUniform("tint",tint);
        shader.setFloatUniform("frost",frost);
        float sx=cw/screenWidth, sy=ch/screenHeight;
        for (Panel p : panels) {
            float x=p.left*sx+(p.page-page+travel)*cw, y=p.top*sy;
            float w=(p.right-p.left)*sx, h=(p.bottom-p.top)*sy;
            if (w<=0 || h<=0 || x+w<=0 || x>=cw || y+h<=0 || y>=ch) continue;
            shader.setFloatUniform("origin",x,y);
            shader.setFloatUniform("extent",w,h);
            shader.setFloatUniform("radius",p.radius>=50 ? Math.min(w,h)/2f : Math.min(21*density,Math.min(w,h)/2f));
            shader.setFloatUniform("glyph",p.mask==null?0f:1f);
            if (p.mask != null) {
                BitmapShader shape = new BitmapShader(p.mask, Shader.TileMode.DECAL,Shader.TileMode.DECAL);
                shape.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                float fit=Math.min(w/p.mask.getWidth(),h/p.mask.getHeight());
                Matrix fitMatrix=new Matrix();
                fitMatrix.setScale(fit,fit);
                fitMatrix.postTranslate(x+(w-p.mask.getWidth()*fit)/2f,y+(h-p.mask.getHeight()*fit)/2f);
                shape.setLocalMatrix(fitMatrix);
                shader.setInputShader("silhouette",shape);
            } else shader.setInputShader("silhouette",photo);
            paint.setShader(shader);
            canvas.drawRect(x,y,x+w,y+h,paint);
        }
        paint.setShader(null);
    }
    /**
     * Canvas-compatible optical fallback. If AGSL is unavailable, sample the same live
     * wallpaper with a mild lens magnification and real glyph alpha, on every swipe frame.
     * Unlike a cached widget screenshot, the sample follows the current panel position.
     */
    void drawFallback(Canvas canvas, Bitmap wallpaper, float travel, float density) {
        if (!hasPanels() || wallpaper == null || wallpaper.isRecycled()) return;
        float cw=canvas.getWidth(), ch=canvas.getHeight();
        float scale=Math.max(cw/wallpaper.getWidth(), ch/wallpaper.getHeight());
        float sx=cw/screenWidth, sy=ch/screenHeight;
        Paint lensPaint=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Paint overlay=new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint maskPaint=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        BitmapShader photo=new BitmapShader(wallpaper, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix matrix=new Matrix();
        for (Panel p : panels) {
            float x=p.left*sx+(p.page-page+travel)*cw, y=p.top*sy;
            float w=(p.right-p.left)*sx, h=(p.bottom-p.top)*sy;
            if (w<=0 || h<=0 || x+w<=0 || x>=cw || y+h<=0 || y>=ch) continue;
            RectF rect=new RectF(x,y,x+w,y+h);
            matrix.setScale(scale,scale);
            matrix.postTranslate((cw-wallpaper.getWidth()*scale)/2f,(ch-wallpaper.getHeight()*scale)/2f);
            float zoom=1f+Math.min(0.14f,bend*0.004f);
            matrix.postScale(zoom,zoom,rect.centerX(),rect.centerY());
            photo.setLocalMatrix(matrix);
            lensPaint.setShader(photo);

            int wash=Math.round(255f*Math.min(0.55f,tint+frost*0.12f+blur*0.002f));
            int light=(Math.min(160,wash+28)<<24)|0xFFFFFF;
            int shade=(Math.max(0,wash/3)<<24)|0xE6F0FF;
            overlay.setStyle(Paint.Style.FILL);
            overlay.setShader(new LinearGradient(x,y,x+w,y+h,light,shade,Shader.TileMode.CLAMP));

            if (p.mask == null) {
                float radius=p.radius>=50 ? Math.min(w,h)/2f : Math.min(21*density,Math.min(w,h)/2f);
                canvas.drawRoundRect(rect,radius,radius,lensPaint);
                canvas.drawRoundRect(rect,radius,radius,overlay);
                overlay.setStyle(Paint.Style.STROKE);
                overlay.setStrokeWidth(Math.max(1f,density));
                overlay.setShader(new LinearGradient(x,y,x+w,y+h,0xAFFFFFFF,0x30000000,Shader.TileMode.CLAMP));
                RectF border=new RectF(rect);
                border.inset(density/2f,density/2f);
                canvas.drawRoundRect(border,Math.max(0,radius-density/2f),Math.max(0,radius-density/2f),overlay);
            } else {
                float fit=Math.min(w/p.mask.getWidth(),h/p.mask.getHeight());
                float mw=p.mask.getWidth()*fit, mh=p.mask.getHeight()*fit;
                RectF digits=new RectF(rect.centerX()-mw/2f,rect.centerY()-mh/2f,
                        rect.centerX()+mw/2f,rect.centerY()+mh/2f);
                int save=canvas.saveLayer(digits,null);
                canvas.drawRect(digits,lensPaint);
                canvas.drawRect(digits,overlay);
                // DST_IN clips both the sampled image and its highlight to the digits.
                canvas.drawBitmap(p.mask,null,digits,maskPaint);
                canvas.restoreToCount(save);
            }
        }
    }

}
