package com.kooo.evcam.ui.pages;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.ui.Words;

/** How large the videos get at the chosen quality, for the EX5's cameras (1280 x 800, 25 or 30 frames a second). */
final class VideoSize {
    private VideoSize() {}

    /** The bit rate of one camera's video, in bits a second, as the recorder asks for it. */
    static long bitsPerSecond(AppConfig cfg) {
        int[] r = cfg.isDefaultResolution() ? null : AppConfig.parseResolution(cfg.getTargetResolution());
        int w = r == null ? 1280 : r[0], h = r == null ? 800 : r[1];
        long bits = cfg.getActualBitrate(w, h, cfg.getActualFrameRate(CAMERA_FPS));
        return efficient(cfg) ? bits * H265_PERCENT / 100 : bits;
    }

    static final int CAMERA_FPS = 25;
    /** The recorder asks for this share of the H.264 rate when it writes H.265. */
    static final int H265_PERCENT = 55;

    /** H.265: AutoCam's own recorder, unless the more compatible format is chosen. */
    static boolean efficient(AppConfig cfg) { return cfg.shouldUseCodecRecording() && !cfg.isForceH264Encoding(); }

    static long bytes(AppConfig cfg, int seconds) { return bitsPerSecond(cfg) / 8 * seconds; }

    /** Rounded to 5 MB from 20 MB on: it is an estimate. */
    static String perCamera(AppConfig cfg, int minutes) {
        long b = bytes(cfg, minutes * 60), five = 5L << 20;
        return Words.size(b < 20L << 20 ? b : (b + five / 2) / five * five);
    }

    /** One hour with the cameras that record. */
    static String perHour(AppConfig cfg) { return Words.size(bytes(cfg, 3600) * Math.max(1, cfg.getEnabledRecordingCameras().size())); }
}
