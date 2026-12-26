package com.kooo.evcam.ui.pages;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Switch;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.StorageCleanupManager;
import com.kooo.evcam.StorageHelper;
import com.kooo.evcam.UsbFootageMigrator;
import com.kooo.evcam.ui.Words;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Where the videos go, how much room they may take, and what happens when it is full. */
public final class StoragePage extends Section {
    private static final int NO_LIMIT = 100_000;
    static final int[] VIDEO_GB = {5, 10, 15, 20, 25, 30, 40, 50, 60, 80, 100, 150, 200, 300, 500, NO_LIMIT};
    private static final int[] PHOTO_GB = {1, 2, 5, 10, 20, 50, NO_LIMIT};
    private static final int[] RESERVE_GB = {1, 2, 3, 4, 5, 6, 8, 10, 15, 20};
    private static final int ID_CAR = 0x601, ID_STICK = 0x602;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Facts facts;
    private long readAt;

    private Kit.Hero head;
    private RadioGroup where;
    private Kit.Problem problem;
    private Kit.SubGroup stick;
    private Switch onlyStick, viaCar, moveOld;
    private Kit.Row inCar;
    private Button move;
    private Kit.SliderRow video, photo, reserve;
    private String moving = "";

    /** What was read from the drives, off the main thread. */
    private static final class Facts {
        boolean stickIn;
        long free, total, videos, photos;
        int carVideos, carPhotos;
        long carBytes;
    }

    public StoragePage(MainActivity act, Kit k) { super("storage", R.drawable.kit_storage, "Storage", act, k); }

    @Override protected View build() {
        LinearLayout p = page();

        LinearLayout c = k.card();
        where = k.segments(new String[]{"In the car", "USB stick"}, new int[]{ID_CAR, ID_STICK});
        k.onSegment(where, id -> { cfg.setStorageLocation(id == ID_STICK ? AppConfig.STORAGE_EXTERNAL_SD : AppConfig.STORAGE_INTERNAL); reread(); });
        head = k.featureHead(R.drawable.kit_storage, "Save videos and photos", null);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(k.dp(520), Kit.WRAP);
        wp.setMarginStart(k.dp(32));
        head.view.addView(where, wp);
        c.addView(head.view);
        problem = k.problem();
        c.addView(problem.view);
        ((LinearLayout.LayoutParams) problem.view.getLayoutParams()).bottomMargin = k.dp(12);
        stick = k.subGroup();
        onlyStick = k.toggle(on -> { cfg.setRecordOnlyWhenUsbDetected(on); refresh(); });
        Kit.Row only = k.child("Only record while the stick is in", "Without the stick nothing is recorded. Otherwise AutoCam saves in the car until the stick is back.", onlyStick);
        viaCar = k.toggle(on -> { cfg.setRelayWriteEnabled(on); refresh(); });
        Kit.Row via = k.child("Save in the car first", "Each video is copied to the stick when it is finished. Keeps a slow stick from spoiling recordings.", viaCar);
        moveOld = k.toggle(on -> { cfg.setAutoMoveLocalToUsbEnabled(on); refresh(); });
        Kit.Row old = k.child("Move videos from the car to the stick", "When a stick is put in, videos and photos saved in the car move to it.", moveOld);
        move = k.button("Move now", false, v -> moveNow());
        inCar = k.child("Now in the car", "", move);
        Kit.Row lost = k.link("Stick not found?", "See what AutoCam finds, or tell it where the stick is.", this::stickBox);
        lost.title.setTextSize(Kit.CHILD_TITLE);
        lost.sub.setTextSize(Kit.CHILD_SUB);
        k.children(stick, only.view, via.view, old.view, inCar.view, lost.view);
        c.addView(stick.view);
        p.addView(c);

        LinearLayout room = k.card();
        Kit.Row rt = k.row("Room for AutoCam", "When it is used up, the oldest videos make room for new ones.", null);
        k.tip(rt, "Room for AutoCam", "AutoCam records in a loop: as soon as the videos need more than the room you give them, the oldest ones are deleted. Copy a video you want to keep to your phone or computer.",
                "\"Always keep free\" comes first: if other apps fill up the car, AutoCam deletes its own old videos earlier.");
        room.addView(rt.view);
        Kit.SubGroup g = k.subGroup();
        video = k.slider("Videos", "", true, k.bar().steps(VIDEO_GB, null), v -> v >= NO_LIMIT ? "No limit" : v + Kit.NB + "GB", v -> { cfg.setVideoStorageLimitGb(v >= NO_LIMIT ? 0 : v); limits(); });
        photo = k.slider("Photos", "", true, k.bar().steps(PHOTO_GB, null), v -> v >= NO_LIMIT ? "No limit" : v + Kit.NB + "GB", v -> { cfg.setPhotoStorageLimitGb(v >= NO_LIMIT ? 0 : v); limits(); });
        reserve = k.slider("Always keep free", "For other apps, on the drive AutoCam saves to.", true, k.bar().steps(RESERVE_GB, null), v -> v + Kit.NB + "GB", v -> { cfg.setStorageReserveGb(v); refresh(); });
        k.children(g, video.view, photo.view, reserve.view);
        room.addView(g.view);
        p.addView(room, gapTop());
        return p;
    }

