package com.kooo.evcam.camera;

/**
 * AutoCam: whether one camera's encoder delivers, judged for the file being written.
 *
 * <p>Upstream EVCam compared the frame count of the whole recording with "the muxer has not started". Between opening
 * a file and the encoder's first output that is always true, so a health check that happened to run in that gap threw
 * a good file away. Here every count starts again with each file, and the question is asked a second time right before
 * the encoder is rebuilt.
 *
 * <p>Written by the encoder thread, read by the timer thread.
 */
final class EncoderHealth {
    /** More frames than this without any output and the encoder counts as dead (about a second). */
    static final int MAX_FRAMES_WITHOUT_OUTPUT = 30;

    private volatile int framesInFile;
    private volatile int framesSinceOutput;
    private volatile boolean fileStarted;
    private volatile String broken;

    /** A new encoder is in place: what was wrong with the old one no longer counts. */
    void encoderCreated() {
        broken = null;
        framesSinceOutput = 0;
    }

    /** A new file was opened; the encoder has not delivered anything for it yet. */
    void fileOpened() {
        fileStarted = false;
        framesInFile = 0;
        framesSinceOutput = 0;
    }

    /** The encoder named its format and the file was started. */
    void fileStarted() {
        fileStarted = true;
        broken = null;
    }

    /** One picture went into the encoder; {@code output}: it delivered something since the picture before. */
    void frame(boolean output) {
        framesInFile++;
        framesSinceOutput = output ? 0 : framesSinceOutput + 1;
    }

    /** The encoder failed in a way it does not recover from. */
    void broken(String why) {
        broken = why;
    }

    boolean isBroken() {
        return broken != null;
    }

    /** The file was started and the encoder keeps delivering. */
    boolean delivering() {
        return broken == null && fileStarted && framesSinceOutput <= MAX_FRAMES_WITHOUT_OUTPUT;
    }

    /** What is wrong, or null while all is well. */
    String problem() {
        String b = broken;
        if (b != null) {
            return b;
        }
        if (!fileStarted && framesInFile > MAX_FRAMES_WITHOUT_OUTPUT) {
            return "nothing came out for this file after " + framesInFile + " frames";
        }
        if (framesSinceOutput > MAX_FRAMES_WITHOUT_OUTPUT) {
            return "no encoder output for " + framesSinceOutput + " frames";
        }
        return null;
    }
}
