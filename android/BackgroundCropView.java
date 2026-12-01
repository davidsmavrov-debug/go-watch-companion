package org.gowatch.recovery;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

final class BackgroundCropView extends View {
    private static final int OUTPUT_SIZE = 240;
    private final Bitmap image;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF frame = new RectF();
    private final RectF placement = new RectF();
    private final ScaleGestureDetector pinch;
    private float scale, minimumScale, left, top, lastX, lastY;

    BackgroundCropView(Context context, Bitmap image) {
        super(context);
        this.image = image;
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                float newScale = Math.max(minimumScale, Math.min(minimumScale * 8,
                        scale * detector.getScaleFactor()));
                float x = detector.getFocusX(), y = detector.getFocusY();
                float ratio = newScale / scale;
                left = x + (left - x) * ratio;
                top = y + (top - y) * ratio;
                scale = newScale;
                clampPlacement();
                invalidate();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        float side = Math.min(width, height) * 0.94f;
        frame.set((width - side) / 2, (height - side) / 2,
                (width + side) / 2, (height + side) / 2);
        minimumScale = side / Math.min(image.getWidth(), image.getHeight());
        scale = minimumScale;
        left = (width - image.getWidth() * scale) / 2;
        top = (height - image.getHeight() * scale) / 2;
        clampPlacement();
    }

    private void clampPlacement() {
        left = Math.max(frame.right - image.getWidth() * scale, Math.min(frame.left, left));
        top = Math.max(frame.bottom - image.getHeight() * scale, Math.min(frame.top, top));
    }

    private void drawImage(Canvas canvas) {
        placement.set(left, top, left + image.getWidth() * scale, top + image.getHeight() * scale);
        canvas.drawBitmap(image, null, placement, paint);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        drawImage(canvas);
        paint.setColor(0x99000000);
        canvas.drawRect(0, 0, getWidth(), frame.top, paint);
        canvas.drawRect(0, frame.bottom, getWidth(), getHeight(), paint);
        canvas.drawRect(0, frame.top, frame.left, frame.bottom, paint);
        canvas.drawRect(frame.right, frame.top, getWidth(), frame.bottom, paint);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(getResources().getDisplayMetrics().density);
        canvas.drawRect(frame, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        pinch.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_UP) {
            int remaining = event.getActionIndex() == 0 ? 1 : 0;
            lastX = event.getX(remaining);
            lastY = event.getY(remaining);
        } else if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            float x = event.getX(), y = event.getY();
            if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
                left += x - lastX;
                top += y - lastY;
                clampPlacement();
                invalidate();
            }
            lastX = x;
            lastY = y;
        }
        return true;
    }

    Bitmap crop() {
        Bitmap result = Bitmap.createBitmap(OUTPUT_SIZE, OUTPUT_SIZE, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(Color.BLACK);
        float factor = OUTPUT_SIZE / frame.width();
        canvas.scale(factor, factor);
        canvas.translate(-frame.left, -frame.top);
        drawImage(canvas);
        return result;
    }
}