    private void limits() { act.restartStorageCleanupTask(); refresh(); }

    private void reread() { readAt = 0; refresh(); }

    // ==================== reading the drives ====================

    private void read() {
        long now = android.os.SystemClock.uptimeMillis();
        if (readAt != 0 && now - readAt < 10_000) return;
        readAt = now;
        Context ctx = act.getApplicationContext();
        io.execute(() -> {
            Facts f = new Facts();
            f.stickIn = StorageHelper.hasExternalSdCard(ctx);
            File dir = StorageHelper.getVideoDir(ctx, cfg.isUsingExternalSdCard() && f.stickIn);
            f.free = StorageHelper.getAvailableSpace(dir);
            f.total = StorageHelper.getTotalSpace(dir);
            StorageCleanupManager m = new StorageCleanupManager(ctx);
            f.videos = m.getVideoUsedSize();
            f.photos = m.getPhotoUsedSize();
            UsbFootageMigrator.FootageStats s = UsbFootageMigrator.getLocalFootageStats(ctx);
            f.carVideos = s.videoCount;
            f.carPhotos = s.photoCount;
            f.carBytes = s.totalBytes();
            act.runOnUiThread(() -> { facts = f; if (act.shell() != null && id.equals(act.shell().current())) refresh(); });
        });
    }

    @Override public void onShow() { readAt = 0; }

    @Override public void refresh() {
        read();
        boolean usb = cfg.isUsingExternalSdCard();
        k.checkRadio(where, usb ? ID_STICK : ID_CAR);
        boolean missing = usb && facts != null && !facts.stickIn;
        String place = usb && !missing ? "On the USB stick" : "In the car";
        k.hero(head, State.of(true, facts == null ? place : place + " · " + Words.size(facts.free) + " free of " + Words.size(facts.total), Kit.NEUTRAL));
        k.problem(problem, !missing ? "" : cfg.isRecordOnlyWhenUsbDetected() ? "No USB stick found, so nothing is recorded." : "No USB stick found. AutoCam saves in the car until one is in.", Kit.WARN, "");
        k.showGroup(stick, usb);
        k.check(onlyStick, cfg.isRecordOnlyWhenUsbDetected());
        k.check(viaCar, cfg.isRelayWriteEnabled());
        k.check(moveOld, cfg.isAutoMoveLocalToUsbEnabled());
        if (facts != null) {
            int n = facts.carVideos + facts.carPhotos;
            Kit.put(inCar.sub, !moving.isEmpty() ? moving : n == 0 ? "Nothing." : count(facts.carVideos, "video") + ", " + count(facts.carPhotos, "photo") + ", " + Words.size(facts.carBytes) + ".");
            Kit.shown(move, n > 0);
            Kit.usable(move, facts.stickIn && moving.isEmpty() && !UsbFootageMigrator.isMigrationRunning());
        }
        int v = cfg.getVideoStorageLimitGb(), ph = cfg.getPhotoStorageLimitGb();
        k.slide(video, v <= 0 ? NO_LIMIT : v);
        k.slide(photo, ph <= 0 ? NO_LIMIT : ph);
        k.slide(reserve, cfg.getStorageReserveGb());
        String used = facts == null ? "" : " " + Words.size(facts.videos) + " used now.";
        // what fits is the smaller of the room given here and what the drive really has
        long gb = 1024L * 1024 * 1024, limit = v <= 0 ? Long.MAX_VALUE : v * gb;
        long real = facts == null || facts.total <= 0 ? limit : facts.videos + Math.max(0, facts.free - cfg.getStorageReserveGb() * gb);
        boolean less = real < limit * 0.95;
        String drive = usb && !missing ? "the stick" : "the car";
        Kit.put(video.row.sub, (v <= 0 ? "Uses all of " + drive + " but the part that stays free" + (real == Long.MAX_VALUE ? "." : ": about " + hours(real) + " of driving.")
                : "Room for about " + hours(Math.min(limit, real)) + " of driving" + (less ? ": " + drive + " has no more free now." : ".")) + used);
        Kit.put(photo.row.sub, facts == null ? "" : Words.size(facts.photos) + " used now.");
    }

