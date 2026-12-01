package org.gowatch.recovery;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentValues;
import android.graphics.Color;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.TextView;
import java.io.IOException;
import java.io.OutputStream;
import java.util.function.IntConsumer;
import java.util.function.Function;

final class WatchCamera {
    static final int MODULE = 74;
    static final int OPEN = 1, SHUTTER = 2, CLOSE = 3;
    static final int READY = 100, CLOSED = 101, SAVED = 102, SHOT_FAILED = 103, OPEN_FAILED = 104;

    private final Activity activity;
    private final IntConsumer respond;
    private final Function<String, String> translate;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private Camera camera;
    private int sensorOrientation;
    private boolean frontFacing;
    private Button switchCamera;
    private TextView status;
    private int seconds;
    private boolean capturing;
    private final Runnable tick = this::advanceCountdown;

    WatchCamera(Activity activity, IntConsumer respond, Function<String, String> translate) {
        this.activity = activity;
        this.respond = respond;
        this.translate = translate;
    }

    void open() {
        if (dialog != null) {
            if (camera != null) respond.accept(READY);
            return;
        }
        Dialog screen = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        dialog = screen;
        FrameLayout layout = new FrameLayout(activity);
        layout.setBackgroundColor(Color.BLACK);
        SurfaceView preview = new SurfaceView(activity);
        layout.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(activity);
        status.setTextColor(Color.WHITE);
        status.setShadowLayer(5, 0, 2, Color.BLACK);
        status.setGravity(Gravity.END);
        status.setTextSize(26);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        int inset = (int) (20 * activity.getResources().getDisplayMetrics().density);
        position.setMargins(inset, inset + 5, inset, 0);
        layout.addView(status, position);
        int rear = cameraId(Camera.CameraInfo.CAMERA_FACING_BACK);
        int front = cameraId(Camera.CameraInfo.CAMERA_FACING_FRONT);
        int initialCamera = rear >= 0 ? rear : front;
        switchCamera = new Button(activity);
        switchCamera.setAllCaps(false);
        switchCamera.setText(translate.apply("Selfie"));
        switchCamera.setEnabled(false);
        FrameLayout.LayoutParams switchPosition = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        switchPosition.setMargins(inset, inset + 5, inset, 0);
        layout.addView(switchCamera, switchPosition);
        switchCamera.setVisibility(rear >= 0 && front >= 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        switchCamera.setOnClickListener(view -> {
            if (dialog != screen || camera == null || capturing || seconds > 0) return;
            int previous = frontFacing ? front : rear;
            int next = frontFacing ? rear : front;
            if (!startPreview(preview.getHolder(), next) && !startPreview(preview.getHolder(), previous))
                respond.accept(OPEN_FAILED);
        });
        screen.setContentView(layout);
        screen.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        screen.setOnDismissListener(ignored -> {
            if (dialog != screen) return;
            dialog = null;
            release();
            respond.accept(CLOSED);
        });
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                if (dialog != screen) return;
                respond.accept(startPreview(holder, initialCamera) ? READY : OPEN_FAILED);
            }

            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                if (dialog == screen) updateOrientation();
            }
            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                if (dialog == screen) release();
            }
        });
        screen.show();
    }

    private boolean startPreview(SurfaceHolder holder, int id) {
        release();
        try {
            if (id < 0) throw new IOException("Camera unavailable");
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(id, info);
            sensorOrientation = info.orientation;
            frontFacing = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            camera = Camera.open(id);
            updateOrientation();
            Camera.Parameters parameters = camera.getParameters();
            java.util.List<String> focusModes = parameters.getSupportedFocusModes();
            if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                parameters.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(parameters);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            switchCamera.setText(translate.apply(frontFacing ? "Rear camera" : "Selfie"));
            switchCamera.setEnabled(true);
            status.setText("");
            return true;
        } catch (RuntimeException | IOException unavailable) {
            release();
            status.setTextSize(22);
            status.setText(translate.apply("Camera unavailable"));
            return false;
        }
    }

    private int cameraId(int facing) {
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int id = 0; id < Camera.getNumberOfCameras(); id++) {
            Camera.getCameraInfo(id, info);
            if (info.facing == facing) return id;
        }
        return -1;
    }

    void updateOrientation() {
        if (camera == null || capturing) return;
        int rotation = activity.getWindowManager().getDefaultDisplay().getRotation();
        int degrees = rotation == Surface.ROTATION_90 ? 90 : rotation == Surface.ROTATION_180 ? 180
                : rotation == Surface.ROTATION_270 ? 270 : 0;
        try {
            camera.setDisplayOrientation(frontFacing ? (720 - sensorOrientation - degrees) % 360
                    : (sensorOrientation - degrees + 360) % 360);
            Camera.Parameters settings = camera.getParameters();
            settings.setRotation((sensorOrientation + (frontFacing ? -degrees : degrees) + 360) % 360);
            camera.setParameters(settings);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("WatchCamera", "Could not update camera orientation");
        }
    }

    void shutter() {
        if (camera == null || dialog == null) {
            respond.accept(SHOT_FAILED);
            return;
        }
        if (capturing || seconds > 0) return;
        handler.removeCallbacksAndMessages(null);
        status.setTextSize(26);
        seconds = 3;
        switchCamera.setEnabled(false);
        advanceCountdown();
    }

    private void advanceCountdown() {
        if (camera == null || dialog == null) return;
        if (seconds > 0) {
            status.setText(Integer.toString(seconds--));
            handler.postDelayed(tick, 1000);
            return;
        }
        capturing = true;
        status.setText("");
        try {
            camera.takePicture(null, null, (jpeg, source) -> {
                Dialog screen = dialog;
                new Thread(() -> {
                    boolean saved = save(jpeg);
                    handler.post(() -> {
                        respond.accept(saved ? SAVED : SHOT_FAILED);
                        if (dialog != screen || camera != source) return;
                        capturing = false;
                        switchCamera.setEnabled(true);
                        status.setTextSize(22);
                        status.setText(translate.apply(saved ? "Photo saved" : "Could not save photo"));
                        handler.postDelayed(() -> status.setText(""), 1200);
                        try { source.startPreview(); } catch (RuntimeException unavailable) { release(); }
                    });
                }, "Watch photo save").start();
            });
        } catch (RuntimeException unavailable) {
            capturing = false;
            switchCamera.setEnabled(true);
            respond.accept(SHOT_FAILED);
        }
    }

    private boolean save(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return false;
        android.content.ContentResolver resolver = activity.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "GO-Watch-" + System.currentTimeMillis() + ".jpg");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GO Watch");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return false;
            try (OutputStream stream = resolver.openOutputStream(uri)) {
                if (stream == null) throw new IOException("Gallery unavailable");
                stream.write(jpeg);
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            return resolver.update(uri, values, null, null) > 0;
        } catch (RuntimeException | IOException failure) {
            if (uri != null) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) {}
            }
            return false;
        }
    }

    void close() {
        if (dialog != null) dialog.dismiss();
    }

    private void release() {
        handler.removeCallbacksAndMessages(null);
        seconds = 0;
        capturing = false;
        if (switchCamera != null) switchCamera.setEnabled(false);
        if (camera != null) {
            camera.release();
            camera = null;
        }
    }
}
