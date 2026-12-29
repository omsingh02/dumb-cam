package com.omsingh.dumbcam;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.ExifInterface;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final int REQ_CAM = 1;
    private static final int[] RES = {1024, 1280, 1568};
    private static final String[] FLASH_LABEL = {"FLASH OFF", "FLASH ON", "FLASH AUTO"};
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private CameraManager cm;
    private String camId;
    private CameraDevice cam;
    private CameraCaptureSession session;
    private ImageReader reader;
    private Surface previewSurface;
    private Size previewSize, captureSize;
    private Rect activeArray;
    private int sensorOrient = 90;

    private HandlerThread bgThread;
    private Handler bg, ui;
    private Executor bgExec;

    private TextureView preview;
    private View focusRing, shutter;
    private TextView resChip, bwChip, flashChip, status, share;
    private ImageView thumb;

    private SharedPreferences prefs;
    private int targetRes = 1280, flash;
    private boolean bw, captureIntent;

    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile long shotStartMs;
    private volatile Uri lastUri;

    private final Runnable hideFocus = () -> focusRing.setVisibility(View.GONE);
    private final Runnable resetAf = this::startPreview;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        captureIntent = MediaStore.ACTION_IMAGE_CAPTURE.equals(getIntent().getAction());
        prefs = getSharedPreferences("dc", MODE_PRIVATE);
        targetRes = prefs.getInt("res", 1280);
        bw = prefs.getBoolean("bw", false);
        flash = prefs.getInt("flash", 0);
        ui = new Handler(getMainLooper());
        cm = getSystemService(CameraManager.class);
        buildUi();
        syncChips();
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        preview = new TextureView(this);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { openCamera(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fitPreview(w, h); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
        preview.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_UP) {
                tapFocus(e.getX(), e.getY());
                v.performClick();
            }
            return true;
        });
        root.addView(preview, flp(MATCH, MATCH, Gravity.CENTER));

        focusRing = new View(this);
        focusRing.setBackground(box(Color.TRANSPARENT, 0, Color.WHITE, dp(1.5f)));
        focusRing.setVisibility(View.GONE);
        root.addView(focusRing, flp(dp(64), dp(64), Gravity.TOP | Gravity.START));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setBackgroundColor(0x66000000);
        top.setPadding(dp(14), dp(18), dp(14), dp(10));

        resChip = chip(v -> cycleRes(), 0);
        bwChip = chip(v -> {
            bw = !bw;
            prefs.edit().putBoolean("bw", bw).apply();
            syncChips();
        }, dp(8));
        flashChip = chip(v -> {
            flash = (flash + 1) % 3;
            prefs.edit().putInt("flash", flash).apply();
            syncChips();
            startPreview();
        }, dp(8));
        top.addView(resChip);
        top.addView(bwChip);
        top.addView(flashChip);
        root.addView(top, flp(MATCH, WRAP, Gravity.TOP));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setPadding(dp(12), dp(5), dp(12), dp(5));
        status.setBackground(box(0xAA000000, dp(14), 0, 0));
        status.setVisibility(View.GONE);
        FrameLayout.LayoutParams slp = flp(WRAP, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        slp.bottomMargin = dp(116);
        root.addView(status, slp);

        FrameLayout bot = new FrameLayout(this);
        bot.setBackgroundColor(0x88000000);
        bot.setPadding(dp(24), dp(18), dp(24), dp(24));

        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(box(0x44FFFFFF, dp(6), 0x66FFFFFF, dp(1)));
        thumb.setClipToOutline(true);
        thumb.setOnClickListener(v -> viewLast());
        bot.addView(thumb, flp(dp(48), dp(48), Gravity.START | Gravity.CENTER_VERTICAL));

        shutter = new View(this);
        GradientDrawable sd = box(Color.WHITE, 0, 0xFFBBBBBB, dp(4));
        sd.setShape(GradientDrawable.OVAL);
        shutter.setBackground(sd);
        shutter.setOnClickListener(v -> shoot());
        bot.addView(shutter, flp(dp(68), dp(68), Gravity.CENTER));

        share = chip(v -> shareLast(), 0);
        share.setText("SHARE");
        share.setAlpha(0.4f);
        share.setEnabled(false);
        bot.addView(share, flp(WRAP, WRAP, Gravity.END | Gravity.CENTER_VERTICAL));

        root.addView(bot, flp(MATCH, dp(106), Gravity.BOTTOM));
        setContentView(root);
    }

    private TextView chip(View.OnClickListener l, int leftMargin) {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        t.setBackground(box(0x55222222, dp(6), 0x66FFFFFF, dp(1)));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
        p.leftMargin = leftMargin;
        t.setLayoutParams(p);
        return t;
    }

    private static GradientDrawable box(int fill, int radius, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        if (radius > 0) d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }

    private static FrameLayout.LayoutParams flp(int w, int h, int g) {
        return new FrameLayout.LayoutParams(w, h, g);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void syncChips() {
        resChip.setText(targetRes + "px");
        bwChip.setText(bw ? "B&W" : "COL");
        flashChip.setText(FLASH_LABEL[flash]);
    }

    private void cycleRes() {
        int i = 0;
        while (i < RES.length && RES[i] != targetRes) i++;
        targetRes = RES[(i + 1) % RES.length];
        prefs.edit().putInt("res", targetRes).apply();
        syncChips();
        if (cam != null) {
            closeCamera();
            openCamera();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bgThread == null) {
            bgThread = new HandlerThread("dc");
            bgThread.start();
            bg = new Handler(bgThread.getLooper());
            bgExec = r -> {
                Handler h = bg;
                if (h != null) h.post(r);
            };
        }
        if (preview.isAvailable()) openCamera();
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(hideFocus);
        ui.removeCallbacks(resetAf);
        closeCamera();
        if (bgThread != null) {
            bgThread.quitSafely();
            try { bgThread.join(); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            bgThread = null;
            bg = null;
            bgExec = null;
        }
        super.onPause();
    }

    @Override
    public boolean onKeyDown(int key, KeyEvent e) {
        if (key == KeyEvent.KEYCODE_VOLUME_DOWN || key == KeyEvent.KEYCODE_VOLUME_UP) {
            shoot();
            return true;
        }
        return super.onKeyDown(key, e);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_CAM && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) openCamera();
        else { toast("Camera permission required"); finish(); }
    }

    private void openCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
            return;
        }
        if (cam != null || !preview.isAvailable() || bg == null) return;
        try {
            if (!pickBackCamera()) { toast("No back camera"); return; }
            cm.openCamera(camId, camCb, bg);
        } catch (CameraAccessException | SecurityException e) {
            toast("Camera error: " + e.getMessage());
        }
    }

    private boolean pickBackCamera() throws CameraAccessException {
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;
            StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) continue;
            camId = id;
            Integer o = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrient = o != null ? o : 90;
            activeArray = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            captureSize = pickCapture(map.getOutputSizes(ImageFormat.JPEG), targetRes);
            previewSize = pickPreview(map.getOutputSizes(SurfaceTexture.class), captureSize);
            return true;
        }
        return false;
    }

    private static Size pickCapture(Size[] sizes, int target) {
        if (sizes == null || sizes.length == 0) return new Size(1280, 960);
        Size best = null, max = sizes[0];
        double bestScore = Double.MAX_VALUE;
        for (Size s : sizes) {
            int l = Math.max(s.getWidth(), s.getHeight()), sh = Math.min(s.getWidth(), s.getHeight());
            long area = (long) l * sh;
            if (area > (long) max.getWidth() * max.getHeight()) max = s;
            if (l < target) continue;
            // Favor 4:3 so full note pages fit without 16:9 cropping.
            double score = (Math.abs((double) l / sh - 4.0 / 3.0) > 0.15 ? 1e12 : 0) + area;
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best != null ? best : max;
    }

    private static Size pickPreview(Size[] sizes, Size cap) {
        if (sizes == null || sizes.length == 0) return cap;
        double tr = (double) Math.max(cap.getWidth(), cap.getHeight()) / Math.min(cap.getWidth(), cap.getHeight());
        Size best = sizes[0];
        double bestScore = Double.MAX_VALUE;
        for (Size s : sizes) {
            int l = Math.max(s.getWidth(), s.getHeight()), sh = Math.min(s.getWidth(), s.getHeight());
            if (l > 1920) continue;
            double score = Math.abs((double) l / sh - tr) * 1e4 + Math.abs(l - 1280);
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best;
    }

    private final CameraDevice.StateCallback camCb = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice c) { cam = c; createSession(); }
        @Override public void onDisconnected(CameraDevice c) { c.close(); cam = null; }
        @Override public void onError(CameraDevice c, int err) { c.close(); cam = null; }
    };

    private void createSession() {
        SurfaceTexture st = preview.getSurfaceTexture();
        if (cam == null || st == null || previewSize == null || captureSize == null) return;
        st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
        previewSurface = new Surface(st);
        reader = ImageReader.newInstance(captureSize.getWidth(), captureSize.getHeight(), ImageFormat.JPEG, 2);
        reader.setOnImageAvailableListener(onImage, bg);
        ui.post(() -> fitPreview(preview.getWidth(), preview.getHeight()));

        SessionConfiguration cfg = new SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                Arrays.asList(new OutputConfiguration(previewSurface), new OutputConfiguration(reader.getSurface())),
                bgExec,
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        if (cam == null) return;
                        session = s;
                        startPreview();
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) {
                        ui.post(() -> toast("Camera session failed"));
                    }
                });
        try { cam.createCaptureSession(cfg); } catch (CameraAccessException e) { ui.post(() -> toast("Session error")); }
    }

    private void applyParams(CaptureRequest.Builder b) {
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO);
        b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST);
        b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST);
        b.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST);
        if (flash == 1) b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH);
        else if (flash == 2) b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH);
        else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
            b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
        }
    }

    private void startPreview() {
        if (cam == null || session == null || previewSurface == null) return;
        try {
            CaptureRequest.Builder b = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(previewSurface);
            applyParams(b);
            session.setRepeatingRequest(b.build(), null, bg);
        } catch (CameraAccessException ignored) {}
    }

    private void fitPreview(int vw, int vh) {
        if (previewSize == null || vw == 0 || vh == 0) return;
        boolean rot = sensorOrient == 90 || sensorOrient == 270;
        float cw = rot ? previewSize.getHeight() : previewSize.getWidth();
        float ch = rot ? previewSize.getWidth() : previewSize.getHeight();
        float scale = Math.min(vw / cw, vh / ch);
        Matrix m = new Matrix();
        m.setScale(cw * scale / vw, ch * scale / vh, vw / 2f, vh / 2f);
        preview.setTransform(m);
    }

    private void tapFocus(float x, float y) {
        if (cam == null || session == null || activeArray == null || previewSurface == null) return;
        int vw = preview.getWidth(), vh = preview.getHeight();
        if (vw == 0 || vh == 0) return;

        int half = dp(32);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) focusRing.getLayoutParams();
        lp.leftMargin = Math.max(0, Math.min(vw - half * 2, Math.round(x) - half));
        lp.topMargin = Math.max(0, Math.min(vh - half * 2, Math.round(y) - half));
        focusRing.setLayoutParams(lp);
        focusRing.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideFocus);
        ui.postDelayed(hideFocus, 1100);

        // Undo letterbox transform so coordinates map accurately to the sensor frame.
        Matrix inv = new Matrix();
        preview.getTransform(inv);
        float[] pt = {x, y};
        if (inv.invert(inv)) inv.mapPoints(pt);
        float nx = Math.max(0f, Math.min(1f, pt[0] / vw));
        float ny = Math.max(0f, Math.min(1f, pt[1] / vh));
        float sx = sensorOrient == 90 ? ny : sensorOrient == 270 ? 1f - ny : sensorOrient == 180 ? 1f - nx : nx;
        float sy = sensorOrient == 90 ? 1f - nx : sensorOrient == 270 ? nx : sensorOrient == 180 ? 1f - ny : ny;

        int box = Math.min(activeArray.width(), activeArray.height()) / 8;
        int left = clamp(activeArray.left + Math.round(sx * activeArray.width()) - box / 2, activeArray.left, activeArray.right - box);
        int top = clamp(activeArray.top + Math.round(sy * activeArray.height()) - box / 2, activeArray.top, activeArray.bottom - box);
        MeteringRectangle[] r = {new MeteringRectangle(left, top, box, box, MeteringRectangle.METERING_WEIGHT_MAX - 1)};
        try {
            CaptureRequest.Builder b = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(previewSurface);
            applyParams(b);
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO);
            b.set(CaptureRequest.CONTROL_AF_REGIONS, r);
            b.set(CaptureRequest.CONTROL_AE_REGIONS, r);
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
            session.capture(b.build(), null, bg);
            ui.removeCallbacks(resetAf);
            ui.postDelayed(resetAf, 2500);
        } catch (CameraAccessException ignored) {}
    }

    private int jpegOrientation() {
        int r = getDisplay() != null ? getDisplay().getRotation() : Surface.ROTATION_0;
        int deg = r == Surface.ROTATION_90 ? 90 : r == Surface.ROTATION_180 ? 180 : r == Surface.ROTATION_270 ? 270 : 0;
        return (sensorOrient - deg + 360) % 360;
    }

    private void shoot() {
        if (cam == null || session == null || reader == null || !busy.compareAndSet(false, true)) return;
        shotStartMs = SystemClock.elapsedRealtime();
        shutter.animate().scaleX(0.88f).scaleY(0.88f).alpha(0.55f).setDuration(60).start();
        try {
            CaptureRequest.Builder b = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(reader.getSurface());
            applyParams(b);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) (bw ? 55 : 60));
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation());
            session.capture(b.build(), null, bg);
        } catch (CameraAccessException e) {
            busy.set(false);
            ui.post(() -> { resetShutter(); toast("Capture failed"); });
        }
    }

    private final ImageReader.OnImageAvailableListener onImage = r -> {
        byte[] raw = null;
        try (Image img = r.acquireLatestImage()) {
            if (img == null) return;
            ByteBuffer buf = img.getPlanes()[0].getBuffer();
            raw = new byte[buf.remaining()];
            buf.get(raw);
        }
        if (raw == null) { busy.set(false); return; }
        saveShot(raw);
    };

    private void saveShot(byte[] raw) {
        try {
            BitmapFactory.Options bo = new BitmapFactory.Options();
            bo.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bo);
            int srcLong = Math.max(bo.outWidth, bo.outHeight);

            byte[] out;
            int outW, outH;
            Bitmap tb;
            if (srcLong <= targetRes && !bw) {
                // Fast path: hardware JPEG already meets size and color target.
                out = raw;
                outW = bo.outWidth;
                outH = bo.outHeight;
                tb = thumbFrom(raw, 128);
            } else {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 1;
                while (srcLong / (o.inSampleSize * 2) >= targetRes) o.inSampleSize *= 2;
                Bitmap b = BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                if (b == null) throw new IOException("Decode failed");

                int rot = exifDeg(raw);
                if (rot != 0) b = replace(b, rotate(b, rot));
                int cur = Math.max(b.getWidth(), b.getHeight());
                if (cur > targetRes) {
                    float s = (float) targetRes / cur;
                    b = replace(b, Bitmap.createScaledBitmap(b,
                            Math.max(1, Math.round(b.getWidth() * s)),
                            Math.max(1, Math.round(b.getHeight() * s)), true));
                }
                if (bw) b = replace(b, grayscale(b));

                outW = b.getWidth();
                outH = b.getHeight();
                ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
                b.compress(Bitmap.CompressFormat.JPEG, bw ? 55 : 60, baos);
                out = baos.toByteArray();
                tb = Bitmap.createScaledBitmap(b, 128, Math.max(1, Math.round(outH * 128f / outW)), true);
                b.recycle();
            }

            Uri uri = writeMedia(out);
            long ms = SystemClock.elapsedRealtime() - shotStartMs;
            String info = outW + "\u00d7" + outH + " \u00b7 " + Math.max(1, (out.length + 512) / 1024) + " KB \u00b7 " + ms + " ms";
            lastUri = uri;

            if (captureIntent) {
                setResult(RESULT_OK, new Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                finish();
                return;
            }
            ui.post(() -> {
                resetShutter();
                status.setText(info);
                status.setVisibility(View.VISIBLE);
                if (tb != null) thumb.setImageBitmap(tb);
                share.setEnabled(true);
                share.setAlpha(1f);
            });
        } catch (Exception e) {
            String msg = e.getMessage();
            ui.post(() -> { resetShutter(); toast("Save failed: " + msg); });
        } finally {
            busy.set(false);
        }
    }

    private void resetShutter() {
        shutter.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(90).start();
    }

    private Uri writeMedia(byte[] bytes) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, "NOTE_" + TS.format(LocalDateTime.now()) + ".jpg");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DumbCam");
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        ContentResolver cr = getContentResolver();
        Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("MediaStore insert failed");
        try (OutputStream os = cr.openOutputStream(uri)) {
            if (os == null) throw new IOException("Stream open failed");
            os.write(bytes);
        }
        v.clear();
        v.put(MediaStore.Images.Media.IS_PENDING, 0);
        cr.update(uri, v, null, null);
        return uri;
    }

    private Bitmap thumbFrom(byte[] jpeg, int maxPx) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 8;
        Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        if (b == null) return null;
        int rot = exifDeg(jpeg);
        if (rot != 0) b = replace(b, rotate(b, rot));
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m <= maxPx) return b;
        float s = (float) maxPx / m;
        return replace(b, Bitmap.createScaledBitmap(b,
                Math.max(1, Math.round(b.getWidth() * s)),
                Math.max(1, Math.round(b.getHeight() * s)), true));
    }

    private static int exifDeg(byte[] jpeg) {
        try {
            int o = new ExifInterface(new ByteArrayInputStream(jpeg))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            return o == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                    : o == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : o == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (IOException e) { return 0; }
    }

    private static Bitmap rotate(Bitmap b, int deg) {
        Matrix m = new Matrix();
        m.postRotate(deg);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    private static Bitmap grayscale(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0f);
        p.setColorFilter(new ColorMatrixColorFilter(cm));
        new Canvas(out).drawBitmap(src, 0f, 0f, p);
        return out;
    }

    private static Bitmap replace(Bitmap oldBmp, Bitmap next) {
        if (next != oldBmp) oldBmp.recycle();
        return next;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void shareLast() {
        Uri u = lastUri;
        if (u == null) return;
        startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("image/jpeg")
                        .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                "Share note"));
    }

    private void viewLast() {
        Uri u = lastUri;
        if (u == null) return;
        startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, "image/jpeg")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void closeCamera() {
        if (session != null) { session.close(); session = null; }
        if (cam != null) { cam.close(); cam = null; }
        if (reader != null) { reader.close(); reader = null; }
        if (previewSurface != null) { previewSurface.release(); previewSurface = null; }
    }
}