    private String hours(long bytes) {
        double h = bytes / (double) Math.max(1, VideoSize.bytes(cfg, 3600) * Math.max(1, cfg.getEnabledRecordingCameras().size()));
        return h >= 1.5 ? Math.round(h) + " hours" : h >= 0.95 ? "1 hour" : Math.round(h * 60) + " minutes";
    }

    private static String count(int n, String what) { return n + " " + what + (n == 1 ? "" : "s"); }

    // ==================== actions ====================

    private void moveNow() {
        moving = "Moving…";
        refresh();
        UsbFootageMigrator.migrateLocalFootageToUsb(act, new UsbFootageMigrator.MigrationCallback() {
            @Override public void onProgress(int current, int total, String fileName) { act.runOnUiThread(() -> { moving = "Moving " + current + " of " + total + "…"; refresh(); }); }
            @Override public void onComplete(int movedCount, long movedBytes, int failedCount) {
                act.runOnUiThread(() -> {
                    moving = "";
                    k.snackbar(failedCount == 0 ? count(movedCount, "file") + " moved to the stick." : count(movedCount, "file") + " moved, " + failedCount + " could not be moved.");
                    reread();
                });
            }
            @Override public void onError(String message) { act.runOnUiThread(() -> { moving = ""; k.snackbar("The files could not be moved. Is the stick full or write-protected?"); reread(); }); }
        });
    }

    private void stickBox() {
        io.execute(() -> {
            StringBuilder sb = new StringBuilder();
            for (String l : StorageHelper.getStorageDebugInfo(act)) sb.append(l).append('\n');
            boolean files = android.os.Environment.isExternalStorageManager(), in = StorageHelper.hasExternalSdCard(act);
            act.runOnUiThread(() -> {
                Kit.Box b = k.box(in ? "The stick is there" : "No USB stick found", false);
                b.paragraph(in ? "AutoCam can use it." : files ? "Put the stick into the car's USB data port, not one that only charges. FAT32 and exFAT sticks work."
                        : "AutoCam isn't allowed to use the stick yet. Allow \"All files\" on the page \"Permissions\".");
                Kit.Expander e = k.expander(R.drawable.kit_info, "What AutoCam sees", R.color.kit_dim);
                e.body.addView(k.code(sb.toString().trim()));
                b.body.addView(e.view);
                if (!files) b.button("Permissions", 0, () -> { b.dialog.dismiss(); act.shell().show("permissions"); });
                b.button("Enter its folder", 0, () -> { b.dialog.dismiss(); stickPath(); });
                b.button("Close", 1, b.dialog::dismiss);
                b.show();
            });
        });
    }

    private void stickPath() {
        String now = cfg.getCustomSdCardPath();
        k.inputDialog("Folder of the USB stick", "/storage/ABCD-1234", now == null ? "" : now, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "Save", t -> {
            String path = t.trim();
            if (!path.isEmpty()) {
                File f = new File(path);
                if (!f.isDirectory()) return "There is no such folder. Leave it empty to let AutoCam look by itself.";
                if (!f.canWrite()) return "AutoCam can't save there.";
            }
            cfg.setCustomSdCardPath(path.isEmpty() ? null : path);
            reread();
            return null;
        });
    }
}
