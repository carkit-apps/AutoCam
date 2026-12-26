package com.kooo.evcam.setup;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * AutoCam 1.2.4: just enough of the ADB protocol (AOSP, packages/modules/adb/protocol.txt) to run one command through the
 * ADB of the car's own screen system. AllowAll uses it, at the user's tap, and
 * CameraService, for a camera the car holds. It has no key: an ADB that asks for one is
 * left alone.
 */
final class CarAdb implements Closeable {
    static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int VERSION = 0x01000001, MAX_DATA = 256 * 1024, MAX_OUTPUT = 16 * 1024;

    /** This ADB only answers computers it knows. */
    static final class WantsKey extends IOException {
        WantsKey() { super("ADB wants a key"); }
    }

    static final class Message {
        final int command, arg0, arg1;
        final byte[] data;
        Message(int command, int arg0, int arg1, byte[] data) { this.command = command; this.arg0 = arg0; this.arg1 = arg1; this.data = data; }
    }

    private final Socket socket = new Socket();
    private DataInputStream in;
    private OutputStream out;

    CarAdb(String host, int port, int timeoutMs) throws IOException {
        try {
            socket.connect(new InetSocketAddress(host, port), Math.min(timeoutMs, 1000));
            socket.setSoTimeout(timeoutMs);
            socket.setTcpNoDelay(true);
            in = new DataInputStream(socket.getInputStream());
            out = socket.getOutputStream();
            out.write(pack(CNXN, VERSION, MAX_DATA, "host::\0".getBytes(StandardCharsets.US_ASCII)));
            Message m = read(in);
            if (m.command == AUTH) throw new WantsKey();
            if (m.command != CNXN) throw new IOException("not ADB");
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    /** What the command wrote, once it has ended. */
    String shell(String command, long maxMs) throws IOException {
        out.write(pack(OPEN, 1, 0, ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8)));
        long until = System.nanoTime() / 1_000_000 + maxMs;
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        while (true) {
            long left = until - System.nanoTime() / 1_000_000;
            if (left <= 0) throw new SocketTimeoutException("the command took too long");
            socket.setSoTimeout((int) left);
            Message m = read(in);
            if (m.arg1 != 1) continue;     // not for this command
            if (m.command == WRTE) {
                if (text.size() < MAX_OUTPUT) text.write(m.data, 0, Math.min(m.data.length, MAX_OUTPUT - text.size()));
                out.write(pack(OKAY, 1, m.arg0, new byte[0]));
            } else if (m.command == CLSE) {
                return new String(text.toByteArray(), StandardCharsets.UTF_8).trim();
            }
        }
    }

    @Override public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }

    static byte[] pack(int command, int arg0, int arg1, byte[] data) {
        int sum = 0;
        for (byte b : data) sum += b & 0xff;
        return ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(command).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~command).put(data).array();
    }

    static Message read(DataInputStream in) throws IOException {
        byte[] head = new byte[24];
        in.readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        int command = h.getInt(), arg0 = h.getInt(), arg1 = h.getInt(), length = h.getInt();
        h.getInt();
        if (h.getInt() != ~command || length < 0 || length > 1024 * 1024) throw new IOException("not ADB");
        byte[] data = new byte[length];
        in.readFully(data);
        return new Message(command, arg0, arg1, data);
    }
}
