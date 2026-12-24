package com.kooo.evcam.drive;

import java.util.ArrayList;
import java.util.List;

/**
 * EVCam Car: reads property values out of one message of the car's vehicle service stream, in Java.
 *
 * The stream is the one EVCam already listens to for the turn signals (VhalSignalObserver): gRPC on localhost,
 * method vhal_proto.VehicleServer/StartPropertyValuesStream. Its messages are AOSP's emulator vehicle-HAL
 * protobufs, as EVCam's native decoder (libvhal_decoder.so, no longer here) read them:
 *
 *   WrappedVehiclePropValues { repeated WrappedVehiclePropValue values = 1; }
 *   WrappedVehiclePropValue  { VehiclePropValue value = 1; ... }
 *   VehiclePropValue         { int32 prop = 1; ... int32 area_id = 4; repeated sint32 int32_values = 5;
 *                              repeated sint64 int64_values = 6; repeated float float_values = 7;
 *                              string string_value = 8; bytes bytes_value = 9; int32 status = 10; }
 *
 * int32_values are zigzag-coded (sint32), packed or not; float_values are fixed32, packed or not. The native
 * decoder does exactly that (checked in its disassembly) but only reports the properties it was built for, so
 * the gear is read here.
 */
public final class VehiclePropDecoder {

    /** One property value from the stream. */
    public static final class Value {
        public final int prop;
        public final int areaId;
        public final int[] ints;
        public final float[] floats;
        /** AutoCam 1.0.2: string_value ("" when absent; the MCU log) and status (0 = AVAILABLE; absent = 0). */
        public final String string;
        public final int status;

        Value(int prop, int areaId, int[] ints, float[] floats, String string, int status) {
            this.prop = prop;
            this.areaId = areaId;
            this.ints = ints;
            this.floats = floats;
            this.string = string;
            this.status = status;
        }
    }

    private VehiclePropDecoder() {}

    /** All property values in one stream message; values it cannot read are left out, never thrown. */
    public static List<Value> decode(byte[] data) {
        List<Value> out = new ArrayList<>();
        if (data == null) return out;
        try {
            Reader top = new Reader(data, 0, data.length);
            while (top.more()) {
                int tag = top.varint32();
                if (tag >>> 3 == 1 && (tag & 7) == 2) {
                    int[] wrapped = top.bytes();
                    Value v = decodeWrapped(data, wrapped[0], wrapped[1]);
                    if (v != null) out.add(v);
                } else {
                    top.skip(tag & 7);
                }
            }
        } catch (RuntimeException ignored) {
            // a damaged message: keep what was read
        }
        return out;
    }

    private static Value decodeWrapped(byte[] data, int from, int to) {
        Reader r = new Reader(data, from, to);
        while (r.more()) {
            int tag = r.varint32();
            if (tag >>> 3 == 1 && (tag & 7) == 2) {
                int[] value = r.bytes();
                return decodeValue(data, value[0], value[1]);
            }
            r.skip(tag & 7);
        }
        return null;
    }

    private static Value decodeValue(byte[] data, int from, int to) {
        Reader r = new Reader(data, from, to);
        int prop = 0, area = 0, status = 0;
        String string = "";
        boolean hasProp = false;
        IntList ints = new IntList();
        List<Float> floats = new ArrayList<>();
        while (r.more()) {
            int tag = r.varint32();
            int field = tag >>> 3, wire = tag & 7;
            if (field == 1 && wire == 0) {
                prop = (int) r.varint64();
                hasProp = true;
            } else if (field == 4 && wire == 0) {
                area = (int) r.varint64();
            } else if (field == 5 && wire == 0) {
                ints.add(zigzag((int) r.varint64()));
            } else if (field == 5 && wire == 2) {
                int[] p = r.bytes();
                Reader pr = new Reader(data, p[0], p[1]);
                while (pr.more()) ints.add(zigzag((int) pr.varint64()));
            } else if (field == 7 && wire == 5) {
                floats.add(Float.intBitsToFloat(r.fixed32()));
            } else if (field == 7 && wire == 2) {
                int[] p = r.bytes();
                Reader pr = new Reader(data, p[0], p[1]);
                while (pr.more()) floats.add(Float.intBitsToFloat(pr.fixed32()));
            } else if (field == 8 && wire == 2) {
                int[] p = r.bytes();
                string = new String(data, p[0], p[1] - p[0], java.nio.charset.StandardCharsets.UTF_8);
            } else if (field == 10 && wire == 0) {
                status = (int) r.varint64();
            } else {
                r.skip(wire);
            }
        }
        if (!hasProp) return null;
        float[] f = new float[floats.size()];
        for (int i = 0; i < f.length; i++) f[i] = floats.get(i);
        return new Value(prop, area, ints.toArray(), f, string, status);
    }

    private static int zigzag(int n) {
        return (n >>> 1) ^ -(n & 1);
    }

    private static final class IntList {
        private int[] a = new int[4];
        private int n;
        void add(int v) {
            if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }
        int[] toArray() { return java.util.Arrays.copyOf(a, n); }
    }

    private static final class Reader {
        private final byte[] d;
        private int pos;
        private final int end;

        Reader(byte[] d, int from, int to) {
            if (from < 0 || to > d.length || from > to) throw new IllegalArgumentException("bounds");
            this.d = d;
            this.pos = from;
            this.end = to;
        }

        boolean more() { return pos < end; }

        long varint64() {
            long result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (pos >= end) throw new IllegalArgumentException("truncated varint");
                byte b = d[pos++];
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return result;
            }
            throw new IllegalArgumentException("long varint");
        }

        int varint32() { return (int) varint64(); }

        int fixed32() {
            if (pos + 4 > end) throw new IllegalArgumentException("truncated fixed32");
            int v = (d[pos] & 0xff) | (d[pos + 1] & 0xff) << 8 | (d[pos + 2] & 0xff) << 16 | (d[pos + 3] & 0xff) << 24;
            pos += 4;
            return v;
        }

        /** A length-delimited field: returns {from, to} and moves past it. */
        int[] bytes() {
            long len = varint64();
            if (len < 0 || pos + len > end) throw new IllegalArgumentException("truncated bytes");
            int from = pos;
            pos += (int) len;
            return new int[]{from, pos};
        }

        void skip(int wire) {
            switch (wire) {
                case 0: varint64(); break;
                case 1: if (pos + 8 > end) throw new IllegalArgumentException("truncated"); pos += 8; break;
                case 2: bytes(); break;
                case 5: if (pos + 4 > end) throw new IllegalArgumentException("truncated"); pos += 4; break;
                default: throw new IllegalArgumentException("wire type " + wire);
            }
        }
    }
}
