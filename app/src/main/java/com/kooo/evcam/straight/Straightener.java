package com.kooo.evcam.straight;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import com.kooo.evcam.AppLog;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * AutoCam 1.3.0: takes the pictures of one camera (or one video) and draws them straightened into any number of places on
 * the screen: Live cameras, the window at the turn signal, the page that adjusts a camera. In the place of upstream's
 * FisheyeCorrector.
 *
 * The graphics chip gets a grid of 64 x 40 fields with, for each corner, the place in the camera's picture it comes from
 * (StraightView). The grid is worked out once, not for every picture, so a picture costs one texture lookup per pixel.
 *
 * Everything runs on a thread of its own, never on the camera's: a picture is always taken over at once, whatever the
 * screen does, so the recording next to it is never held up. Places that are not in sight are skipped.
 */
public final class Straightener {
    private static final String TAG = "Straightener";
    private static final long WAIT_MS = 1500, START_MS = 4000;      // to start is worth waiting for: without it the picture stays bent

    /** One place on the screen. */
    private static final class Place {
        final Surface surface;
        final int purpose;
        final BooleanSupplier inSight;
        EGLSurface egl = EGL14.EGL_NO_SURFACE;
        int tries;
        Place(Surface s, int purpose, BooleanSupplier inSight) { surface = s; this.purpose = purpose; this.inSight = inSight; }
    }

    private static final String VERTEX =
            "attribute vec2 aPlace;\n" +
            "attribute vec2 aFrom;\n" +
            "uniform mat4 uTurn;\n" +
            "varying vec2 vFrom;\n" +
            "varying vec2 vRead;\n" +
            "varying vec2 vPlace;\n" +
            "void main() {\n" +
            "    vPlace = aPlace;\n" +
            "    gl_Position = vec4(aPlace, 0.0, 1.0);\n" +
            "    vFrom = aFrom;\n" +
            "    vRead = (uTurn * vec4(aFrom.x, 1.0 - aFrom.y, 0.0, 1.0)).xy;\n" +
            "}\n";
    private static final String FRAGMENT =
            "#extension GL_OES_EGL_image_external : require\n" +
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n" +
            "varying vec2 vFrom;\n" +
            "varying vec2 vRead;\n" +
            "uniform samplerExternalOES uPicture;\n" +
            "void main() {\n" +
            "    vec2 in01 = step(vec2(0.0), vFrom) * step(vFrom, vec2(1.0));\n" +
            "    gl_FragColor = vec4(texture2D(uPicture, vRead).rgb * in01.x * in01.y, 1.0);\n" +
            "}\n";

