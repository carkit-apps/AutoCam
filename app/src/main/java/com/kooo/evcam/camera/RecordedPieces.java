package com.kooo.evcam.camera;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AutoCam: the files of one camera in one recording, with the time each was open, to say what a deleted (empty) file
 * cost. An empty file whose place was taken at once by a "-2" file cost nothing worth a message.
 */
public final class RecordedPieces {
    private static final class Piece {
        final long openedAt;
        long closedAt = -1;
        boolean replaced;

        Piece(long openedAt) {
            this.openedAt = openedAt;
        }
    }

    private final Map<String, Piece> pieces = new LinkedHashMap<>();
    private Piece current;

    /** A recording starts with this file. */
    synchronized void start(String path, long nowMs) {
        pieces.clear();
        current = null;
        next(path, nowMs, false);
    }

    /** The recording goes on in this file; {@code replaces}: it takes the place of a file that did not work. */
    synchronized void next(String path, long nowMs, boolean replaces) {
        close(nowMs);
        if (current != null && replaces) {
            current.replaced = true;
        }
        current = new Piece(nowMs);
        pieces.put(path, current);
    }

    /** Nothing more is written to the current file. */
    synchronized void close(long nowMs) {
        if (current != null && current.closedAt < 0) {
            current.closedAt = nowMs;
        }
    }

    /** Seconds of recording that went with these deleted files, 0 if nothing worth telling. */
    synchronized int lostSeconds(Collection<String> deletedPaths, long nowMs) {
        long ms = 0;
        for (String path : deletedPaths) {
            Piece p = pieces.get(path);
            if (p != null && !p.replaced) {
                ms += Math.max(0, (p.closedAt < 0 ? nowMs : p.closedAt) - p.openedAt);
            }
        }
        return (int) Math.round(ms / 1000.0);
    }

    /** "Left camera: about 12 s of recording lost"; several cameras in one line, with the longest time. */
    public static String message(Map<String, Integer> lostByCamera) {
        List<String> names = new ArrayList<>(lostByCamera.keySet());
        int seconds = 0;
        for (int s : lostByCamera.values()) {
            seconds = Math.max(seconds, s);
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) {
                b.append(i == names.size() - 1 ? " and " : ", ");
            }
            String n = names.get(i);
            b.append(i == 0 ? n : n.toLowerCase(java.util.Locale.ROOT));
        }
        b.append(names.size() == 1 ? " camera" : " cameras");
        b.append(": about ").append(seconds < 120 ? seconds + " s" : Math.round(seconds / 60.0) + " min");
        return b.append(" of recording lost").toString();
    }
}
