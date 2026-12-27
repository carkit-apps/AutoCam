package com.kooo.evcam.transfer;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.ui.Words;
import com.kooo.evcam.ui.media.MediaGroup;

import java.io.File;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import fi.iki.elonen.NanoHTTPD;

/**
 * AutoCam 1.1.0: a small web page for the phone, with the chosen videos or photos to save. It runs only while the box
 * "Copy to phone" is open, listens on one address only, and answers only who has the one-time key of the QR code (in
 * the address, then in a cookie). Nothing else of the car's storage can be reached: files are asked for by number.
 */
public final class PhoneServer extends NanoHTTPD {
    private static final String TAG = "PhoneServer";

    /** Called on the server's threads. */
    public interface Listener {
        void onOpened();
        void onSending(File f);
        void onSent(File f);
    }

    private final List<File> files;
    private final boolean video;
    private final Listener listener;
    private final String token;

    public PhoneServer(String address, List<File> files, boolean video, Listener listener) {
        super(address, 0);
        this.files = new ArrayList<>(files);
        this.video = video;
        this.listener = listener;
        byte[] b = new byte[12];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xFF));
        token = sb.toString();
    }

    public String url(String address) { return "http://" + address + ":" + getListeningPort() + "/?t=" + token; }

    @Override public Response serve(IHTTPSession s) {
        String uri = s.getUri();
        AppLog.i(TAG, "Request: " + s.getMethod() + " " + (uri.startsWith("/f/") ? "/f/…" : uri));   // never the key in the log
        String given = null, cookie = null;
        try { given = s.getParms().get("t"); } catch (RuntimeException ignored) { }
        try { cookie = s.getCookies().read("autocam_t"); } catch (RuntimeException ignored) { }
        if (token.equals(given)) s.getCookies().set("autocam_t", token, 1);
        else if (!token.equals(cookie)) return text(Response.Status.FORBIDDEN, "Scan the QR code on the car's screen.");
        if (!Method.GET.equals(s.getMethod())) return text(Response.Status.METHOD_NOT_ALLOWED, "Not possible.");
        if ("/".equals(uri)) {
            listener.onOpened();
            Response r = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page());
            r.addHeader("Cache-Control", "no-store");
            return r;
        }
        if (uri.startsWith("/f/")) {
            int n = -1;
            try { n = Integer.parseInt(uri.substring(3).split("/")[0]); } catch (NumberFormatException ignored) { }
            if (n >= 0 && n < files.size()) return file(files.get(n), s.getHeaders().get("range"), "1".equals(s.getParms().get("show")));
        }
        return text(Response.Status.NOT_FOUND, "This is not there any more.");
    }

    private static Response text(Response.Status s, String t) { return newFixedLengthResponse(s, "text/plain; charset=utf-8", t); }

    /** {first, last} of an HTTP range for a file of that size, or null when there is none or it makes no sense. */
    static long[] range(String header, long size) {
        if (header == null || !header.startsWith("bytes=") || header.contains(",")) return null;
        String[] p = header.substring(6).trim().split("-", -1);
        if (p.length != 2) return null;
        try {
            long a, b;
            if (p[0].isEmpty()) { long n = Long.parseLong(p[1]); a = Math.max(0, size - n); b = size - 1; }
            else { a = Long.parseLong(p[0]); b = p[1].isEmpty() ? size - 1 : Math.min(size - 1, Long.parseLong(p[1])); }
            return a < 0 || a > b || a >= size ? null : new long[]{a, b};
        } catch (NumberFormatException e) { return null; }
    }

    private Response file(File f, String rangeHeader, boolean show) {
        long size = f.length();
        long[] r = range(rangeHeader, size);
        long from = r == null ? 0 : r[0], to = r == null ? size - 1 : r[1];
        try {
            FileInputStream in = new FileInputStream(f);
            in.getChannel().position(from);
            boolean save = !show;
            if (save) listener.onSending(f);
            InputStream body = new FilterInputStream(in) {
                long sent = from;
                @Override public int read(byte[] b, int o, int n) throws IOException {
                    int got = super.read(b, o, n);
                    if (got > 0) { sent += got; if (save && sent >= size) { sent = Long.MIN_VALUE; listener.onSent(f); } }
                    return got;
                }
            };
            String type = f.getName().toLowerCase(Locale.ROOT).endsWith(".mp4") ? "video/mp4" : f.getName().toLowerCase(Locale.ROOT).endsWith(".png") ? "image/png" : "image/jpeg";
            Response x = newFixedLengthResponse(r == null ? Response.Status.OK : Response.Status.PARTIAL_CONTENT, type, body, to - from + 1);
            x.addHeader("Accept-Ranges", "bytes");
            if (r != null) x.addHeader("Content-Range", "bytes " + from + "-" + to + "/" + size);
            if (save) x.addHeader("Content-Disposition", "attachment; filename=\"" + f.getName().replace("\"", "") + "\"");
            return x;
        } catch (IOException e) {
            AppLog.w(TAG, "Can't read " + f.getName() + ": " + e.getMessage());
            return text(Response.Status.NOT_FOUND, "This file can't be read any more.");
        }
    }

    // ---- the page on the phone

    private String page() {
        StringBuilder h = new StringBuilder("<!DOCTYPE html><html lang=en><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>AutoCam</title><style>"
                + ":root{--bg:#dfe5ec;--card:#fff;--text:#15181c;--dim:#5b6570;--line:#e3e7ed;--accent:#2f6fd0}"
                + "@media(prefers-color-scheme:dark){:root{--bg:#111418;--card:#1e2329;--text:#eef1f4;--dim:#9aa4af;--line:#2c333b;--accent:#5c97ee}}"
                + "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:17px/1.4 system-ui,sans-serif;padding:20px 16px 40px}main{max-width:640px;margin:auto}"
                + "h1{font-size:24px;margin:4px 4px 2px}p{color:var(--dim);margin:0 4px 18px;font-size:15px}h2{font-size:15px;color:var(--dim);font-weight:600;margin:20px 4px 8px}"
                + "section{background:var(--card);border-radius:18px;overflow:hidden}.r{display:flex;align-items:center;gap:12px;padding:12px 14px;border-top:1px solid var(--line)}.r:first-child{border-top:0}"
                + ".n{flex:1;min-width:0}.n b{display:block;font-weight:600}.n span{color:var(--dim);font-size:14px}"
                + "a{color:var(--accent);text-decoration:none;font-weight:600;padding:12px 14px;border-radius:14px;white-space:nowrap}a.s{background:var(--accent);color:#fff}"
                + "</style></head><body><main><h1>From your car</h1><p>");
        h.append(files.size() == 1 ? (video ? "1 video. " : "1 photo. ") : files.size() + (video ? " videos. " : " photos. "))
                .append("Keep the code open on the car's screen until everything is saved.</p>");
        String day = "";
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            MediaGroup g = MediaGroup.group(new File[]{f}).get(0);
            String when = MediaGroup.dayName(g.at, System.currentTimeMillis()) + ", " + MediaGroup.clock(g.at);
            if (!when.equals(day)) {
                if (!day.isEmpty()) h.append("</section>");
                h.append("<h2>").append(esc(when)).append("</h2><section>");
                day = when;
            }
            String cam = g.files.keySet().iterator().next();
            String name = MediaGroup.cameraName(cam);
            h.append("<div class=r><div class=n><b>").append(esc(name)).append("</b><span>").append(Words.size(f.length())).append("</span></div><a href='/f/").append(i).append("/?show=1'>")
                    .append(video ? "Play" : "View").append("</a><a class=s download href='/f/").append(i).append("/").append(esc(f.getName())).append("'>Save</a></div>");
        }
        return h.append("</section></main></body></html>").toString();
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;"); }
}