    /**
     * 1.4.0: where the view goes beyond the camera's picture (the fourth choice, or fine-tuned): the picture's own colours, far out of focus,
     * darker towards the corners; the picture lies on that with round corners, a thin light edge and a soft shadow.
     * Lengths are in parts of the picture's width.
     */
    private static final String FRAGMENT_EVERY =
            "#extension GL_OES_EGL_image_external : require\n" +
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n" +
            "varying vec2 vFrom;\n" +
            "varying vec2 vRead;\n" +
            "varying vec2 vPlace;\n" +
            "uniform samplerExternalOES uPicture;\n" +
            "uniform sampler2D uSoft;\n" +
            "uniform float uShape;\n" +
            "void main() {\n" +
            "    vec2 q = abs(vFrom - 0.5) * vec2(1.0, uShape) - vec2(0.5, 0.5 * uShape) + 0.02;\n" +
            "    float off = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 0.02;\n" +       // how far outside the picture; inside: below 0
            "    vec3 back = texture2D(uSoft, vPlace * 0.5 + 0.5).rgb;\n" +
            "    back = mix(vec3(dot(back, vec3(0.3333))), back, 1.7) * 0.5 + vec3(0.055, 0.071, 0.102);\n" +
            "    back *= 1.08 - 0.38 * min(1.0, dot(vPlace * vPlace, vec2(0.45, 0.55)));\n" +
            "    back *= 1.0 - 0.5 * exp(-900.0 * max(off, 0.0) * max(off, 0.0));\n" +
            "    back += (fract(52.9829 * fract(dot(gl_FragCoord.xy, vec2(0.06711, 0.00584)))) - 0.5) / 255.0;\n" +       // no steps in the soft colours
            "    float rim = (off + 0.004) / 0.0024;\n" +
            "    vec3 front = texture2D(uPicture, vRead).rgb + 0.18 * exp(-rim * rim);\n" +
            "    gl_FragColor = vec4(mix(back, front, 1.0 - smoothstep(-0.0045, 0.0, off)), 1.0);\n" +
            "}\n";
    /** The picture made very small: 36 places of it for each point, so that single leaves don't flicker. */
    private static final String FRAGMENT_SMALL =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vPlace;\n" +
            "uniform samplerExternalOES uPicture;\n" +
            "uniform mat4 uTurnTo;\n" +
            "uniform float uNew;\n" +
            "void main() {\n" +
            "    vec3 sum = vec3(0.0);\n" +
            "    for (int j = 0; j < 6; j++) for (int i = 0; i < 6; i++) {\n" +
            "        vec2 at = vPlace * 0.5 + 0.5 + (vec2(float(i), float(j)) - 2.5) / 6.0 / vec2(32.0, 20.0);\n" +
            "        sum += texture2D(uPicture, (uTurnTo * vec4(at, 0.0, 1.0)).xy).rgb;\n" +
            "    }\n" +
            "    gl_FragColor = vec4(sum / 36.0, uNew);\n" +
            "}\n";
    /** Out of focus, across or up. */
    private static final String FRAGMENT_SOFT =
            "precision mediump float;\n" +
            "varying vec2 vPlace;\n" +
            "uniform sampler2D uSoft;\n" +
            "uniform vec2 uStep;\n" +
            "void main() {\n" +
            "    vec3 sum = vec3(0.0);\n" +
            "    float all = 0.0;\n" +
            "    for (int i = -7; i <= 7; i++) {\n" +
            "        float k = float(i), w = exp(-k * k / 14.0);\n" +
            "        sum += w * texture2D(uSoft, vPlace * 0.5 + 0.5 + k * uStep).rgb;\n" +
            "        all += w;\n" +
            "    }\n" +
            "    gl_FragColor = vec4(sum / all, 1.0);\n" +
            "}\n";

    private final Context context;
    private final String camera;
    private volatile int width, height;
    private final HandlerThread thread;
    private final Handler gl;

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext egl = EGL14.EGL_NO_CONTEXT;
    private EGLConfig config;
    private EGLSurface nowhere = EGL14.EGL_NO_SURFACE;     // a 1 x 1 pixel place, so a picture can be taken over with nothing on the screen
    private Program program;
    private int texture;
    private boolean softened;                              // for the picture that is being drawn
    private boolean every;                                 // the camera's whole picture, with a backdrop
    private Program everyProgram, smallProgram, softProgram;   // made when they are needed first
    private static final int SOFT_W = 32, SOFT_H = 20;
    private final int[] small = new int[3], smallAt = new int[3];      // the small picture, half out of focus, out of focus: textures and where to draw to
    private long smallNs;
    private final int[] buffers = new int[4];              // triangles, watch, mirror, as recorded
    private int triangleCount;
    private final float[] turn = new float[16];
    private boolean gridsTurned;

    private SurfaceTexture input;
    private Surface inputSurface;
    private final Map<String, Place> places = new LinkedHashMap<>();
    private volatile boolean ready, released;
    private boolean plain, gotPicture, gridsOld = true;

    // what it costs, for the log
    private long drawn, spentNs, worstNs, logAt;
    // the recorder needs the graphics chip more than the screen does: a drawing that took long is followed by a pause as long.
    // Not with the window at the turn signal on the screen: somebody looks at it while driving, for a few seconds (1.4.0)
    private static final long LONG_NS = 60_000_000L, REST_NS = 1_000_000_000L;
    private long restUntil;
    private boolean mirror;
    private static volatile boolean recorderStarts;

    public Straightener(Context c, String camera, int width, int height) {
        context = c.getApplicationContext();
        this.camera = camera == null ? "front" : camera;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        thread = new HandlerThread("Straighten-" + this.camera);
        thread.start();
        gl = new Handler(thread.getLooper());
    }

