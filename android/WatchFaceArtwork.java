package org.gowatch.recovery;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

final class WatchFaceArtwork {
    private static final String[] LEGACY_PACKAGES = {
            "com.jrdcom.wearable.smartband2", "org.gowatch.compat.preview"
    };
    static final int CODEX = 1001;
    static final int CODEX_2 = 1002;
    static final int NEO = 1003;
    static final int GHOST_LINK = 1004;
    static final int CODEX_F91W = 1005;
    static final int GREAT_WAVE = 1006;
    private static final String[] DIVA_DESIGNS = {"THE GREAT WAVE", "MONA LISA", "STARY NIGHTS",
            "THE 3RD OF MAY", "THE BIRTH OF ADAM", "THE KISS", "THE SCHOOL OF ATHENS"};
    private static final int MODERN_ART = 1100, CHRONOGRAPH_ART = 1200;
    private static final int MODERN_F1 = MODERN_ART + 1;
    private static final int ALICE_ART = 1300;
    private static final int MUSIC_ART = 1400;
    private static final String[] MUSIC_DESIGNS = {"JAZZ", "METAL HORNS", "MIC", "VYNIL", "BOWIE", "CHELO", "SAX"};
    private static final int PAINT_ART = 1600;
    private static final String[] PAINT_DESIGNS = {"PAINT 1", "PAINT 2", "PAINT 3"};
    private static final int ABYSS_ART = 1700;
    private static final String[] ABYSS_DESIGNS = {"ABYSS 1", "ABYSS 2", "ABYSS 3"};
    private static final int[] CLASSIC_LUME = {0xffffffff, 0xfffff04e, 0xff90ffff, 0xff87c7fd};
    private static final int[] CLASSIC_NUMERALS = {0xffffffff, 0xfffff04e, 0xff42cdcd, 0xff268ae0};
    private static final String[] ALICE_DESIGNS = {"G-MAN", "THE MAD HATTER", "THE WHITE RABBIT"};
    private static final String[] MODERN_DESIGNS = {"CITROEN DS 19", "F1", "KAWASAKI 440 LT",
            "LAMBRETTA LI 150", "SUZUKI SAMURAI", "VESPA PX 150"};
    // Keep retired slots empty so existing artwork IDs retain their meaning.
    private static final String[] CHRONOGRAPH_DESIGNS = {"BRASS", null, null, null, "MONZA", null,
            "SUNFLOWER", "VORTEX", "FLAG", "LE MANS"};
    private static final int[] DIGITAL_COLORS = {0xffffffff, 0xfffff04e, 0xff8fffff, 0xff87c7fd};
    private static final int[] FACE_IDS = {0, 3, 1, 7, 2, 4};
    private static final int[][] BACKGROUNDS = {
        {22, 23, 24, 25, 7, 10, 12, 19},
        {1, 2, 3, 5, 6, 8, 9, 11, 12, 15, 16, 17, 18, 19, 24, 25, 26},
        {1, 2, 3, 5, 6, 8, 9, 11, 12, 15, 16, 18, 19, 24, 26},
        {27, 28, 29, 30, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 17, 18, 19, 24, 26},
        {1, 2, 3, 4, 5, 6, 8, 9, 11, 12, 15, 16, 18, 19, 24, 26},
        {13, 14, 20, 21, 22, 23, 26},
    };
    private static final int[] STYLES = {4, 4, 4, 3, 4, 2};
    private static final String[] NAMES = {"Mood", "Classic", "Modern", "Diva", "Digital", "Chronograph"};
    private static final int[] STANDARD_COLORS = {0xff79159e, 0xff000000, 0xff000000, 0xffff578b, 0xff000000, 0xff27cdf2};

    static int layout(int id) {
        for (int index = 0; index < FACE_IDS.length; index++)
            if (FACE_IDS[index] == id) return index;
        return -1;
    }

    static int styles(int id) { return STYLES[layout(id)]; }
    static boolean digital(int id) { return layout(id) == 4; }
    static boolean diva(int id) { return layout(id) == 3; }

