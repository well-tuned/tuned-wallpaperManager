package com.tarek.tunedwallpaper;

import android.content.Intent;
import android.graphics.*;
import android.os.Build;

// Sample a fixed, low-pass filtered screen texture through moving rounded masks.
final class GlassSurface {
    private final android.content.Context context;
    GlassSurface(android.content.Context context) { this.context = context; }
    private int page, count, blur;
    private long settledAt;
    // Negative shape codes reference a reusable alpha silhouette. Positive codes
    // specify the corner radius as a percentage of the shorter side.
    private final android.util.SparseArray<BitmapShader> masks = new android.util.SparseArray<>();
    private final android.util.SparseArray<byte[]> encoded = new android.util.SparseArray<>();
    private int[] panels = new int[0];
    private Bitmap source, filtered;
    private int screenWidth, screenHeight;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float lens, refraction, dispersion;
    private Shader shader;
    private float lightX, lightY, strength, glow, width;
    private float vClockOpacity = 1f, hClockOpacity = 1f;

    void update(Intent data) {
        int reported = data.getIntExtra("page", 0);
        // HyperOS may briefly report the departing page after the animation ends.
        if (reported != page && android.os.SystemClock.uptimeMillis() - settledAt < 400) return;
        page = reported;
        count = data.getIntExtra("count", 0);
        int[] received = data.getIntArrayExtra("panels");
        panels = received == null ? new int[0] : received;
        for (int i = 5; i < panels.length; i += 6) {
            int key = panels[i];
            if (key >= 0) continue;
            byte[] bytes = data.getByteArrayExtra("mask" + key);
            if (bytes == null || java.util.Arrays.equals(encoded.get(key), bytes)) continue;
            Bitmap mask = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (mask == null) continue;
            BitmapShader shape = new BitmapShader(mask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix normalize = new Matrix();
            normalize.setScale(1f / mask.getWidth(), 1f / mask.getHeight());
            shape.setLocalMatrix(normalize);
            masks.put(key, shape);
            encoded.put(key, bytes);
        }
        int radius = data.getIntExtra("blur", 4);
        if (blur != radius) source = null;
        blur = radius;
        lens = data.getIntExtra("lens", 28) / 100f;
        refraction = data.getIntExtra("bend", 37) / 100f;
        dispersion = data.getIntExtra("dispersion", 40) / 100f;
        ColorMatrix colors = new ColorMatrix();
        colors.setSaturation(data.getIntExtra("saturation", 120) / 100f);
        float tint = data.getIntExtra("tint", 10) * (data.getBooleanExtra("frost", false) ? .005f : .0022f);
        float k = (1 - tint) * (.92f - data.getIntExtra("shade", 8) / 100f);
        float contrast = data.getIntExtra("contrast", 100) / 100f;
        float white = tint * 255 + (1 - contrast) * 128;
        k *= contrast;
        double angle = Math.toRadians(data.getIntExtra("angle", 45));
        lightX = (float) Math.cos(angle);
        lightY = (float) Math.sin(angle);
        strength = data.getIntExtra("rim", 85) / 100f;
        glow = data.getIntExtra("glow", 24) / 100f;
        width = data.getIntExtra("width", 30) / 100f;
        vClockOpacity = Math.max(0.1f, Math.min(1f, data.getIntExtra("vClockOpacity", 100) / 100f));
        hClockOpacity = Math.max(0.1f, Math.min(1f, data.getIntExtra("hClockOpacity", 100) / 100f));
        colors.postConcat(new ColorMatrix(new float[]{
                k,0,0,0,white, 0,k,0,0,white, 0,0,k,0,white, 0,0,0,1,0}));
        paint.setColorFilter(new ColorMatrixColorFilter(colors));
    }

    void finish(float dx) {
        // Swiping right from page 1 opens Google Discover (-1 feed); keep home page at 1.
        if (dx > 0 && page == 1) {
            settledAt = android.os.SystemClock.uptimeMillis();
            return;
        }
        if (canMove(dx)) page -= Math.round(dx);
        settledAt = android.os.SystemClock.uptimeMillis();
    }

    boolean canMove(float dx) {
        // Allow rightward drag from page 1 so glass slides off with the widgets into Google Discover.
        return dx > 0 ? page >= 1 : page < count;
    }

    private void prepare(Bitmap photo, Rect src, Rect screen) {
        if (source == photo && screenWidth == screen.width() && screenHeight == screen.height()) return;
        screenWidth = screen.width();
        screenHeight = screen.height();
        int step = blur == 0 ? 1 : Math.min(70, 2 + blur * 2);
        int width = Math.max(1, screenWidth / step);
        int height = Math.max(1, screenHeight / step);
        Bitmap small = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
        new Canvas(small).drawBitmap(photo, src, new Rect(0, 0, width, height), filter);
        if (blur > 0) {
            Bitmap temp = Bitmap.createScaledBitmap(small, width * 2, height * 2, true);
            android.renderscript.RenderScript rs = android.renderscript.RenderScript.create(context);
            try {
                android.renderscript.Allocation input = android.renderscript.Allocation.createFromBitmap(rs, temp);
                android.renderscript.Allocation output = android.renderscript.Allocation.createTyped(rs, input.getType());
                android.renderscript.ScriptIntrinsicBlur pass = android.renderscript.ScriptIntrinsicBlur.create(rs, android.renderscript.Element.U8_4(rs));
                pass.setRadius(Math.min(25f, 3f + blur * .6f));
                pass.setInput(input);
                pass.forEach(output);
                output.copyTo(temp);
            } finally { rs.destroy(); }
            small = temp;
        }
        filtered = small;
        BitmapShader image = new BitmapShader(filtered, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix matrix = new Matrix();
        matrix.setScale((float) screenWidth / filtered.getWidth(), (float) screenHeight / filtered.getHeight());
        image.setLocalMatrix(matrix);
        shader = image;
        if (Build.VERSION.SDK_INT >= 33) {
            RuntimeShader optics = new RuntimeShader("""
                uniform shader photo;
                uniform shader shape;
                uniform float4 box;
                uniform float4 params;
                uniform float4 light;
                uniform float spread;
                uniform float opacity;
                half4 main(float2 p) {
                    float2 v = p - box.xy;
                    float2 q = abs(v) - box.zw + params.x;
                    float2 normal = sign(v) * max(q, float2(0.0));
                    float d = params.x - length(normal) - min(max(q.x,q.y),0.0);
                    float t = 1.0 - smoothstep(0.0, max(1.0,params.y), d);
                    float2 n = normal / max(1.0,length(normal));
                    float coverage = 1.0;
                    if (params.x < 0.0) {
                        float2 uv = 0.5 + v / (2.0 * box.zw);
                        coverage = shape.eval(uv).a;
                        if (coverage < 0.001) return half4(0.0);
                        float2 stepSize = max(1.0, min(2.5, params.y * .025)) / (2.0 * box.zw);
                        float2 x = float2(stepSize.x, 0.0);
                        float2 y = float2(0.0, stepSize.y);
                        float2 grad = float2(shape.eval(uv-x).a - shape.eval(uv+x).a,
                                            shape.eval(uv-y).a - shape.eval(uv+y).a);
                        float glen = length(grad);
                        n = glen > 0.001 ? grad / glen : float2(0.0);
                        t = smoothstep(0.05, 0.85, glen);
                        d = (1.0 - t) * 10.0;
                    }
                    float2 samplePoint = p - n * t * params.z;
                    float2 fringe = n * t * params.w;
                    float highlight = max(0.0, -dot(n, light.xy));
                    float rimMask = params.x < 0.0 ? (1.0 - smoothstep(0.0, 3.0, d)) : (1.0 - smoothstep(0.0, 4.0, d));
                    float glowMask = params.x < 0.0 ? (1.0 - smoothstep(0.0, min(spread, 6.0), d)) : (1.0 - smoothstep(0.0, spread, d));
                    float shine = light.z * (0.2 + highlight * highlight) * rimMask
                                + light.w * glowMask * .5;
                    half4 color = half4(photo.eval(samplePoint-fringe).r, photo.eval(samplePoint).g,
                                 photo.eval(samplePoint+fringe).b, 1.0) + half4(shine, shine, shine, 0.0);
                    return color * (coverage * opacity);
                }
                """);
            optics.setInputShader("photo", image);
            optics.setInputShader("shape", image);
            shader = optics;
        }
        paint.setShader(shader);
        source = photo;
    }

    /**
     * Travel (in pages, positive when the previous page slides in) implied by a launcher
     * wallpaper offset, or NaN when the launcher's page grid does not match the widget pages.
     */
    float offsetTravel(float xOffset, float xOffsetStep) {
        if (page < 1 || count < 2 || !(xOffsetStep > 0f) || xOffsetStep > 1f) return Float.NaN;
        if (Math.round(1f / xOffsetStep) + 1 != count) return Float.NaN;
        return page - (xOffset / xOffsetStep + 1f);
    }

    /** Screen x of the first panel's left edge, for swipe telemetry. */
    float firstPanelX(float travel, int screenWidth) {
        if (panels == null || panels.length < 6) return Float.NaN;
        if (!canMove(travel)) travel = 0;
        return (panels[0] - page + travel) * screenWidth + panels[1];
    }

    void draw(Canvas canvas, Bitmap photo, Rect src, Rect screen, float travel) {
        if (panels == null || panels.length == 0) return;
        prepare(photo, src, screen);
        if (!canMove(travel)) travel = 0;
        for (int i = 0; i + 5 < panels.length; i += 6) {
            float x = (panels[i] - page + travel) * screen.width();
            RectF rect = this.rect;
            rect.set(panels[i+1] + x, panels[i+2], panels[i+3] + x, panels[i+4]);
            if (rect.right <= 0 || rect.left >= screen.width()) continue;
            float size = Math.min(rect.width(), rect.height());
            float radius = size * panels[i+5] / 100f;
            if (Build.VERSION.SDK_INT >= 33 && shader instanceof RuntimeShader optics) {
                if (radius < 0) {
                    BitmapShader mask = masks.get(panels[i+5]);
                    if (mask == null) continue;
                    optics.setInputShader("shape", mask);
                }
                optics.setFloatUniform("light", lightX, lightY, strength, glow);
                optics.setFloatUniform("spread", 2 + width*size*.13f);
                optics.setFloatUniform("opacity", panels[i+5] == -15 ? vClockOpacity : panels[i+5] == -14 ? hClockOpacity : 1f);
                optics.setFloatUniform("box", rect.centerX(), rect.centerY(), rect.width()/2, rect.height()/2);
                optics.setFloatUniform("params", radius, size*lens, size*refraction*.22f, size*dispersion*.035f);
            }
            if (radius < 0) canvas.drawRect(rect, paint);
            else canvas.drawRoundRect(rect, radius, radius, paint);
            if (Build.VERSION.SDK_INT >= 33) continue;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(3f);
            rim.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    new int[]{0xeeffffff,0x33ffffff,0x99e3efff}, null, Shader.TileMode.CLAMP));
            rect.inset(1.5f, 1.5f);
            canvas.drawRoundRect(rect, radius, radius, rim);
        }
    }
}
