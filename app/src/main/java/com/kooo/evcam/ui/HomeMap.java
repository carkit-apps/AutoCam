package com.kooo.evcam.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A small map with one place on it: the point, how exact the GPS was, and the circle that counts as home. Made to be
 * copied into another app as it is (Carkit): one class, no library, no WebView, no resources.
 *
 * It fetches the few OpenStreetMap tiles it shows over HTTPS, straight into memory. Nothing is written to storage, there
 * is no cache, and {@link #close()} (also called when the view leaves its window) stops what is still loading and frees
 * the pictures. Nothing is fetched before {@link #load} is called: call it on a tap only, and say that the map comes from
 * openstreetmap.org, which sees roughly which area is asked for.
 *
 * The tile server's rules are kept: a User-Agent with the app's name, few tiles, "© OpenStreetMap contributors" shown.
 */
public final class HomeMap extends View {
    public static final String SOURCE = "https://tile.openstreetmap.org/%d/%d/%d.png";
    public static final String CREDIT = "© OpenStreetMap contributors";
    static final int TILE = 256, MAX_ZOOM = 18, MIN_ZOOM = 3;
    /** Never more tiles than this for one map. */
    static final int MAX_TILES = 16;

    /** What became of the loading: how many of the tiles came. */
    public interface Loaded { void done(int got, int wanted); }

    private final String userAgent;
    private final float density;
    private final boolean night;
    private double lat = Double.NaN, lon;
    private float accuracyM, radiusM;
    private int zoom;
    private float scale;                              // screen pixels per tile pixel
    private final Map<Long, Bitmap> tiles = new HashMap<>();
    private ExecutorService net;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean closed = true;
    private Loaded listener;
    private int wanted, finished, got;
    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** userAgent: the app's name and version, e.g. "AutoCam/1.1.0 (Android; home map)". Nothing about the person or the car. */
    public HomeMap(Context c, String userAgent) {
        super(c);
        this.userAgent = userAgent;
        density = c.getResources().getDisplayMetrics().density;
        night = (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (night) {
            ColorMatrix m = new ColorMatrix();
            m.setScale(0.72f, 0.72f, 0.76f, 1f);
            tilePaint.setColorFilter(new ColorMatrixColorFilter(m));
        }
        line.setStyle(Paint.Style.STROKE);
        text.setTextSize(20 * density);
        setContentDescription("Map with the home place");
    }

    /** Whether the car has a working internet connection now. */
    public static boolean online(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Fetches the map around this place. Call once the view has its size (or before: it waits for it). */
    public void load(double lat, double lon, float accuracyM, float radiusM, Loaded listener) {
        this.lat = lat;
        this.lon = lon;
        this.accuracyM = Float.isNaN(accuracyM) ? 0 : accuracyM;
        this.radiusM = radiusM;
        this.listener = listener;
        closed = false;
        if (getWidth() > 0) fetch(); else post(this::fetch);
    }

    private void fetch() {
        if (closed || getWidth() == 0 || net != null) return;
        scale = Math.max(1f, 2f * density);           // each tile twice as large: names readable at arm's length, few tiles
        zoom = zoomFor(lat, Math.max(radiusM, accuracyM), Math.min(getWidth(), getHeight()), scale);
        List<int[]> need = tilesFor(lat, lon, zoom, getWidth(), getHeight(), scale);
        wanted = need.size();
        net = Executors.newFixedThreadPool(2, r -> new Thread(r, "HomeMap"));
        for (int[] t : need) {
            net.execute(() -> {
                Bitmap b = closed ? null : tile(zoom, t[0], t[1]);
                ui.post(() -> {
                    if (closed) { if (b != null) b.recycle(); return; }
                    finished++;
                    if (b != null) { got++; tiles.put(key(t[0], t[1]), b); }
                    invalidate();
                    if (finished == wanted) {
                        net.shutdown();
                        if (listener != null) listener.done(got, wanted);
                    }
                });
            });
        }
    }

    private Bitmap tile(int z, int x, int y) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(String.format(Locale.ROOT, SOURCE, z, x, y)).openConnection();
            c.setUseCaches(false);
            c.setConnectTimeout(8_000);
            c.setReadTimeout(8_000);
            c.setRequestProperty("User-Agent", userAgent);
            if (c.getResponseCode() != 200) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && !closed) {
                    out.write(buf, 0, n);
                    if (out.size() > 1_000_000) return null;   // no map tile is this large
                }
            }
            byte[] png = out.toByteArray();
            return closed ? null : BitmapFactory.decodeByteArray(png, 0, png.length);
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Stops the loading and frees every picture. The map is empty after it. */
    public void close() {
        closed = true;
        ui.removeCallbacksAndMessages(null);
        if (net != null) net.shutdownNow();
        net = null;
        for (Bitmap b : tiles.values()) b.recycle();
        tiles.clear();
        lat = Double.NaN;
        listener = null;
        invalidate();
    }

    /** For the tests: how many pictures it holds. */
    public int held() { return tiles.size(); }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        close();
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(night ? 0xFF2A3038 : 0xFFDDE3E8);
        if (Double.isNaN(lat)) return;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        double px = tileX(lon, zoom) * TILE, py = tileY(lat, zoom) * TILE;
        RectF r = new RectF();
        for (Map.Entry<Long, Bitmap> e : tiles.entrySet()) {
            int x = (int) (e.getKey() >> 32), y = (int) (long) e.getKey();
            float l = cx + (float) ((x * (double) TILE - px) * scale), t = cy + (float) ((y * (double) TILE - py) * scale);
            r.set(l, t, l + TILE * scale, t + TILE * scale);
            c.drawBitmap(e.getValue(), null, r, tilePaint);
        }
        float ppm = scale / (float) metresPerPixel(lat, zoom);
        circle(c, cx, cy, radiusM * ppm, 0x2E2F6FD0, 0xFF2F6FD0, 4 * density);
        if (accuracyM > 0) circle(c, cx, cy, accuracyM * ppm, 0x33E53935, 0xCCE53935, 2 * density);
        fill.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, 13 * density, fill);
        fill.setColor(0xFFE53935);
        c.drawCircle(cx, cy, 9 * density, fill);
        float w = text.measureText(CREDIT), h = 30 * density;
        fill.setColor(0xCCFFFFFF);
        c.drawRect(getWidth() - w - 20 * density, getHeight() - h, getWidth(), getHeight(), fill);
        text.setColor(0xFF22272C);
        c.drawText(CREDIT, getWidth() - w - 10 * density, getHeight() - 9 * density, text);
    }

    private void circle(Canvas c, float x, float y, float radius, int inside, int edge, float width) {
        fill.setColor(inside);
        c.drawCircle(x, y, radius, fill);
        line.setColor(edge);
        line.setStrokeWidth(width);
        c.drawCircle(x, y, radius, line);
    }

    // ---- the maths of the usual web map (Web Mercator), without Android so they can be tested at the desk

    static long key(int x, int y) { return ((long) x << 32) | (y & 0xFFFFFFFFL); }

    static double tileX(double lon, int z) { return (lon + 180.0) / 360.0 * (1 << z); }

    static double tileY(double lat, int z) {
        double a = Math.toRadians(Math.max(-85.0511, Math.min(85.0511, lat)));
        return (1 - Math.log(Math.tan(a) + 1 / Math.cos(a)) / Math.PI) / 2 * (1 << z);
    }

    /** Metres on the ground for one pixel of a tile. */
    static double metresPerPixel(double lat, int z) { return 40_075_016.686 * Math.cos(Math.toRadians(lat)) / TILE / (1 << z); }

    /** The closest zoom at which a circle of this radius, with some street around it, fits into the smaller side. */
    static int zoomFor(double lat, float radiusM, int sidePx, float scale) {
        for (int z = MAX_ZOOM; z > MIN_ZOOM; z--) {
            if (2.4 * Math.max(20, radiusM) / metresPerPixel(lat, z) * scale <= sidePx) return z;
        }
        return MIN_ZOOM;
    }

    /** The tiles { x, y } that cover a view of this size around the place. */
    static List<int[]> tilesFor(double lat, double lon, int z, int w, int h, float scale) {
        double px = tileX(lon, z) * TILE, py = tileY(lat, z) * TILE;
        double hw = w / 2.0 / scale, hh = h / 2.0 / scale;
        int n = 1 << z;
        int x0 = (int) Math.floor((px - hw) / TILE), x1 = (int) Math.floor((px + hw) / TILE);
        int y0 = Math.max(0, (int) Math.floor((py - hh) / TILE)), y1 = Math.min(n - 1, (int) Math.floor((py + hh) / TILE));
        List<int[]> out = new ArrayList<>();
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            if (x < 0 || x >= n) continue;             // the edge of the world: left empty
            if (out.size() < MAX_TILES) out.add(new int[]{x, y});
        }
        return out;
    }
}
