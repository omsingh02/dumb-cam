/* dumbcam: point, shoot, share. See LICENSE. */
package com.omsingh.dumbcam;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;

/*
 * The UI thread owns the views. The camera thread owns everything that touches
 * the camera, including saving. They only talk by posting, so there are no locks.
 */
public final class DumbCam extends Activity implements SurfaceHolder.Callback {
	private static final String TAG = "dumbcam";
	private static final int YOLK = 0xffffa200;
	private static final DateTimeFormatter NAME =
			DateTimeFormatter.ofPattern("'DUMB_'yyyyMMdd_HHmmss_SSS'.jpg'");

	/* set once in onCreate */
	private CameraManager manager;
	private SharedPreferences prefs;
	private String id;
	private Rect sensor;
	private int mount;
	private Size preview;
	private final Size[] stills = new Size[Config.SIZES.length];
	private Handler cam;

	/* UI thread */
	private SurfaceView view;
	private View ring, shutter;
	private TextView info;
	private OrientationEventListener tilt;
	private boolean resumed, surfaced;
	private int turn;
	private Uri last;

	/* camera thread */
	private CameraDevice device;
	private CameraCaptureSession session;
	private ImageReader reader;
	private Surface surface;
	private MeteringRectangle[] spot;
	private boolean wanted, opening, busy, torch, gray, drawn;
	private int size;
	private long shotAt;
	private final Runnable unfocus = () -> { spot = null; stream(); };

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		HandlerThread thread = new HandlerThread(TAG);
		thread.start();
		cam = new Handler(thread.getLooper());
		manager = getSystemService(CameraManager.class);
		prefs = getPreferences(MODE_PRIVATE);
		size = Math.floorMod(prefs.getInt("size", 0), stills.length);
		gray = prefs.getBoolean("gray", false);
		try {
			probe();
		} catch (CameraAccessException | RuntimeException e) {
			die("No usable back camera");
			return;
		}
		layout();
		tilt = new OrientationEventListener(this) {
			@Override public void onOrientationChanged(int deg) {
				if (deg != ORIENTATION_UNKNOWN) turn = (deg + 45) / 90 * 90 % 360;
			}
		};
		if (!permitted()) requestPermissions(new String[] {Manifest.permission.CAMERA}, 0);
	}

	@Override
	protected void onResume() {
		super.onResume();
		resumed = true;
		if (tilt != null) tilt.enable();
		if (shutter != null) shutter.setAlpha(1); /* a shot lost to onPause */
		sync();
	}

	@Override
	protected void onPause() {
		resumed = false;
		if (tilt != null) tilt.disable();
		sync();
		super.onPause();
	}

	@Override
	protected void onDestroy() {
		cam.getLooper().quitSafely();
		super.onDestroy();
	}

	@Override
	public void onRequestPermissionsResult(int code, String[] names, int[] results) {
		if (permitted()) sync();
		else die("Camera permission required");
	}

	@Override public void surfaceCreated(SurfaceHolder h) {}

	@Override
	public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
		surfaced = width == preview.getWidth() && height == preview.getHeight();
		sync();
	}

	@Override
	public void surfaceDestroyed(SurfaceHolder h) {
		surfaced = false;
		sync();
	}

	@Override
	public boolean onKeyDown(int key, KeyEvent e) {
		if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN
				&& key != KeyEvent.KEYCODE_CAMERA) return super.onKeyDown(key, e);
		if (e.getRepeatCount() == 0) shoot();
		return true;
	}

	private boolean permitted() {
		return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
	}

	private void die(String why) {
		Toast.makeText(this, why, Toast.LENGTH_LONG).show();
		finish();
	}

	/* ---- layout ---- */

	private void probe() throws CameraAccessException {
		for (String c : manager.getCameraIdList()) {
			CameraCharacteristics cc = manager.getCameraCharacteristics(c);
			if (cc.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK)
				continue;
			id = c;
			sensor = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
			mount = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
			StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
			Size[] jpeg = fourByThree(map.getOutputSizes(ImageFormat.JPEG));
			for (int i = 0; i < stills.length; i++) {
				int n = 0;
				while (n < jpeg.length - 1 && jpeg[n].getWidth() < Config.SIZES[i]) n++;
				stills[i] = jpeg[n];
			}
			int screen = getResources().getDisplayMetrics().widthPixels;
			Size[] live = fourByThree(map.getOutputSizes(SurfaceHolder.class));
			preview = live[0];
			for (Size s : live) if (s.getHeight() <= screen) preview = s;
			return;
		}
		throw new IllegalStateException();
	}

	private static Size[] fourByThree(Size[] all) {
		return Arrays.stream(all)
				.filter(s -> s.getWidth() * 3 == s.getHeight() * 4)
				.sorted(Comparator.comparingInt(Size::getWidth))
				.toArray(Size[]::new);
	}

	private void layout() {
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

		view = new SurfaceView(this) {
			@Override protected void onMeasure(int w, int h) {
				int width = Math.min(MeasureSpec.getSize(w), MeasureSpec.getSize(h) * 3 / 4);
				setMeasuredDimension(width, width * 4 / 3);
			}
		};
		view.getHolder().setFixedSize(preview.getWidth(), preview.getHeight());
		view.getHolder().addCallback(this);
		view.setOnTouchListener((v, e) -> {
			if (e.getAction() == MotionEvent.ACTION_UP) focusAt(e.getX(), e.getY());
			return true;
		});

		ring = new View(this);
		ring.setBackground(oval(Color.TRANSPARENT, YOLK, dp(2)));
		ring.setAlpha(0);

		FrameLayout finder = new FrameLayout(this);
		finder.addView(view, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL));
		finder.addView(ring, dp(64), dp(64));

		info = text("Tap to focus. Volume keys shoot.");
		info.setOnClickListener(v -> send(Intent.ACTION_VIEW));

		LinearLayout bar = new LinearLayout(this);
		bar.setGravity(Gravity.CENTER);
		key(bar, String.valueOf(Config.SIZES[size]), v -> cam.post(() -> {
			size = (size + 1) % stills.length;
			prefs.edit().putInt("size", size).apply();
			label(v, String.valueOf(Config.SIZES[size]), false);
			close();
			if (wanted && !opening) open();
		}));
		key(bar, gray ? "B&W" : "Colour", v -> cam.post(() -> {
			gray = !gray;
			prefs.edit().putBoolean("gray", gray).apply();
			label(v, gray ? "B&W" : "Colour", false);
		}));
		shutter = new View(this);
		shutter.setContentDescription("Shutter");
		shutter.setBackground(oval(YOLK, Color.WHITE, dp(16))); /* a fried egg */
		shutter.setOnClickListener(v -> shoot());
		bar.addView(shutter, dp(72), dp(72));
		key(bar, "Light", v -> cam.post(() -> {
			torch = !torch;
			label(v, "Light", torch);
			stream();
		}));
		key(bar, "Share", v -> send(Intent.ACTION_SEND));

		LinearLayout root = new LinearLayout(this);
		root.setOrientation(LinearLayout.VERTICAL);
		root.setBackgroundColor(Color.BLACK);
		root.setFitsSystemWindows(true);
		root.addView(finder, new LinearLayout.LayoutParams(-1, 0, 1));
		root.addView(info, -1, dp(36));
		root.addView(bar, -1, dp(104));
		setContentView(root);
	}

	private TextView text(String s) {
		TextView t = new TextView(this);
		t.setText(s);
		t.setTextColor(Color.WHITE);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setGravity(Gravity.CENTER);
		return t;
	}

	private void key(LinearLayout bar, String s, View.OnClickListener on) {
		TextView t = text(s);
		t.setOnClickListener(on);
		bar.addView(t, new LinearLayout.LayoutParams(0, dp(64), 1));
	}

	private static GradientDrawable oval(int fill, int stroke, int width) {
		GradientDrawable d = new GradientDrawable();
		d.setShape(GradientDrawable.OVAL);
		d.setColor(fill);
		d.setStroke(width, stroke);
		return d;
	}

	private int dp(int v) {
		return Math.round(v * getResources().getDisplayMetrics().density);
	}

	private void label(View v, String s, boolean on) {
		runOnUiThread(() -> {
			((TextView) v).setText(s);
			((TextView) v).setTextColor(on ? YOLK : Color.WHITE);
		});
	}

	private void say(String s) {
		runOnUiThread(() -> {
			info.setText(s);
			shutter.setAlpha(1);
		});
	}

	/* ---- actions (UI thread) ---- */

	private void sync() {
		if (view == null) return;
		boolean want = resumed && surfaced && permitted();
		Surface s = view.getHolder().getSurface();
		cam.post(() -> {
			wanted = want;
			surface = s;
			if (!want) close();
			else if (device == null && !opening) open();
		});
	}

	private void shoot() {
		int degrees = turn;
		shutter.setAlpha(0.4f);
		cam.post(() -> capture(degrees));
	}

	private void focusAt(float x, float y) {
		ring.animate().cancel();
		ring.setX(view.getX() + x - dp(32));
		ring.setY(view.getY() + y - dp(32));
		ring.setAlpha(1);
		ring.animate().alpha(0).setStartDelay(800);
		float nx = x / view.getWidth(), ny = y / view.getHeight();
		cam.post(() -> meter(nx, ny));
	}

	private void send(String action) {
		if (last == null) return;
		Intent i = new Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		if (Intent.ACTION_SEND.equals(action))
			i = Intent.createChooser(i.setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, last), null);
		else
			i.setDataAndType(last, "image/jpeg");
		try {
			startActivity(i);
		} catch (ActivityNotFoundException e) {
			say("No app can open this");
		}
	}

	/* ---- camera (camera thread) ---- */

	private void open() {
		try {
			manager.openCamera(id, new CameraDevice.StateCallback() {
				@Override public void onOpened(CameraDevice d) {
					opening = false;
					device = d;
					if (wanted) configure();
					else close();
				}
				@Override public void onDisconnected(CameraDevice d) { lost(d, "Camera taken by another app"); }
				@Override public void onError(CameraDevice d, int e) { lost(d, "Camera error " + e); }
			}, cam);
			opening = true;
		} catch (CameraAccessException | SecurityException e) {
			fail(e);
		}
	}

	private void lost(CameraDevice d, String why) {
		opening = false;
		d.close();
		close();
		say(why);
	}

	private void configure() {
		Size s = stills[size];
		reader = ImageReader.newInstance(s.getWidth(), s.getHeight(), ImageFormat.JPEG, 1);
		reader.setOnImageAvailableListener(this::save, cam);
		try {
			device.createCaptureSession(new SessionConfiguration(
					SessionConfiguration.SESSION_REGULAR,
					Arrays.asList(new OutputConfiguration(surface),
							new OutputConfiguration(reader.getSurface())),
					cam::post,
					new CameraCaptureSession.StateCallback() {
						@Override public void onConfigured(CameraCaptureSession c) {
							if (c.getDevice() != device) return;
							session = c;
							stream();
						}
						@Override public void onConfigureFailed(CameraCaptureSession c) {
							say("Camera setup failed");
						}
					}));
		} catch (CameraAccessException | RuntimeException e) {
			fail(e);
		}
	}

	private void close() {
		cam.removeCallbacks(unfocus);
		if (device != null) device.close();
		if (reader != null) reader.close();
		device = null;
		session = null;
		reader = null;
		spot = null;
		busy = false;
	}

	private CaptureRequest.Builder request(int template, Surface out) throws CameraAccessException {
		CaptureRequest.Builder b = device.createCaptureRequest(template);
		b.addTarget(out);
		b.set(CaptureRequest.FLASH_MODE,
				torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
		b.set(CaptureRequest.CONTROL_AF_MODE, spot == null
				? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
				: CaptureRequest.CONTROL_AF_MODE_AUTO);
		if (spot != null) {
			b.set(CaptureRequest.CONTROL_AF_REGIONS, spot);
			b.set(CaptureRequest.CONTROL_AE_REGIONS, spot);
		}
		return b;
	}

	private void stream() {
		if (session == null) return;
		try {
			session.setRepeatingRequest(request(CameraDevice.TEMPLATE_PREVIEW, surface).build(),
					drawn ? null : firstFrame, cam);
		} catch (CameraAccessException | RuntimeException e) {
			fail(e);
		}
	}

	private void meter(float nx, float ny) {
		if (session == null) return;
		float x = mount == 270 ? 1 - ny : ny, y = mount == 270 ? nx : 1 - nx;
		int side = sensor.width() / 8;
		spot = new MeteringRectangle[] {new MeteringRectangle(
				Math.round(x * (sensor.width() - side)), Math.round(y * (sensor.height() - side)),
				side, side, MeteringRectangle.METERING_WEIGHT_MAX - 1)};
		stream();
		try {
			CaptureRequest.Builder b = request(CameraDevice.TEMPLATE_PREVIEW, surface);
			b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
			session.capture(b.build(), null, cam);
		} catch (CameraAccessException | RuntimeException e) {
			fail(e);
		}
		cam.removeCallbacks(unfocus);
		cam.postDelayed(unfocus, Config.FOCUS_MS);
	}

	private void capture(int degrees) {
		if (busy) return;
		if (session == null) {
			say("Camera not ready");
			return;
		}
		try {
			CaptureRequest.Builder b =
					request(CameraDevice.TEMPLATE_STILL_CAPTURE, reader.getSurface());
			b.set(CaptureRequest.JPEG_QUALITY, (byte) Config.QUALITY);
			b.set(CaptureRequest.JPEG_ORIENTATION, (mount + degrees) % 360);
			b.set(CaptureRequest.JPEG_THUMBNAIL_SIZE, new Size(0, 0));
			shotAt = SystemClock.elapsedRealtime();
			session.capture(b.build(), still, cam);
			busy = true;
		} catch (CameraAccessException | RuntimeException e) {
			fail(e);
		}
	}

	private void save(ImageReader from) {
		ContentResolver cr = getContentResolver();
		ContentValues v = new ContentValues();
		Uri uri = null;
		try (Image image = from.acquireNextImage()) {
			ByteBuffer jpeg = image.getPlanes()[0].getBuffer();
			String name = NAME.format(LocalDateTime.now());
			v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
			v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
			v.put(MediaStore.MediaColumns.RELATIVE_PATH, Config.DIR);
			v.put(MediaStore.MediaColumns.IS_PENDING, 1);
			uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
			long bytes;
			try (ParcelFileDescriptor fd = cr.openFileDescriptor(uri, "w");
					FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
				if (!gray) strip(jpeg, out.getChannel());
				else if (!desaturate(jpeg).compress(Bitmap.CompressFormat.JPEG, Config.QUALITY, out))
					throw new IOException("encode failed");
				bytes = fd.getStatSize();
			}
			v.clear();
			v.put(MediaStore.MediaColumns.IS_PENDING, 0);
			cr.update(uri, v, null, null);

			String stat = image.getWidth() + "×" + image.getHeight() + "  " + (bytes + 512) / 1024
					+ " KB  " + (SystemClock.elapsedRealtime() - shotAt) + " ms";
			Log.i(TAG, name + " " + stat);
			Uri done = uri;
			runOnUiThread(() -> {
				last = done;
				shutter.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
			});
			say(stat + "  ›");
		} catch (IOException | RuntimeException e) {
			if (uri != null) cr.delete(uri, null, null);
			fail(e);
		} finally {
			busy = false;
		}
	}

	/*
	 * Zero-copy write that leaves out APP3..APP15. Vendors park debug dumps there:
	 * 255 KB a shot on a TECNO LH8n. EXIF (APP1) and ICC (APP2) are kept.
	 */
	private static void strip(ByteBuffer jpeg, FileChannel out) throws IOException {
		int from = 0, at = 2;
		while (at + 4 <= jpeg.limit() && (jpeg.get(at) & 0xff) == 0xff) {
			int marker = jpeg.get(at + 1) & 0xff;
			if (marker == 0xda) break; /* image data starts here */
			int next = at + 2 + ((jpeg.get(at + 2) & 0xff) << 8 | jpeg.get(at + 3) & 0xff);
			if (marker >= 0xe3 && marker <= 0xef) {
				write(out, jpeg, from, at);
				from = next;
			}
			at = next;
		}
		write(out, jpeg, from, jpeg.limit());
	}

	private static void write(FileChannel out, ByteBuffer all, int from, int to) throws IOException {
		ByteBuffer part = all.duplicate();
		part.limit(to).position(from);
		while (part.hasRemaining()) out.write(part);
	}

	/* Decoding applies the EXIF rotation, so the result is upright without it. */
	private static Bitmap desaturate(ByteBuffer jpeg) throws IOException {
		return ImageDecoder.decodeBitmap(ImageDecoder.createSource(jpeg), (decoder, i, s) -> {
			decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
			decoder.setPostProcessor(canvas -> {
				Paint p = new Paint();
				p.setBlendMode(BlendMode.SATURATION);
				canvas.drawPaint(p);
				return PixelFormat.OPAQUE;
			});
		});
	}

	private void fail(Exception e) {
		Log.e(TAG, "failed", e);
		busy = false;
		say("Error: " + e.getMessage());
	}

	private final CameraCaptureSession.CaptureCallback still =
			new CameraCaptureSession.CaptureCallback() {
		@Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r,
				CaptureFailure f) {
			busy = false;
			say("Capture failed");
		}
	};

	/* Tells the system (and bench.sh) when the viewfinder is actually live. */
	private final CameraCaptureSession.CaptureCallback firstFrame =
			new CameraCaptureSession.CaptureCallback() {
		@Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r,
				TotalCaptureResult t) {
			if (!drawn) runOnUiThread(DumbCam.this::reportFullyDrawn);
			drawn = true;
		}
	};
}
