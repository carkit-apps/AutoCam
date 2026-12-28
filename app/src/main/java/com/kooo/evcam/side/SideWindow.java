package com.kooo.evcam.side;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.R;
import com.kooo.evcam.ui.kit.Kit;

/** AutoCam 1.1.0: one side camera in a small window over the map or whatever is on the screen. */
@SuppressLint("ViewConstructor")
final class SideWindow extends FrameLayout {
    private final WindowManager windows;
    private final WindowManager.LayoutParams at;
    private final CameraPicture picture;
    final int side;
    private final TextView wait;
    private boolean added, closing;

    /** where: x, y, width, height. */
    SideWindow(Context c, SideSettings s, int side, int[] where, Runnable close) {
        super(c);
        this.side = side;
        windows = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        Kit k = new Kit(c);
        setBackgroundColor(Color.BLACK);
        picture = new CameraPicture(c, side == SideRules.LEFT ? "left" : "right", com.kooo.evcam.straight.StraightRules.MIRROR);
        picture.setLook(s.picture(side));
        addView(picture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        wait = k.text("Waiting for the camera…", 26, R.color.autocam_large_text);
        wait.setGravity(Gravity.CENTER);
        addView(wait, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        TextView name = new TextView(c);
        name.setText(side == SideRules.LEFT ? "Left" : "Right");
        name.setTextColor(Color.WHITE);
        name.setTextSize(26);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setPadding(k.dp(20), k.dp(8), k.dp(20), k.dp(8));
        name.setBackground(k.round(R.color.autocam_large_button, 14));
        LayoutParams np = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | (side == SideRules.LEFT ? Gravity.START : Gravity.END));
        np.setMargins(k.dp(16), k.dp(16), k.dp(16), 0);
        addView(name, np);

        FrameLayout x = new FrameLayout(c);
        ImageView cross = k.icon(R.drawable.kit_close, 40, R.color.autocam_large_text);
        FrameLayout disc = new FrameLayout(c);
        disc.setBackground(k.oval(R.color.autocam_large_button));
        disc.addView(cross, new LayoutParams(k.dp(40), k.dp(40), Gravity.CENTER));
        x.addView(disc, new LayoutParams(k.dp(64), k.dp(64), Gravity.CENTER));
        x.setContentDescription("Close");
        x.setOnClickListener(v -> close.run());
        addView(x, new LayoutParams(k.dp(96), k.dp(96), Gravity.TOP | (side == SideRules.LEFT ? Gravity.END : Gravity.START)));

        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), k.dp(24)); }
        });
        setClipToOutline(true);

        at = new WindowManager.LayoutParams(where[2], where[3], WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.START;
        at.x = where[0];
        at.y = where[1];
        at.setTitle("AutoCam side camera");
    }

    boolean show() {
        try {
            setAlpha(0f);
            windows.addView(this, at);
            added = true;
            // the picture first, then the window: no black box while the camera starts; after half a second anyway
            picture.whenShown(() -> { Kit.shown(wait, false); fadeIn(); });
            postDelayed(this::fadeIn, 500);
            postDelayed(() -> Kit.put(wait, com.kooo.evcam.camera.BlockedCamera.get(getContext()).isBlocked(picture.camera()) ? "The car's own software is holding this camera." : "No picture"), 5000);
            return true;
        } catch (RuntimeException e) {
            AppLog.e("SideWindow", "The side camera's window could not be shown", e);
            return false;
        }
    }

    private void fadeIn() { if (added && !closing && getAlpha() == 0f) animate().alpha(1f).setDuration(120).start(); }

    void look(SideSettings s) { picture.setLook(s.picture(side)); }

    void place(int[] where) {
        if (at.x == where[0] && at.y == where[1] && at.width == where[2] && at.height == where[3]) return;
        at.x = where[0];
        at.y = where[1];
        at.width = where[2];
        at.height = where[3];
        if (added) try { windows.updateViewLayout(this, at); } catch (RuntimeException ignored) { }
    }

    void close() {
        if (!added || closing) return;
        closing = true;
        added = false;
        animate().cancel();
        try { windows.removeViewImmediate(this); } catch (RuntimeException ignored) { }
    }
}
