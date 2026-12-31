package com.kooo.evcam.side;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.CameraForegroundService;
import com.kooo.evcam.camera.CameraManagerHolder;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.camera.SingleCamera;
import com.kooo.evcam.straight.StraightRules;

/**
 * AutoCam 1.1.0: the live picture of one camera, next to whatever else that camera does (recording, Live cameras). Used
 * by the side windows and by the pages that adjust a picture. The camera has one place for such an extra picture, so
 * only one of these shows a given camera at a time: the newest takes it over.
 */
public final class CameraPicture extends TextureView implements TextureView.SurfaceTextureListener {
    private static final String TAG = "CameraPicture";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final int purpose;
    private String camera;
    private SideSettings.Picture look = new SideSettings.Picture();
    private Surface surface;
    private SingleCamera bound;
    private int tries;
    private boolean firstFrame;
    private Runnable onFirstFrame;

    public CameraPicture(Context c, String camera) { this(c, camera, StraightRules.WATCH); }

    /** purpose: which straightened picture it is, one of StraightRules.WATCH and MIRROR (if "Straighten the pictures" is on). */
    public CameraPicture(Context c, String camera, int purpose) {
        super(c);
        this.purpose = purpose;
        this.camera = camera;
        setSurfaceTextureListener(this);
    }

    public void setCamera(String camera) {
        if (camera.equals(this.camera) && bound != null) return;
        unbind();
        this.camera = camera;
        firstFrame = false;
        if (surface != null) bind();
        lay();
    }

    public String camera() { return camera; }

    public void setLook(SideSettings.Picture p) { look = p; lay(); }

    /** Called once, when the first frame is on the screen. */
    public void whenShown(Runnable r) { if (firstFrame) r.run(); else onFirstFrame = r; }

    // ==================== the camera ====================

    private void bind() {
        ui.removeCallbacks(retry);
        if (surface == null || !surface.isValid() || camera == null) return;
        MultiCameraManager m = CameraManagerHolder.getInstance().getOrInit(getContext());
        SingleCamera c = m == null ? null : m.getCamera(camera);
        if (c == null) { retryLater(); return; }
        Size s = c.getPreviewSize();
        SurfaceTexture st = getSurfaceTexture();
        if (s != null && st != null) st.setDefaultBufferSize(s.getWidth(), s.getHeight());
        bound = c;
        c.setMainFloatingSurface(surface, st);
        if (c.extraPicture(surface, purpose)) AppLog.d(TAG, "Extra picture of the " + camera + " camera without touching the camera");
        else if (c.isCameraOpened()) c.recreateSession(true);
        else CameraForegroundService.whenReady(getContext(), c::openCamera);
        lay();
        // no picture after a while (the camera was still busy, or another app has it): asked again
        ui.postDelayed(retry, 2500);
    }

    private final Runnable retry = () -> { if (!firstFrame && surface != null && tries < 20) { tries++; unbindSurface(); bind(); } };

    private void retryLater() { ui.removeCallbacks(retry); ui.postDelayed(retry, tries < 6 ? 500 : 2000); }

    private void unbindSurface() {
        SingleCamera c = bound;
        bound = null;
        if (c != null) c.setMainFloatingSurface(null);
    }

    private void unbind() {
        tell();
        ui.removeCallbacks(retry);
        tries = 0;
        SingleCamera c = bound;
        bound = null;
        if (c == null) return;
        if (c.extraPicture(null, StraightRules.WATCH)) { c.setMainFloatingSurface(null); return; }     // nothing more is drawn there
        c.stopRepeatingNow();      // no frame goes to a surface that is about to go
        c.setMainFloatingSurface(null);
        if (c.isCameraOpened()) c.recreateSession(true);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        if (surface != null) surface.release();
        surface = new Surface(st);
        firstFrame = false;
        bind();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { lay(); }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        unbind();
        if (surface != null) { surface.release(); surface = null; }
        return true;
    }

    // 1.4.0: how evenly the pictures came to the screen, for the log
    private long firstAt, lastAt, longest;
    private int shown;

    private void count() {
        long t = android.os.SystemClock.elapsedRealtime();
        if (shown++ == 0) firstAt = t; else longest = Math.max(longest, t - lastAt);
        lastAt = t;
    }

    private void tell() {
        if (shown > 20) AppLog.i(TAG, String.format(java.util.Locale.ROOT, "Extra picture of the %s camera: %d pictures in %.1f s (%.1f a second), the longest wait for one %d ms",
                camera, shown, (lastAt - firstAt) / 1000.0, (shown - 1) * 1000.0 / Math.max(1, lastAt - firstAt), longest));
        shown = 0;
        longest = 0;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
        count();
        if (firstFrame) return;
        firstFrame = true;
        tries = 0;
        ui.removeCallbacks(retry);
        lay();
        AppLog.d(TAG, "Extra picture of the " + camera + " camera is on the screen");
        Runnable r = onFirstFrame;
        onFirstFrame = null;
        if (r != null) r.run();
    }

    // ==================== how it lies in the window ====================

    /** Undo the stretching a TextureView does, then the turn, the fill, the zoom, the mirror and the shift. */
    private void lay() {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        Size s = bound == null ? null : bound.getPreviewSize();
        float pw = s == null ? 1280 : s.getWidth(), ph = s == null ? 800 : s.getHeight();
        float cx = w / 2, cy = h / 2;
        Matrix m = new Matrix();
        m.postScale(pw / w, ph / h, cx, cy);
        m.postRotate(look.turn, cx, cy);
        float f = SideRules.fill(w, h, pw, ph, look.turn) * look.zoom / 100f;
        m.postScale(look.mirror ? -f : f, f, cx, cy);
        m.postTranslate(look.moveX * w / 100f, look.moveY * h / 100f);
        setTransform(m);
        invalidate();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed) lay();
    }
}