    static int[] analogDesigns(int id) {
        switch (layout(id)) {
            case 1: return java.util.stream.IntStream.concat(
                    java.util.Arrays.stream(designRange(ABYSS_ART, ABYSS_DESIGNS.length)),
                    java.util.Arrays.stream(designRange(PAINT_ART, PAINT_DESIGNS.length))).toArray();
            case 2: return java.util.stream.Stream.of(
                    designRange(MUSIC_ART, MUSIC_DESIGNS.length),
                    designRange(PAINT_ART, PAINT_DESIGNS.length),
                    designRange(MODERN_ART, MODERN_DESIGNS.length))
                    .flatMapToInt(java.util.Arrays::stream).toArray();
            case 3: return java.util.stream.Stream.of(
                    designRange(GREAT_WAVE, DIVA_DESIGNS.length),
                    designRange(PAINT_ART, PAINT_DESIGNS.length),
                    designRange(MODERN_ART, MODERN_DESIGNS.length),
                    designRange(ALICE_ART, ALICE_DESIGNS.length))
                    .flatMapToInt(java.util.Arrays::stream).filter(artwork -> artwork != MODERN_F1).toArray();
            case 5: return java.util.Arrays.stream(designRange(CHRONOGRAPH_ART, CHRONOGRAPH_DESIGNS.length))
                    .filter(WatchFaceArtwork::isChronographDesign).toArray();
            default: return new int[0];
        }
    }

    private static int[] designRange(int first, int count) {
        int[] designs = new int[count];
        for (int i = 0; i < count; i++) designs[i] = first + i;
        return designs;
    }

    static String analogDesignName(int artwork) {
        if (isDivaDesign(artwork)) return DIVA_DESIGNS[artwork - GREAT_WAVE];
        if (isModernDesign(artwork)) return MODERN_DESIGNS[artwork - MODERN_ART];
        if (isAliceDesign(artwork)) return ALICE_DESIGNS[artwork - ALICE_ART];
        if (isMusicDesign(artwork)) return MUSIC_DESIGNS[artwork - MUSIC_ART];
        if (isPaintDesign(artwork)) return PAINT_DESIGNS[artwork - PAINT_ART];
        if (isAbyssDesign(artwork)) return ABYSS_DESIGNS[artwork - ABYSS_ART];
        return CHRONOGRAPH_DESIGNS[artwork - CHRONOGRAPH_ART];
    }

    private static boolean isModernDesign(int artwork) {
        return artwork >= MODERN_ART && artwork < MODERN_ART + MODERN_DESIGNS.length;
    }

    private static boolean isChronographDesign(int artwork) {
        int index = artwork - CHRONOGRAPH_ART;
        return index >= 0 && index < CHRONOGRAPH_DESIGNS.length && CHRONOGRAPH_DESIGNS[index] != null;
    }

    private static boolean isDivaDesign(int artwork) {
        return artwork >= GREAT_WAVE && artwork < GREAT_WAVE + DIVA_DESIGNS.length;
    }

    private static boolean isAliceDesign(int artwork) {
        return artwork >= ALICE_ART && artwork < ALICE_ART + ALICE_DESIGNS.length;
    }

    private static boolean isMusicDesign(int artwork) {
        return artwork >= MUSIC_ART && artwork < MUSIC_ART + MUSIC_DESIGNS.length;
    }

    private static boolean isPaintDesign(int artwork) {
        return artwork >= PAINT_ART && artwork < PAINT_ART + PAINT_DESIGNS.length;
    }

    private static boolean isAbyssDesign(int artwork) {
        return artwork >= ABYSS_ART && artwork < ABYSS_ART + ABYSS_DESIGNS.length;
    }
    static boolean mood(int id) { return layout(id) == 0; }
    static String name(int id) { return NAMES[layout(id)]; }
    static int standardColor(int id) { return STANDARD_COLORS[layout(id)]; }

    static android.graphics.drawable.Drawable catalogPreview(Resources source, int id) {
        return legacyDrawable(source, "watchface_type_" + layout(id));
    }