    /** As start(), without waiting for it. then: on the drawing thread, with null if the graphics chip refused. */
    public void start(java.util.function.Consumer<Surface> then) {
        gl.post(() -> { init(); then.accept(ready ? inputSurface : null); });
    }

    /** Where the camera or the player puts its pictures, or null: the graphics chip refused. Takes some ten milliseconds. */
    public Surface start() {
        onGl(this::init, START_MS);
        if (!ready) { release(); return null; }
        return inputSurface;
    }

    private void init() {
        if (released) return;
        try {
            open();
            input = new SurfaceTexture(texture);
            input.setDefaultBufferSize(width, height);
            input.setOnFrameAvailableListener(st -> draw(true), gl);
            inputSurface = new Surface(input);
            ready = true;
        } catch (RuntimeException e) {
            AppLog.e(TAG, camera + ": can't straighten here, the picture is shown as it is", e);
        }
    }

    public boolean isReady() { return ready && !released; }

    /** While the recorders set themselves up, the pictures on the screen stand still: a recording must start, whatever the screen shows. */
    public static void recorderStarts(boolean yes) { recorderStarts = yes; }

    /** The videos know their size only when they are opened. */
    public void size(int w, int h) {
        if (w <= 0 || h <= 0 || (w == width && h == height)) return;
        width = w;
        height = h;
        reload();
    }

    /** The settings have changed. */
    public void reload() { gl.post(() -> { gridsOld = true; draw(false); }); }

    /** The place on the screen has another size now. (The second time it is drawn at that size.) */
    public void again() { gl.post(() -> { draw(false); draw(false); }); }

    /** As the camera recorded it, or straightened. */
    public void plain(boolean p) { gl.post(() -> { plain = p; draw(false); }); }

    /** A place on the screen. A place of the same name goes first. inSight may be null: always. */
    public void show(String name, Surface s, int purpose, BooleanSupplier inSight) {
        gl.post(() -> {
            Place old = places.get(name);
            if (old != null && old.surface == s && old.purpose == purpose) return;
            drop(name);
            if (released || s == null) return;
            places.put(name, new Place(s, purpose, inSight));
            urgent();
            draw(false);
        });
    }

    /** Returns when nothing is drawn there any more (or after a moment, if the graphics chip is stuck). */
    public void hide(String name) { onGl(() -> drop(name), WAIT_MS); }

    /** The picture that is there now, as the camera gives it; null if there is none yet. Not for the screen's thread. */
    public Bitmap original() {
        Bitmap[] out = new Bitmap[1];
        onGl(() -> { if (ready && gotPicture) out[0] = read(); }, WAIT_MS);
        return out[0];
    }

    public void release() {
        if (released) return;
        released = true;
        onGl(this::close, WAIT_MS);
        thread.quitSafely();
    }

