package com.kooo.evcam.transfer;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.R;
import com.kooo.evcam.ui.Words;
import com.kooo.evcam.ui.kit.Kit;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** AutoCam 1.1.0: "Copy to phone": a code to scan, and how far the copying is. The server stops when the box closes. */
public final class PhoneCopy {
    private static final String TAG = "PhoneCopy";

    private static final class Net {
        final String address, name, tell;
        Net(String a, String n, String t) { address = a; name = n; tell = t; }
    }

    private final Activity act;
    private final Kit k;
    private final List<File> files;
    private final boolean video;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Set<String> sent = new HashSet<>();
    private List<Net> nets = new ArrayList<>();
    private Net net;
    private PhoneServer server;
    private Kit.Box box;
    private ImageView code;
    private TextView stepWifi, address, state;
    private View other;

    public PhoneCopy(Activity act, Kit k, List<File> files, boolean video) { this.act = act; this.k = k; this.files = files; this.video = video; }

    public void show() {
        nets = networks(act);
        long bytes = 0;
        for (File f : files) bytes += f.length();
        String what = files.size() == 1 ? (video ? "1 video" : "1 photo") : files.size() + (video ? " videos" : " photos");
        box = k.box("Copy " + what + " to your phone", false);
        if (nets.isEmpty()) {
            box.paragraph("The car isn't on Wi-Fi now. Connect the car and your phone to the same Wi-Fi, then try again.");
            appButton();
            box.button("Close", 1, box.dialog::dismiss);
            box.show();
            return;
        }
        LinearLayout l = k.horizontal();
        l.setGravity(Gravity.TOP);
        FrameLayout white = new FrameLayout(act);
        white.setBackground(k.round(R.color.kit_code_paper, 24));
        code = new ImageView(act);
        code.setContentDescription("Code to scan");
        white.addView(code, new FrameLayout.LayoutParams(k.dp(360), k.dp(360), Gravity.CENTER));
        l.addView(white, new LinearLayout.LayoutParams(k.dp(400), k.dp(400)));
        LinearLayout r = k.vertical();
        stepWifi = step(r, 1, "");
        step(r, 2, "Scan the code with your phone's camera and open the page.");
        step(r, 3, "Tap Save next to what you want to keep.");
        address = k.text("", Kit.SMALL, R.color.kit_dim);
        address.setPadding(k.dp(72), k.dp(4), 0, 0);
        address.setTextIsSelectable(true);
        r.addView(address);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        rp.setMarginStart(k.dp(48));
        l.addView(r, rp);
        box.body.addView(l);
        state = k.title("", 28);
        state.setPadding(k.dp(8), k.dp(28), 0, 0);
        box.body.addView(state);
        if (nets.size() > 1) other = box.button("Other network", 0, this::pickNet);
        appButton();
        box.button("Done", 1, box.dialog::dismiss);
        box.dialog.setCanceledOnTouchOutside(false);
        box.dialog.setOnDismissListener(d -> stop());
        // the server never outlives the page: the app leaves the front, the box closes
        if (act instanceof LifecycleOwner) {
            ((LifecycleOwner) act).getLifecycle().addObserver(new LifecycleEventObserver() {
                @Override public void onStateChanged(LifecycleOwner o, Lifecycle.Event e) {
                    if (e != Lifecycle.Event.ON_STOP && e != Lifecycle.Event.ON_DESTROY) return;
                    o.getLifecycle().removeObserver(this);
                    if (box.dialog.isShowing()) box.dialog.dismiss();
                }
            });
        }
        box.show();
        box.dialog.setCanceledOnTouchOutside(false);
        use(nets.get(0));
    }

    private TextView step(LinearLayout into, int n, String text) {
        LinearLayout l = k.horizontal();
        l.setGravity(Gravity.TOP);
        l.setPadding(0, 0, 0, k.dp(22));
        TextView no = k.title(String.valueOf(n), 26);
        no.setGravity(Gravity.CENTER);
        no.setBackground(k.oval(R.color.kit_badge));
        l.addView(no, new LinearLayout.LayoutParams(k.dp(48), k.dp(48)));
        TextView t = k.text(text, 28, R.color.kit_text);
        t.setPadding(0, k.dp(4), 0, 0);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        p.setMarginStart(k.dp(24));
        l.addView(t, p);
        into.addView(l);
        return t;
    }

    // ---- the server