    private static android.graphics.drawable.Drawable legacyDrawable(Resources source, String name) {
        if (source == null) return null;
        for (String packageName : LEGACY_PACKAGES) {
            int resource = source.getIdentifier(name, "drawable", packageName);
            if (resource != 0) return source.getDrawable(resource, null);
        }
        return null;
    }

    static Resources originals(Context context) {
        for (String packageName : LEGACY_PACKAGES) {
            try {
                return context.getPackageManager().getResourcesForApplication(packageName);
            } catch (PackageManager.NameNotFoundException unavailable) {
                // Try the next locally installed edition.
            }
        }
        return null;
    }

    static int[] backgrounds(int id) { return BACKGROUNDS[layout(id)]; }

    static int[] allBackgrounds(Context context, Resources originals) {
        if (originals == null && context.getResources().getIdentifier(
                "original_wallpaper1", "drawable", context.getPackageName()) == 0) return new int[0];
        int[] backgrounds = new int[30];
        for (int i = 0; i < backgrounds.length; i++) backgrounds[i] = i + 1;
        return backgrounds;
    }

    static int presetIndex(int id, int artwork) {
        int[] presets = backgrounds(id);
        for (int i = 0; i < presets.length; i++) if (presets[i] == artwork) return i;
        return -1;
    }

    static Bitmap background(Context context, int artwork) {
        if (artwork < 1 || artwork > 30) return null;
        Resources resources = context.getResources();
        int resource = resources.getIdentifier("original_wallpaper" + artwork, "drawable", context.getPackageName());
        if (resource != 0) return BitmapFactory.decodeResource(resources, resource);
        Resources legacy = originals(context);
        if (legacy == null) return null;
        try (java.io.InputStream stream = legacy.getAssets().open("watchface/wallpaper" + artwork + "_240.png")) {
            return BitmapFactory.decodeStream(stream);
        } catch (java.io.IOException unavailable) {
            return null;
        }
    }

    static boolean isOriginalDesign(int artwork) {
        return artwork == CODEX || artwork == CODEX_2 || artwork == NEO || artwork == GHOST_LINK
                || artwork == CODEX_F91W || isDivaDesign(artwork) || isModernDesign(artwork)
                || isChronographDesign(artwork) || isAliceDesign(artwork) || isMusicDesign(artwork)
                || isPaintDesign(artwork) || isAbyssDesign(artwork);
    }

    private static Bitmap galleryArtwork(Resources resources, String packageName, int artwork) {
        String prefix = isPaintDesign(artwork) ? "paint_" : isMusicDesign(artwork) ? "music_"
                : isModernDesign(artwork) ? "modern_" : isAliceDesign(artwork) ? "alice_" : "chrono_";
        String name = prefix + analogDesignName(artwork).toLowerCase(java.util.Locale.ROOT)
                .replace(' ', '_').replace('-', '_');
        int resource = resources.getIdentifier(name, "drawable", packageName);
        return resource == 0 ? null : BitmapFactory.decodeResource(resources, resource);
    }