    /** On the drawing thread; waits for it, but never for ever. */
    private void onGl(Runnable r, long waitMs) {
        if (Thread.currentThread() == thread) { r.run(); return; }
        CountDownLatch done = new CountDownLatch(1);
        if (!gl.post(() -> { try { r.run(); } catch (RuntimeException e) { AppLog.e(TAG, camera, e); } finally { done.countDown(); } })) return;
        try {
            if (!done.await(waitMs, TimeUnit.MILLISECONDS)) AppLog.w(TAG, camera + ": the graphics chip takes long");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ==================== everything below runs on the drawing thread ====================

    private void draw(boolean newPicture) {
        if (!ready || released) return;
        long t0 = System.nanoTime();
        try {
            EGL14.eglMakeCurrent(display, nowhere, nowhere, egl);
            if (newPicture) {
                input.updateTexImage();
                input.getTransformMatrix(turn);
                boolean turned = Math.abs(turn[0]) < 0.5f && Math.abs(turn[1]) > 0.5f;     // a camera that is mounted on its side
                if (turned != gridsTurned) { gridsTurned = turned; gridsOld = true; }
                gotPicture = true;
            }
            if (!gotPicture || places.isEmpty()) return;
            if (newPicture && (recorderStarts || (t0 < restUntil && !mirror))) return;
            if (gridsOld) makeGrids();
            softened = false;
            boolean any = false;
            for (Iterator<Map.Entry<String, Place>> it = places.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Place> e = it.next();
                Place p = e.getValue();
                if (p.inSight != null && !p.inSight.getAsBoolean()) continue;
                if (p.egl == EGL14.EGL_NO_SURFACE && !connect(e.getKey(), p)) {
                    if (!p.surface.isValid() || p.tries > 100) it.remove();
                    continue;
                }
                if (!EGL14.eglMakeCurrent(display, p.egl, p.egl, egl) || !paint(p)) {
                    AppLog.d(TAG, camera + ": " + e.getKey() + " is gone (0x" + Integer.toHexString(EGL14.eglGetError()) + ")");
                    disconnect(p);
                    it.remove();
                    continue;
                }
                any = true;
            }
            long now = System.nanoTime();
            if (now - t0 > LONG_NS) restUntil = now + Math.min(REST_NS, now - t0);
            if (any && newPicture) count(now - t0);
        } catch (RuntimeException e) {
            AppLog.e(TAG, camera + ": drawing failed", e);
        }
    }

    /** The place may still be held for a moment by whoever drew there before: tried again with the next picture. */
    private boolean connect(String name, Place p) {
        p.tries++;
        if (!p.surface.isValid()) return false;
        EGLSurface s = null;
        try { s = EGL14.eglCreateWindowSurface(display, config, p.surface, new int[]{EGL14.EGL_NONE}, 0); } catch (RuntimeException ignored) { }
        if (s == null || s == EGL14.EGL_NO_SURFACE) {
            int why = EGL14.eglGetError();
            if (p.tries == 1 || p.tries == 100) AppLog.w(TAG, camera + ": " + name + " can't be drawn to yet (0x" + Integer.toHexString(why) + ")");
            return false;
        }
        p.egl = s;
        EGL14.eglMakeCurrent(display, s, s, egl);
        EGL14.eglSwapInterval(display, 0);      // never wait for the screen: the camera's pictures must be taken over
        AppLog.d(TAG, camera + ": drawing to " + name);
        return true;
    }

    private boolean paint(Place p) {
        int[] w = new int[1], h = new int[1];
        EGL14.eglQuerySurface(display, p.egl, EGL14.EGL_WIDTH, w, 0);
        EGL14.eglQuerySurface(display, p.egl, EGL14.EGL_HEIGHT, h, 0);
        boolean all = every && !plain && p.purpose == StraightRules.WATCH;
        if (all && !softened) { soften(); softened = true; }
        paint(all ? everyProgram : program, buffers[plain ? 3 : p.purpose == StraightRules.MIRROR ? 2 : 1], w[0] > 0 ? w[0] : width, h[0] > 0 ? h[0] : height);
        return EGL14.eglSwapBuffers(display, p.egl);
    }

    /** The backdrop's colours: the picture made small, slowly following (a passing car doesn't make it flash), then out of focus. */
    private void soften() {
        long now = System.nanoTime();
        float share = smallNs == 0 ? 1 : Math.min(1, (now - smallNs) / 5e8f);
        smallNs = now;
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(smallProgram.id);
        GLES20.glUniform1f(smallProgram.uNew, share);
        GLES20.glUniformMatrix4fv(smallProgram.uTurnTo, 1, false, turn, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, smallAt[0]);
        fields(smallProgram, buffers[3], SOFT_W, SOFT_H);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glUseProgram(softProgram.id);
        for (int i = 1; i <= 2; i++) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, smallAt[i]);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, small[i - 1]);
            GLES20.glUniform1i(softProgram.uSoft, 1);
            GLES20.glUniform2f(softProgram.uStep, i == 1 ? 1f / SOFT_W : 0, i == 2 ? 1f / SOFT_H : 0);
            fields(softProgram, buffers[3], SOFT_W, SOFT_H);
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    private void prepareEvery() {
        if (everyProgram != null) return;
        Program made = new Program(FRAGMENT_EVERY);
        smallProgram = new Program(FRAGMENT_SMALL);
        softProgram = new Program(FRAGMENT_SOFT);
        GLES20.glGenTextures(3, small, 0);
        GLES20.glGenFramebuffers(3, smallAt, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        for (int i = 0; i < 3; i++) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, small[i]);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SOFT_W, SOFT_H, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, smallAt[i]);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, small[i], 0);
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        everyProgram = made;
    }

    private void paint(Program program, int grid, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program.id);
        if (program == everyProgram) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, small[2]);
            GLES20.glUniform1i(program.uSoft, 1);
            GLES20.glUniform1f(program.uShape, (float) shape());
        }
        fields(program, grid, w, h);
    }

    /** Draws the grid's fields with a program that is in use already. */
    private void fields(Program program, int grid, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glUniform1i(program.uPicture, 0);
        GLES20.glUniformMatrix4fv(program.uTurn, 1, false, turn, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, grid);
        GLES20.glEnableVertexAttribArray(program.aPlace);
        GLES20.glVertexAttribPointer(program.aPlace, 2, GLES20.GL_FLOAT, false, StraightView.FLOATS * 4, 0);
        if (program.aFrom >= 0) {        // the programs that make the backdrop don't use it
            GLES20.glEnableVertexAttribArray(program.aFrom);
            GLES20.glVertexAttribPointer(program.aFrom, 2, GLES20.GL_FLOAT, false, StraightView.FLOATS * 4, 8);
        }
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[0]);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, triangleCount, GLES20.GL_UNSIGNED_SHORT, 0);
    }

    private double shape() { return gridsTurned ? width / (double) height : height / (double) width; }

    private void makeGrids() {
        gridsOld = false;
        StraightSettings s = new StraightSettings(context);
        double shape = shape();
        float[] watch = s.grid(camera, StraightRules.WATCH, shape);
        every = StraightView.leaves(watch);
        if (every) try { prepareEvery(); } catch (RuntimeException e) {
            AppLog.e(TAG, camera + ": no backdrop here, black around the picture", e);
            every = false;
        }
        fill(1, watch);
        fill(2, s.grid(camera, StraightRules.MIRROR, shape));
        fill(3, StraightView.plainGrid());
    }

    private void fill(int which, float[] g) {
        FloatBuffer b = ByteBuffer.allocateDirect(g.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(g).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[which]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, g.length * 4, b, GLES20.GL_STATIC_DRAW);
    }

    private Bitmap read() {
        int w = gridsTurned ? height : width, h = gridsTurned ? width : height;
        EGL14.eglMakeCurrent(display, nowhere, nowhere, egl);
        if (gridsOld) makeGrids();
        int[] t = new int[1], f = new int[1];
        GLES20.glGenTextures(1, t, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0]);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glGenFramebuffers(1, f, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t[0], 0);
        Bitmap b = null;
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
            paint(program, buffers[3], w, h);
            ByteBuffer px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
            Bitmap down = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);      // read from the bottom up
            down.copyPixelsFromBuffer(px);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(1, -1);
            b = Bitmap.createBitmap(down, 0, 0, w, h, m, false);
            if (b != down) down.recycle();
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glDeleteFramebuffers(1, f, 0);
        GLES20.glDeleteTextures(1, t, 0);
        return b;
    }

    /** One line after ten seconds and then every five minutes: how long the drawing keeps this thread busy. */
    private void count(long ns) {
        long now = System.nanoTime();
        if (logAt == 0) logAt = now + 10_000_000_000L;
        drawn++;
        spentNs += ns;
        worstNs = Math.max(worstNs, ns);
        if (now < logAt) return;
        AppLog.i(TAG, String.format(Locale.ROOT, "%s: %d pictures straightened, %.2f ms each, at most %.1f ms", camera, drawn, spentNs / 1e6 / drawn, worstNs / 1e6));
        drawn = spentNs = worstNs = 0;
        logAt = now + 300_000_000_000L;
    }

    private void drop(String name) { Place p = places.remove(name); if (p != null) { disconnect(p); urgent(); } }

    /** The window at the turn signal is on the screen: its thread goes before other work, so that the pictures come evenly. */
    private void urgent() {
        boolean m = false;
        for (Place p : places.values()) m |= p.purpose == StraightRules.MIRROR;
        if (m == mirror) return;
        mirror = m;
        try { android.os.Process.setThreadPriority(m ? android.os.Process.THREAD_PRIORITY_DISPLAY : android.os.Process.THREAD_PRIORITY_DEFAULT); } catch (RuntimeException ignored) { }
    }

    private void disconnect(Place p) {
        if (p.egl == EGL14.EGL_NO_SURFACE) return;
        EGL14.eglMakeCurrent(display, nowhere, nowhere, egl);
        EGL14.eglDestroySurface(display, p.egl);
        p.egl = EGL14.EGL_NO_SURFACE;
    }

    private void open() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        must(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, v, 0, v, 1), "display");
        EGLConfig[] c = new EGLConfig[1];
        int[] n = new int[1];
        must(EGL14.eglChooseConfig(display, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE}, 0, c, 0, 1, n, 0) && n[0] > 0, "config");
        config = c[0];
        egl = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        must(egl != null && egl != EGL14.EGL_NO_CONTEXT, "context");
        nowhere = EGL14.eglCreatePbufferSurface(display, config, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        must(nowhere != null && nowhere != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, nowhere, nowhere, egl), "surface");

        program = new Program(FRAGMENT);

        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        texture = t[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        GLES20.glGenBuffers(buffers.length, buffers, 0);
        short[] tri = StraightView.triangles();
        triangleCount = tri.length;
        ShortBuffer b = ByteBuffer.allocateDirect(tri.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        b.put(tri).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[0]);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, tri.length * 2, b, GLES20.GL_STATIC_DRAW);
        int err = GLES20.glGetError();
        must(err == GLES20.GL_NO_ERROR, "0x" + Integer.toHexString(err));
    }

    private static final class Program {
        final int id, aPlace, aFrom, uTurn, uPicture, uTurnTo, uNew, uSoft, uStep, uShape;      // -1 = it has no such thing, and setting it does nothing

        Program(String fragment) {
            id = GLES20.glCreateProgram();
            GLES20.glAttachShader(id, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
            GLES20.glAttachShader(id, shader(GLES20.GL_FRAGMENT_SHADER, fragment));
            GLES20.glLinkProgram(id);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0);
            must(ok[0] == GLES20.GL_TRUE, "program: " + GLES20.glGetProgramInfoLog(id));
            aPlace = GLES20.glGetAttribLocation(id, "aPlace");
            aFrom = GLES20.glGetAttribLocation(id, "aFrom");
            uTurn = GLES20.glGetUniformLocation(id, "uTurn");
            uPicture = GLES20.glGetUniformLocation(id, "uPicture");
            uTurnTo = GLES20.glGetUniformLocation(id, "uTurnTo");
            uNew = GLES20.glGetUniformLocation(id, "uNew");
            uSoft = GLES20.glGetUniformLocation(id, "uSoft");
            uStep = GLES20.glGetUniformLocation(id, "uStep");
            uShape = GLES20.glGetUniformLocation(id, "uShape");
        }
    }

    private static int shader(int kind, String source) {
        int s = GLES20.glCreateShader(kind);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        must(ok[0] != 0, "shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static void must(boolean ok, String what) { if (!ok) throw new IllegalStateException(what + " (0x" + Integer.toHexString(EGL14.eglGetError()) + ")"); }

    private void close() {
        ready = false;
        for (Place p : places.values()) disconnect(p);
        places.clear();
        if (input != null) { input.setOnFrameAvailableListener(null); input.release(); input = null; }
        if (inputSurface != null) { inputSurface.release(); inputSurface = null; }
        if (display == EGL14.EGL_NO_DISPLAY) return;
        // the display itself belongs to the whole app (the recorder draws too): it is only let go of, everything else is deleted
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (nowhere != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, nowhere);
        if (egl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, egl);      // with its textures, buffers and program
        EGL14.eglReleaseThread();
        EGL14.eglTerminate(display);
        display = EGL14.EGL_NO_DISPLAY;
        egl = EGL14.EGL_NO_CONTEXT;
        nowhere = EGL14.EGL_NO_SURFACE;
    }
}