    private void use(Net n) {
        stop();
        net = n;
        PhoneServer s = new PhoneServer(n.address, files, video, new PhoneServer.Listener() {
            @Override public void onOpened() { tell("Your phone has opened the page."); }
            @Override public void onSending(File f) { tell("Sending " + name(f) + "…"); }
            @Override public void onSent(File f) {
                synchronized (sent) { sent.add(f.getName()); }
                tell(sent.size() >= files.size() ? "Everything is on your phone." : sent.size() + " of " + files.size() + " saved.");
            }
        });
        try {
            s.start();
        } catch (Exception e) {
            AppLog.e(TAG, "The server for the phone could not start", e);
            tell("The car couldn't open the page for your phone. Close this and try again.");
            return;
        }
        server = s;
        String url = s.url(n.address);
        Bitmap b = QrCodeGenerator.generateQRCode(url, k.dp(360), k.dp(360));
        code.setImageBitmap(b);
        Kit.put(stepWifi, n.tell);
        Kit.put(address, "Or type " + url);
        tell("Waiting for your phone…");
        AppLog.i(TAG, "Copy to phone: " + files.size() + " files offered");
    }

    private static String name(File f) {
        String n = f.getName();
        return "the " + (n.contains("_front") ? "front" : n.contains("_back") ? "rear" : n.contains("_left") ? "left" : "right") + " camera's file, " + Words.size(f.length());
    }

    private void tell(String t) { ui.post(() -> { if (state != null) Kit.put(state, t); }); }

    private void stop() {
        PhoneServer s = server;
        server = null;
        if (s != null) { s.stop(); AppLog.i(TAG, "Copy to phone: closed"); }
    }

    private void pickNet() {
        String[] names = new String[nets.size()];
        int now = 0;
        for (int i = 0; i < names.length; i++) { names[i] = nets.get(i).name; if (nets.get(i) == net) now = i; }
        k.listDialog("Which network is your phone on?", names, now, i -> use(nets.get(i)));
    }

    /** The car's Wi-Fi first, then a hotspot of the car. Not the car's inner networks, mobile data or a VPN. */
    static List<Net> networks(Context c) {
        List<Net> l = new ArrayList<>();
        WifiManager w = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiInfo wi = w == null ? null : w.getConnectionInfo();
        int ip = wi == null ? 0 : wi.getIpAddress();
        String mine = String.format(Locale.ROOT, "%d.%d.%d.%d", ip & 0xff, ip >> 8 & 0xff, ip >> 16 & 0xff, ip >> 24 & 0xff);
        String ssid = wi == null ? null : wi.getSSID();
        boolean named = ssid != null && ssid.startsWith("\"");
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = n.getName();
                if (!n.isUp() || !(name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") || name.startsWith("p2p"))) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String s = a.getHostAddress();
                    if (mine.equals(s)) l.add(0, new Net(s, named ? "The Wi-Fi " + ssid.replace("\"", "“").replaceFirst("“$", "”") : "The Wi-Fi the car is on",
                            named ? "Connect your phone to the same Wi-Fi as the car: " + ssid.substring(1, ssid.length() - 1) + "." : "Connect your phone to the same Wi-Fi as the car."));
                    else l.add(new Net(s, "The car's own hotspot", "Connect your phone to the car's own hotspot."));
                }
            }
        } catch (Exception e) { AppLog.w(TAG, "Networks: " + e.getMessage()); }
        return l;
    }

    // ---- another app instead

    private void appButton() {
        Intent probe = new Intent(Intent.ACTION_SEND_MULTIPLE).setType(video ? "video/mp4" : "image/jpeg");
        if (act.getPackageManager().queryIntentActivities(probe, 0).isEmpty()) return;     // nothing on this car takes it
        box.button("Use another app", 0, this::otherApp);
    }

    private void otherApp() {
        ArrayList<Uri> uris = new ArrayList<>();
        try {
            for (File f : files) uris.add(FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", f));
            Intent i = files.size() == 1 ? new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.get(0))
                    : new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            i.setType(video ? "video/mp4" : "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            box.dialog.dismiss();
            act.startActivity(Intent.createChooser(i, "Send with"));
        } catch (RuntimeException e) {
            AppLog.w(TAG, "Other app: " + e.getMessage());
            k.snackbar("Other apps can't read files from the USB stick. Copy them to your phone with the code.");
        }
    }
}
