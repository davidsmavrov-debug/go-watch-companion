package org.gowatch.recovery;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

final class WatchEmotionArtwork {
    private static final String[] THEMES = {
            "taste", "chill", "jam", "love", "scream", "jump", "crazy", "dive"
    };
    private static final int[] HUE_SHIFT = {0, -112, 19, -64, -128, 40, -180, 138};
    private static final int SIZE = 480;

    private WatchEmotionArtwork() {}

    static boolean valid(byte[] result) {
        return result.length == 5 && (result[0] & 255) < THEMES.length
                && (result[1] & 255) < 5 && (result[2] & 255) < 9
                && (result[3] & 255) < 9 && (result[4] & 255) < 9;
    }

    static Bitmap render(Context context, byte[] result) {
        if (!valid(result)) return null;
        String theme = THEMES[result[0]];
        Bitmap image = Bitmap.createBitmap(SIZE, SIZE * 219 / 240, Bitmap.Config.ARGB_8888);
        image.eraseColor(Color.TRANSPARENT);
        Bitmap overlay = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        WatchFaceArtwork.clipDial(canvas, SIZE);
        Canvas layers = new Canvas(overlay);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        draw(context, canvas, paint, "bj_go_" + theme);
        draw(context, layers, paint, "altitude" + result[2]);
        draw(context, layers, paint, "gestes" + result[3]);
        draw(context, layers, paint, "heart" + result[4]);
        draw(context, layers, paint, "emotional_pluse_go_taste_circle");
        int[] pixels = new int[SIZE * SIZE];
        float[] hsv = new float[3];
        overlay.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        for (int i = 0; i < pixels.length; i++) {
            int alpha = Color.alpha(pixels[i]);
            if (alpha == 0) continue;
            Color.colorToHSV(pixels[i], hsv);
            hsv[0] = (Math.round(hsv[0]) + HUE_SHIFT[result[0]] + 360) % 360;
            pixels[i] = Color.HSVToColor(alpha, hsv);
        }
        overlay.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        canvas.drawBitmap(overlay, 0, 0, paint);
        overlay.recycle();
        draw(context, canvas, paint, "go_" + theme + (result[1] + 1));
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        paint.setTextSize(34);
        paint.setShadowLayer(3, 0, 1, Color.BLACK);
        canvas.drawText("GO " + theme.toUpperCase(java.util.Locale.ROOT), SIZE / 2f, SIZE * 0.19f, paint);
        return image;
    }

    private static void draw(Context context, Canvas canvas, Paint paint, String name) {
        Resources resources = context.getResources();
        int id = resources.getIdentifier("emotion_" + name, "drawable", context.getPackageName());
        Bitmap layer = id == 0 ? null : BitmapFactory.decodeResource(resources, id);
        if (layer == null) return;
        float halfWidth = layer.getWidth() * (SIZE / 2160f);
        float halfHeight = layer.getHeight() * (SIZE / 2160f);
        float center = SIZE / 2f;
        canvas.drawBitmap(layer, null, new RectF(center - halfWidth, center - halfHeight,
                center + halfWidth, center + halfHeight), paint);
        layer.recycle();
    }
}