    static Bitmap originalDesign(Resources resources, String packageName, int style, int artwork) {
        if (artwork == NEO) return neo(style);
        if (artwork == GHOST_LINK) return ghostLink(resources, packageName, style);
        if (artwork == CODEX_F91W) return codexF91w(resources, packageName, style);
        if (isDivaDesign(artwork)) return divaArtwork(resources, packageName, style, artwork);
        if (isAbyssDesign(artwork)) return abyssArtwork(resources, packageName, style, artwork);
        if (isModernDesign(artwork) || isChronographDesign(artwork) || isAliceDesign(artwork)
                || isMusicDesign(artwork) || isPaintDesign(artwork))
            return galleryArtwork(resources, packageName, artwork);
        Bitmap bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(android.graphics.Color.BLACK);
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        int accent = DIGITAL_COLORS[style];
        ink.setColor(accent);
        ink.setStrokeWidth(2);
        boolean second = artwork == CODEX_2;
        for (int x : new int[]{24, 216}) {
            int inward = x < 120 ? 1 : -1;
            canvas.drawLine(x, 83, x + inward * 10, 83, ink);
            canvas.drawLine(x, 83, x, 89, ink);
            canvas.drawLine(x, 157, x + inward * 10, 157, ink);
            canvas.drawLine(x, 157, x, 151, ink);
        }
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD));
        ink.setTextSize(22);
        canvas.drawText(second ? "CODEX.EXE" : "> CODEX_", 120, second ? 50 : 52, ink);
        if (second) {
            ink.setStrokeWidth(1);
            for (int x : new int[]{24, 216}) {
                int inward = x < 120 ? 1 : -1;
                canvas.drawLine(x, 98, x, 142, ink);
                for (int y = 103; y <= 137; y += 6)
                    canvas.drawLine(x, y, x + inward * (y == 121 ? 5 : 2), y, ink);
            }
            canvas.drawLine(79, 54, 161, 54, ink);
        }
        ink.setTextSize(10);
        canvas.drawText("FROM CODEX WITH LOVE", 120, 161, ink);
        android.graphics.Path fox = new android.graphics.Path();
        fox.moveTo(111, 186);
        fox.lineTo(120, 190);
        fox.lineTo(129, 186);
        fox.lineTo(127, 194);
        fox.lineTo(120, 200);
        fox.lineTo(113, 194);
        fox.close();
        canvas.drawPath(fox, ink);
        ink.setColor(android.graphics.Color.BLACK);
        ink.setStrokeWidth(1);
        canvas.drawLine(111, 187, 118, 193, ink);
        canvas.drawLine(129, 187, 122, 193, ink);
        canvas.drawLine(118, 193, 120, 198, ink);
        canvas.drawLine(122, 193, 120, 198, ink);
        return bitmap;
    }

    private static Bitmap abyssArtwork(Resources resources, String packageName, int style, int design) {
        int resource = resources.getIdentifier("abyss_" + (design - ABYSS_ART + 1), "drawable", packageName);
        if (resource == 0) return null;
        Bitmap source = BitmapFactory.decodeResource(resources, resource);
        if (source == null) return null;
        if (style == 0) return fitAt105Percent(source);
        Bitmap tinted = source.copy(Bitmap.Config.ARGB_8888, true);
        source.recycle();
        for (int y = 0; y < 240; y++) {
            for (int x = 0; x < 240; x++) {
                int dx = x - 120, dy = y - 120;
                int radius = dx * dx + dy * dy;
                if (radius < 68 * 68 || radius > 117 * 117) continue;
                int pixel = tinted.getPixel(x, y);
                int r = android.graphics.Color.red(pixel), g = android.graphics.Color.green(pixel);
                int b = android.graphics.Color.blue(pixel);
                int light = Math.max(r, Math.max(g, b));
                int dark = Math.min(r, Math.min(g, b));
                if (dark < 205 || light - dark > 24) continue;
                int accent = radius >= 99 * 99 ? CLASSIC_NUMERALS[style] : CLASSIC_LUME[style];
                tinted.setPixel(x, y, android.graphics.Color.argb(android.graphics.Color.alpha(pixel),
                        android.graphics.Color.red(accent) * light / 255,
                        android.graphics.Color.green(accent) * light / 255,
                        android.graphics.Color.blue(accent) * light / 255));
            }
        }
        return fitAt105Percent(tinted);
    }

    private static Bitmap divaArtwork(Resources resources, String packageName, int style, int design) {
        String resourceName = design == GREAT_WAVE ? "great_wave"
                : analogDesignName(design).toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        int asset = resources.getIdentifier(resourceName, "drawable", packageName);
        Bitmap source = BitmapFactory.decodeResource(resources, asset);
        Bitmap artwork = source.copy(Bitmap.Config.ARGB_8888, true);
        source.recycle();
        int accent = new int[]{0xffffffff, 0xffe6ff41, 0xff90ffff}[style];
        for (int y = 0; y < artwork.getHeight(); y++) {
            for (int x = 0; x < artwork.getWidth(); x++) {
                int dx = x - 120;
                int dy = y - 120;
                int radius = dx * dx + dy * dy;
                boolean outerTrack = radius >= 104 * 104 && radius <= 117 * 117;
                boolean numerals = (x >= 104 && x <= 136 && y >= 13 && y <= 36)
                        || (y >= 109 && y <= 135 && (x >= 11 && x <= 34 || x >= 207 && x <= 232));
                boolean markers = (x >= 20 && x <= 51 || x >= 187 && x <= 220)
                        && (y >= 58 && y <= 81 || y >= 155 && y <= 182)
                        || y >= 25 && y <= 55 && (x >= 54 && x <= 85 || x >= 154 && x <= 185);
                if (!outerTrack && !numerals && !markers) continue;
                int pixel = artwork.getPixel(x, y);
                int red = android.graphics.Color.red(pixel);
                int green = android.graphics.Color.green(pixel);
                int blue = android.graphics.Color.blue(pixel);
                int light = Math.max(red, Math.max(green, blue));
                int dark = Math.min(red, Math.min(green, blue));
                if (dark < 158 || light - dark > 25) continue;
                artwork.setPixel(x, y, android.graphics.Color.argb(android.graphics.Color.alpha(pixel),
                        android.graphics.Color.red(accent) * light / 255,
                        android.graphics.Color.green(accent) * light / 255,
                        android.graphics.Color.blue(accent) * light / 255));
            }
        }
        return fitAt105Percent(artwork);
    }

    private static Bitmap fitAt105Percent(Bitmap artwork) {
        Bitmap fitted = Bitmap.createBitmap(240, 240, Bitmap.Config.RGB_565);
        android.graphics.BitmapShader shader = new android.graphics.BitmapShader(artwork,
                android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
        android.graphics.Matrix transform = new android.graphics.Matrix();
        transform.setScale(1.05f, 1.05f, 120, 120);
        shader.setLocalMatrix(transform);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setShader(shader);
        new Canvas(fitted).drawPaint(paint);
        artwork.recycle();
        return fitted;
    }

    private static Bitmap codexF91w(Resources resources, String packageName, int style) {
        Bitmap bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(android.graphics.Color.BLACK);
        int asset = resources.getIdentifier("codex_f91w", "drawable", packageName);
        Bitmap artwork = BitmapFactory.decodeResource(resources, asset);
        if (artwork == null) return bitmap;
        int width = artwork.getWidth();
        int height = artwork.getHeight();
        int[] pixels = new int[width * height];
        artwork.getPixels(pixels, 0, width, 0, 0, width, height);
        int accent = DIGITAL_COLORS[style];
        for (int index = 0; index < pixels.length; index++) {
            int pixel = pixels[index];
            int red = android.graphics.Color.red(pixel);
            int green = android.graphics.Color.green(pixel);
            int blue = android.graphics.Color.blue(pixel);
            if (blue - red < 50 || blue - green < 16 || green - red < 20) continue;
            pixels[index] = android.graphics.Color.argb(android.graphics.Color.alpha(pixel),
                    android.graphics.Color.red(accent) * blue / 255,
                    android.graphics.Color.green(accent) * blue / 255,
                    android.graphics.Color.blue(accent) * blue / 255);
        }
        artwork.recycle();
        artwork = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(artwork, null, new Rect(-9, -9, 249, 249), paint);
        artwork.recycle();
        return bitmap;
    }


    private static Bitmap ghostLink(Resources resources, String packageName, int style) {
        Bitmap bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(bitmap);
        int accent = DIGITAL_COLORS[style];
        int red = android.graphics.Color.red(accent);
        int green = android.graphics.Color.green(accent);
        int blue = android.graphics.Color.blue(accent);
        canvas.drawColor(android.graphics.Color.rgb(red / 22, green / 22, blue / 22));

        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setColor(accent);
        ink.setTypeface(android.graphics.Typeface.MONOSPACE);
        ink.setTextSize(8);
        java.util.Random binary = new java.util.Random(2029);
        for (int y = 10; y <= 219; y += 11) {
            for (int x = 6; x <= 234; x += 9) {
                if (Math.hypot(x - 120, y - 120) > 117) continue;
                boolean behindText = x > 49 && x < 190 && (Math.abs(y - 43) < 10 || y >= 151 && y <= 181);
                ink.setAlpha(behindText ? 43 : y >= 75 && y <= 148 ? 65 : 81);
                canvas.drawText(binary.nextBoolean() ? "1" : "0", x, y, ink);
            }
        }

        int id = resources.getIdentifier("motoko_trace", "drawable", packageName);
        Bitmap trace = id == 0 ? null : BitmapFactory.decodeResource(resources, id);
        if (trace != null) {
            Paint cable = new Paint(Paint.ANTI_ALIAS_FLAG);
            cable.setColor(accent);
            cable.setAlpha(39);
            cable.setStyle(Paint.Style.STROKE);
            cable.setStrokeWidth(1.5f);
            android.graphics.Path extensions = new android.graphics.Path();
            extensions.moveTo(73, 41);
            extensions.cubicTo(79, 26, 86, 10, 94, -5);
            extensions.moveTo(189, 42);
            extensions.cubicTo(192, 26, 194, 12, 198, -4);
            canvas.drawPath(extensions, cable);
            Paint artwork = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            artwork.setColorFilter(new android.graphics.ColorMatrixColorFilter(new float[]{
                red * .0026f, 0, 0, 0, red * .065f,
                green * .0026f, 0, 0, 0, green * .065f,
                blue * .0026f, 0, 0, 0, blue * .065f,
                0, 0, 0, 1, 0
            }));
            canvas.drawBitmap(trace, null, new Rect(37, 39, 220, 222), artwork);
            trace.recycle();
        }

        ink.setColor(accent);
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTextSize(10);
        ink.setTypeface(android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD));
        canvas.drawText("GHOST IN THE SHELL", 120, 46, ink);
        canvas.drawText("WE HACKED YOUR EYES", 120, 161, ink);
        return bitmap;
    }


    private static Bitmap neo(int style) {
        Bitmap bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(android.graphics.Color.BLACK);
        Paint ink = new Paint();
        ink.setColor(DIGITAL_COLORS[style]);
        ink.setTypeface(android.graphics.Typeface.create("monospace", android.graphics.Typeface.NORMAL));
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTextSize(9);
        String symbols = "01:<>+*Ｚｱｲｳｴｵｶｷｸｹｺｻｼｽ";
        java.util.Random rain = new java.util.Random(1999);
        for (int x = 10; x <= 230; x += 11) {
            int start = 7 + rain.nextInt(11);
            int head = rain.nextInt(8);
            for (int row = 0; start + row * 11 <= 218; row++) {
                int y = start + row * 11;
                if (Math.hypot(x - 120, y - 120) > 116) continue;
                boolean behindTime = x > 24 && x < 216 && y >= 66 && y <= 153;
                boolean behindText = (x >= 101 && x <= 139 && y >= 39 && y <= 53)
                        || (x >= 48 && x <= 192 && y >= 151 && y <= 179);
                int brightness = (row % 8 == head ? 157 : 38 + rain.nextInt(62));
                ink.setAlpha(behindText ? Math.min(brightness, 32)
                        : behindTime ? Math.min(brightness, 48) : brightness);
                int symbol = rain.nextInt(symbols.length());
                canvas.drawText(symbols, symbol, symbol + 1, x, y, ink);
            }
        }
        ink.setAlpha(255);
        ink.setAntiAlias(true);
        ink.setTypeface(android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD));
        ink.setTextSize(12);
        canvas.drawText("NEO", 120, 50, ink);
        ink.setTextSize(10);
        canvas.drawText("FOLLOW THE WHITE RABBIT", 120, 161, ink);
        return bitmap;
    }

    static void clipDial(Canvas canvas, int size) {
        float half = size / 2f;
        android.graphics.Path clip = new android.graphics.Path();
        clip.addCircle(half, half, size * (119f / 240), android.graphics.Path.Direction.CW);
        canvas.clipPath(clip);
        canvas.clipRect(0, 0, size, size * (219f / 240));
    }

    static Bitmap preview(Resources source, int id, Bitmap background, int color, int style, int artworkId) {
        Bitmap bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        clipDial(canvas, 240);
        canvas.drawColor(color);
        if (mood(id)) {
            android.graphics.drawable.Drawable sample = catalogPreview(source, id);
            if (sample != null) {
                sample.setBounds(0, 0, 240, 240);
                sample.draw(canvas);
            } else {
                paint.setColor(0xfff7f7f7);
                paint.setStrokeWidth(2);
                canvas.drawLine(120, 120, 91, 73, paint);
                canvas.drawLine(120, 120, 180, 88, paint);
            }
            paint.setColor(0xfff7f7f7);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(14);
            canvas.drawText("Jun.30", 120, 194, paint);
            return bitmap;
        }
        if (background != null) canvas.drawBitmap(background, null, new Rect(0, 0, 240, 240), paint);
        int layout = layout(id);
        android.graphics.drawable.Drawable clock = legacyDrawable(source,
                "watchface_type_" + layout + "_needle" + style + "_big");
        if (diva(id) && background != null && isDivaDesign(artworkId)) {
            drawDivaArtOverlay(canvas, paint, clock, style);
            return bitmap;
        }
        if (clock != null) {
            clock.setBounds(0, 0, 240, 240);
            clock.draw(canvas);
            return bitmap;
        }
        int[] styleColors = digital(id)
                ? DIGITAL_COLORS
                : new int[]{0xfff7f7f7, 0xff65e1b8, 0xfff5ba63, 0xffe8e9ef};
        paint.setColor(styleColors[style]);
        paint.setShadowLayer(3, 0, 1, 0xff111111);
        if (layout == 4) {
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD));
            paint.setTextSize(57);
            canvas.drawText("10·08", 120, 130, paint);
        } else {
            if (layout == 5) {
                paint.setColor(0xff10151b);
                paint.clearShadowLayer();
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(4);
                canvas.drawCircle(76, 123, 19, paint);
                canvas.drawCircle(120, 179, 23, paint);
                canvas.drawLine(76, 123, 76, 109, paint);
                canvas.drawLine(120, 179, 120, 195, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(9);
                canvas.drawText("31", 76, 117, paint);
                canvas.drawText("12", 120, 168, paint);
            }
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int hour = 0; hour < 12; hour++) {
                canvas.save();
                canvas.rotate(hour * 30, 120, 120);
                paint.setStrokeWidth(hour % 3 == 0 ? 4 : 2);
                canvas.drawLine(120, 25, 120, hour % 3 == 0 ? 40 : 33, paint);
                canvas.restore();
            }
            paint.setStrokeWidth(6);
            canvas.drawLine(120, 120, 77, 90, paint);
            paint.setStrokeWidth(4);
            canvas.drawLine(120, 120, 166, 75, paint);
            canvas.drawCircle(120, 120, 5, paint);
        }
        return bitmap;
    }

    private static void drawDivaArtOverlay(Canvas canvas, Paint paint,
            android.graphics.drawable.Drawable clock, int style) {
        int accent = new int[]{0xffffffff, 0xffe6ff41, 0xff90ffff}[style];
        if (clock != null) {
            // The stock preview includes indices and a date. The painting supplies
            // the indices, and its date aperture sits higher than the stock label.
            android.graphics.Path handsOnly = new android.graphics.Path();
            handsOnly.addCircle(120, 120, 91, android.graphics.Path.Direction.CW);
            canvas.save();
            canvas.clipPath(handsOnly);
            canvas.clipOutRect(88, 161, 150, 185);
            clock.setBounds(0, 0, 240, 240);
            clock.draw(canvas);
            canvas.restore();
        } else {
            paint.setColor(accent);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(5);
            canvas.drawLine(120, 120, 90, 91, paint);
            paint.setStrokeWidth(3);
            canvas.drawLine(120, 120, 192, 78, paint);
            canvas.drawCircle(120, 120, 4, paint);
        }
        paint.setColor(accent);
        paint.setTextSize(13);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("Jun", 105, 175, paint);
        canvas.drawText("30", 132, 175, paint);
        paint.setStrokeWidth(1);
        canvas.drawLine(119, 162, 119, 176, paint);
    }
}
