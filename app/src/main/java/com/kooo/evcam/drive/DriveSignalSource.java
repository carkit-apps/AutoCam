package com.kooo.evcam.drive;

import com.kooo.evcam.AppLog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.okhttp.OkHttpChannelBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

/**
 * EVCam Car: the gear and the speed, from the car's local vehicle service.
 *
 * Same access path as EVCam's turn-signal observer (VhalSignalObserver): plain gRPC to the vehicle service on
 * localhost, its property stream, then "send all values" once so the current values arrive at once. Only the
 * decoding is in Java (VehiclePropDecoder), because the app's native decoder only reports turn signals, doors,
 * the speed and one button. Writes (car6, the keep-awake only) go through setInt, which refuses all but four.
 *
 * Host, port and method names: AutoCam 1.2.3 no longer carries EVCam's prebuilt library (libvhal_decoder.so, without
 * source code), which was only asked for these four values. They are the same (read from its code: localhost, 40004,
 * vhal_proto.VehicleServer/...), and are the ones other EX5 apps use too.
 */
public final class DriveSignalSource {
    private static final String TAG = "DriveSignalSource";

    /** VehicleProperty.CURRENT_GEAR: what Custom Profiles (an EX5 app) and the e245_plus property map read. */
    public static final int PROP_CURRENT_GEAR = 0x11400401;   // 289408001
    /** VehicleProperty.GEAR_SELECTION: used only if the car never sends CURRENT_GEAR. */
    public static final int PROP_GEAR_SELECTION = 0x11400400; // 289408000

    /**
     * car5: the charging cable (int): 10 = not connected, 18 = connected; 0 is read as not connected too. Geely's own
     * property, the one Carkit's charge limit reads (from the published DLB Charging source and Custom Profiles), seen
     * on an EX5 as 18 while charging.
     */
    public static final int PROP_PLUG_STATE = 0x21407289;     // 557871753
    /** car5: the charge state (int); Custom Profiles counts 2 and above as "a charger is connected". Used only if the plug state never comes. */
    public static final int PROP_CHARGE_STATE = 0x2140737E;   // 557871998
    /** AutoCam 1.1.0: the turn signal (0 off, 1 right, 2 left, following the lamp) and the steering wheel's custom key (1 = pressed). */
    public static final int PROP_TURN_SIGNAL = 0x11400408;    // 289408008
    public static final int PROP_CUSTOM_KEY = 0x21407437;     // 557872183, WHEEL_HARD_KEY_CUSTOM
    public static final int PLUG_NOT_CONNECTED = 10, PLUG_CONNECTED = 18;

    /** VehicleGear values. */
    public static final int GEAR_UNKNOWN = 0;
    public static final int GEAR_NEUTRAL = 1;
    public static final int GEAR_REVERSE = 2;
    public static final int GEAR_PARK = 4;
    public static final int GEAR_DRIVE = 8;

    private static final String HOST = "localhost";
    private static final int PORT = 40004;
    private static final String STREAM_METHOD = "vhal_proto.VehicleServer/StartPropertyValuesStream";
    private static final String SEND_ALL_METHOD = "vhal_proto.VehicleServer/SendAllPropertyValuesToStream";

    private static final long RECONNECT_DELAY_MS = 3000;
    /** AutoCam 1.2.3: in a car that isn't an EX5 and never answered: after a few tries only once a minute. */
    private static final long RECONNECT_ELSEWHERE_MS = 60_000;
    private static final int QUICK_TRIES_ELSEWHERE = 5;
    /**
     * AutoCam: the stream is kept as long as it is open. A parked car can send nothing for minutes, so silence alone
     * is no reason to reconnect (EVCam Car tore the link down every 120 s, also in the middle of a keep-awake). After
     * QUIET_PROBE_MS without any message, one "send all" asks the service to talk; only if that fails, or nothing
     * arrives within PROBE_ANSWER_MS after it, is the stream taken as dead and opened again.
     */
    private static final long QUIET_PROBE_MS = 600_000;
    private static final long PROBE_ANSWER_MS = 15_000;
    private static final long WATCH_STEP_MS = 5_000;

    public interface Listener {
        void onConnection(boolean connected);
        /** prop is PROP_CURRENT_GEAR or PROP_GEAR_SELECTION. */
        void onGear(int prop, int gear);
        /** m/s, as the car sends it. */
        void onSpeed(float metresPerSecond);
        /** car5: prop is PROP_PLUG_STATE or PROP_CHARGE_STATE. */
        void onCharge(int prop, int value);
        /** car6: Parking Comfort or the headlamp switch (KeepAwake.PROP_*). */
        void onKeepAwakeInt(int prop, int value);
        /** AutoCam 1.0.2: one value of the vehicle MCU's text log (CarWatch.PROP_MCU_LOG: the usage mode, the lock). */
        void onMcuLog(String text);
        /**
         * AutoCam 1.0.2: an int (vector) value with status AVAILABLE: the doors (CarWatch.PROP_CAR_STATE), the boot
         * (CarWatch.PROP_TRUNK_STATUS), the car's popups (KeepAwake.PROP_NOTIFY_INFO).
         */
        void onCarInts(int prop, int[] values);
        /** car6: the battery in percent (KeepAwake.PROP_BATTERY_PCT). */
        void onBattery(float pct);
        /** car6: the vehicle service's answer to a write (0 = ok). */
        void onSetStatus(int status);
    }

    private static final String SET_METHOD = "vhal_proto.VehicleServer/SetProperty";

    private final Listener listener;
    private final boolean ex5;                            // AutoCam 1.2.3: false = never write anything
    private volatile boolean answered;                    // the vehicle service was there at least once
    private volatile int failedTries;                     // since the start, while it was never there
    private volatile int speedPropId;
    private final Object setLock = new Object();
    private ClientCall<byte[], byte[]> setCall;           // car6: the open write stream, on the current channel
    private ManagedChannel setChannel;
    private volatile boolean running;
    private Thread thread;
    private volatile ManagedChannel channel;

    public DriveSignalSource(Listener listener, int speedPropId, boolean ex5) {
        this.listener = listener;
        this.ex5 = ex5;
        this.speedPropId = speedPropId;
    }

    public void setSpeedPropId(int propId) {
        this.speedPropId = propId;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "AutoCamCarDriveSignals");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        closeChannel();
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    /** AutoCam 1.2.3: it was looked for and is not there: this car (or tablet) has no vehicle service like the EX5's. */
    public boolean isMissing() {
        return !answered && failedTries > 0;
    }

    /** How long to wait before the next try. */
    static long retryDelay(boolean ex5, boolean answered, int failedTries) {
        return ex5 || answered || failedTries < QUICK_TRIES_ELSEWHERE ? RECONNECT_DELAY_MS : RECONNECT_ELSEWHERE_MS;
    }

    // --- the connection

    private void loop() {
        while (running) {
            try {
                streamOnce();
            } catch (Throwable t) {
                AppLog.w(TAG, "vehicle stream: " + t.getMessage());
            }
            closeChannel();
            if (!answered) failedTries++;
            listener.onConnection(false);
            if (!running) break;
            if (!ex5 && !answered && failedTries == QUICK_TRIES_ELSEWHERE) AppLog.d(TAG, "no vehicle service here: looking again once a minute");
            try {
                Thread.sleep(retryDelay(ex5, answered, failedTries));
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private void streamOnce() throws InterruptedException {
        String session = UUID.randomUUID().toString();
        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("session_id", Metadata.ASCII_STRING_MARSHALLER), session);
        headers.put(Metadata.Key.of("client_id", Metadata.ASCII_STRING_MARSHALLER), "evcamcar_drive");
        ManagedChannel ch = OkHttpChannelBuilder.forAddress(HOST, PORT)
                .usePlaintext()
                .intercept(MetadataUtils.newAttachHeadersInterceptor(headers))
                .build();
        channel = ch;

        MethodDescriptor<byte[], byte[]> stream = MethodDescriptor.<byte[], byte[]>newBuilder()
                .setType(MethodDescriptor.MethodType.SERVER_STREAMING)
                .setFullMethodName(STREAM_METHOD)
                .setRequestMarshaller(Bytes.INSTANCE)
                .setResponseMarshaller(Bytes.INSTANCE)
                .build();
        final CountDownLatch done = new CountDownLatch(1);
        final long[] lastMessage = {android.os.SystemClock.elapsedRealtime()};
        final boolean[] announced = {false};
        final boolean[] received = {false};
        ClientCall<byte[], byte[]> call = ch.newCall(stream, CallOptions.DEFAULT);
        ClientCalls.asyncServerStreamingCall(call, new byte[0], new StreamObserver<byte[]>() {
            @Override
            public void onNext(byte[] value) {
                lastMessage[0] = android.os.SystemClock.elapsedRealtime();
                if (!announced[0]) {
                    announced[0] = true;
                    answered = true;
                    listener.onConnection(true);
                }
                if (handle(value)) received[0] = true;
            }

            @Override
            public void onError(Throwable t) {
                AppLog.d(TAG, "vehicle stream ended: " + t.getMessage());
                done.countDown();
            }

            @Override
            public void onCompleted() {
                done.countDown();
            }
        });

        // Ask for all current values once the stream is registered on the other side (as VhalSignalObserver does).
        // The request can overtake the stream's registration while the connection is still being set up (seen on
        // the emulator): then the values go nowhere, and a car already in D would not be seen until the next shift.
        // So ask again until a gear value has come (at most 10 times; asking again only makes the service send again).
        // AutoCam 1.0.1: the first request is always sent, also when a gear value came on its own before it. Values
        // that change rarely (Parking Comfort, the charging plug, the battery) only arrive with a "send all" or a
        // change; skipping it left "car kept awake by Camping mode" off the main screen after a restart.
        Thread sendAll = new Thread(() -> {
            MethodDescriptor<byte[], byte[]> m = MethodDescriptor.<byte[], byte[]>newBuilder()
                    .setType(MethodDescriptor.MethodType.UNARY)
                    .setFullMethodName(SEND_ALL_METHOD)
                    .setRequestMarshaller(Bytes.INSTANCE)
                    .setResponseMarshaller(Bytes.INSTANCE)
                    .build();
            int failures = 0;
            for (int attempt = 1; attempt <= 10 && running && channel == ch && (attempt == 1 || !received[0]); attempt++) {
                try {
                    Thread.sleep(500L * Math.min(attempt, 4));
                    if ((attempt > 1 && received[0]) || channel != ch) return;
                    if (attempt == 1 && received[0]) AppLog.d(TAG, "a gear value came before the first send-all: sending it anyway");
                    ClientCalls.blockingUnaryCall(ch.newCall(m, CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS)), new byte[0]);
                    if (!announced[0]) {
                        announced[0] = true;
                        answered = true;
                        listener.onConnection(true);
                    }
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable t) {
                    AppLog.d(TAG, "send-all " + attempt + ": " + t.getMessage());
                    if (++failures >= 3) return;
                }
            }
        }, "AutoCamCarDriveSendAll");
        sendAll.setDaemon(true);
        sendAll.start();

        long probeAt = 0;
        final boolean[] probeFailed = {false};
        while (running && !done.await(WATCH_STEP_MS, TimeUnit.MILLISECONDS)) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (probeAt != 0) {
                if (lastMessage[0] >= probeAt) {
                    probeAt = 0;                          // it answered: the stream is alive
                } else if (probeFailed[0] || now - probeAt >= PROBE_ANSWER_MS) {
                    AppLog.d(TAG, "vehicle stream silent after a check (" + (probeFailed[0] ? "the check failed" : "no answer") + "): reconnecting");
                    break;
                }
            } else if (now - lastMessage[0] >= QUIET_PROBE_MS) {
                probeAt = now;
                probeFailed[0] = false;
                Thread probe = new Thread(() -> {
                    try {
                        MethodDescriptor<byte[], byte[]> m = MethodDescriptor.<byte[], byte[]>newBuilder()
                                .setType(MethodDescriptor.MethodType.UNARY)
                                .setFullMethodName(SEND_ALL_METHOD)
                                .setRequestMarshaller(Bytes.INSTANCE)
                                .setResponseMarshaller(Bytes.INSTANCE)
                                .build();
                        ClientCalls.blockingUnaryCall(ch.newCall(m, CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS)), new byte[0]);
                    } catch (Throwable e) {
                        probeFailed[0] = true;
                    }
                }, "AutoCamDriveProbe");
                probe.setDaemon(true);
                probe.start();
            }
        }
    }

    /** @return true if the message held a gear value */
    private boolean handle(byte[] message) {
        List<VehiclePropDecoder.Value> values = VehiclePropDecoder.decode(message);
        int speedProp = speedPropId;
        boolean gear = false;
        for (VehiclePropDecoder.Value v : values) {
            if (v.prop == PROP_CURRENT_GEAR || v.prop == PROP_GEAR_SELECTION) {
                if (v.ints.length > 0) {
                    listener.onGear(v.prop, v.ints[0]);
                    gear = true;
                }
            } else if (v.prop == PROP_PLUG_STATE || v.prop == PROP_CHARGE_STATE) {
                if (v.ints.length > 0) listener.onCharge(v.prop, v.ints[0]);
            } else if (v.prop == KeepAwake.PROP_PARKING_COMFORT || v.prop == KeepAwake.PROP_HEADLAMP) {
                if (v.ints.length > 0) listener.onKeepAwakeInt(v.prop, v.ints[0]);
            } else if (v.prop == KeepAwake.PROP_BATTERY_PCT) {
                if (v.floats.length > 0) listener.onBattery(v.floats[0]);
            } else if (v.prop == CarWatch.PROP_MCU_LOG) {
                if (!v.string.isEmpty()) listener.onMcuLog(v.string);
            } else if (v.prop == CarWatch.PROP_CAR_STATE || v.prop == CarWatch.PROP_TRUNK_STATUS || v.prop == KeepAwake.PROP_NOTIFY_INFO
                    || v.prop == PROP_TURN_SIGNAL || v.prop == PROP_CUSTOM_KEY) {
                if (v.status == 0 && v.ints.length > 0) listener.onCarInts(v.prop, v.ints);
            } else if (v.prop == speedProp) {
                if (v.floats.length > 0) listener.onSpeed(v.floats[0]);
                else if (v.ints.length > 0) listener.onSpeed(v.ints[0]);
            }
        }
        return gear;
    }

    /**
     * car6: writes one int property (area 0) through the vehicle service's SetProperty stream, in the format Carkit and
     * DLB Charging use. AutoCam 1.0.2: ONLY the usage-mode request (TRANSMIT_USAGE_MODE = 2), the headlamp switch, the
     * car's power-off (BCM_FUNC_DISPLAY_ONOFF = 1) and Parking Comfort = 0 (the clean-up of an older AutoCam's hold):
     * any other property or value is refused here, so no code path of this app can write anything else to the car
     * (windows above all).
     * AutoCam 1.2.3: and nothing at all in a car that isn't an EX5 (ThisCar).
     * @return false if refused or there is no connection
     */
    public boolean setInt(int prop, int value) {
        if (!mayWrite(ex5, prop, value)) {
            AppLog.e(TAG, "write REFUSED: property 0x" + Integer.toHexString(prop) + " = " + value + (ex5 ? " is not one AutoCam may write" : ": this is not an EX5"));
            return false;
        }
        ManagedChannel ch = channel;
        if (ch == null) return false;
        byte[] msg = setIntMessage(prop, value);
        synchronized (setLock) {
            try {
                if (setCall == null || setChannel != ch) {
                    MethodDescriptor<byte[], byte[]> m = MethodDescriptor.<byte[], byte[]>newBuilder()
                            .setType(MethodDescriptor.MethodType.BIDI_STREAMING)
                            .setFullMethodName(SET_METHOD)
                            .setRequestMarshaller(Bytes.INSTANCE)
                            .setResponseMarshaller(Bytes.INSTANCE)
                            .build();
                    final ClientCall<byte[], byte[]> call = ch.newCall(m, CallOptions.DEFAULT);
                    call.start(new ClientCall.Listener<byte[]>() {
                        @Override public void onMessage(byte[] message) {
                            listener.onSetStatus(parseStatus(message));
                            call.request(1);
                        }
                        @Override public void onClose(io.grpc.Status status, Metadata trailers) {
                            synchronized (setLock) { if (setCall == call) setCall = null; }
                            if (!status.isOk() && status.getCode() != io.grpc.Status.Code.CANCELLED) AppLog.w(TAG, "write stream closed: " + status);
                        }
                    }, new Metadata());
                    call.request(1);
                    setCall = call;
                    setChannel = ch;
                }
                setCall.sendMessage(msg);
                AppLog.d(TAG, "wrote 0x" + Integer.toHexString(prop) + " = " + value);
                return true;
            } catch (RuntimeException e) {
                AppLog.w(TAG, "write failed: " + e.getMessage());
                setCall = null;
                return false;
            }
        }
    }

    /** AutoCam 1.2.3: in another car nothing at all. */
    static boolean mayWrite(boolean ex5, int prop, int value) { return ex5 && writable(prop, value); }

    /** AutoCam 1.0.2: the only writes there are. */
    static boolean writable(int prop, int value) {
        return (prop == KeepAwake.PROP_REQUEST && value == KeepAwake.REQUEST_VALUE)
                || prop == KeepAwake.PROP_HEADLAMP
                || (prop == KeepAwake.PROP_POWER_OFF && value == KeepAwake.POWER_OFF_VALUE)
                || (prop == KeepAwake.PROP_PARKING_COMFORT && value == 0);
    }

    /** car6: asks the vehicle service to send all current values again (to read back a write). Any thread. */
    public void requestAll() {
        ManagedChannel ch = channel;
        if (ch == null) return;
        Thread t = new Thread(() -> {
            try {
                MethodDescriptor<byte[], byte[]> m = MethodDescriptor.<byte[], byte[]>newBuilder()
                        .setType(MethodDescriptor.MethodType.UNARY)
                        .setFullMethodName(SEND_ALL_METHOD)
                        .setRequestMarshaller(Bytes.INSTANCE)
                        .setResponseMarshaller(Bytes.INSTANCE)
                        .build();
                ClientCalls.blockingUnaryCall(ch.newCall(m, CallOptions.DEFAULT.withDeadlineAfter(5, TimeUnit.SECONDS)), new byte[0]);
            } catch (Throwable e) {
                AppLog.d(TAG, "read back: " + e.getMessage());
            }
        }, "AutoCamCarDriveReadBack");
        t.setDaemon(true);
        t.start();
    }

    /** WrappedVehiclePropValue{1: VehiclePropValue{1: prop, 5: packed zigzag int32}}, area 0 (as Carkit's Proto.setInt). */
    static byte[] setIntMessage(int prop, int value) {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        varint(packed, ((value << 1) ^ (value >> 31)) & 0xFFFFFFFFL);
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        v.write(0x08); varint(v, prop & 0xFFFFFFFFL);
        v.write(0x2A); varint(v, packed.size()); byte[] p = packed.toByteArray(); v.write(p, 0, p.length);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x0A); varint(out, v.size()); byte[] b = v.toByteArray(); out.write(b, 0, b.length);
        return out.toByteArray();
    }

    private static void varint(ByteArrayOutputStream out, long n) {
        while (true) {
            if ((n & ~0x7FL) == 0) { out.write((int) n); return; }
            out.write((int) ((n & 0x7F) | 0x80));
            n >>>= 7;
        }
    }

    /** The answer's field 1 (status code); absent = 0. */
    static int parseStatus(byte[] msg) {
        if (msg == null || msg.length < 2 || (msg[0] & 0xFF) != 0x08) return 0;
        int n = 0, shift = 0;
        for (int i = 1; i < msg.length && shift < 35; i++) {
            n |= (msg[i] & 0x7F) << shift;
            if ((msg[i] & 0x80) == 0) return n;
            shift += 7;
        }
        return n;
    }

    private void closeChannel() {
        ManagedChannel ch = channel;
        channel = null;
        if (ch != null) {
            try {
                ch.shutdownNow();
            } catch (Throwable ignored) {
            }
        }
    }

    private enum Bytes implements MethodDescriptor.Marshaller<byte[]> {
        INSTANCE;

        @Override
        public InputStream stream(byte[] value) {
            return new ByteArrayInputStream(value);
        }

        @Override
        public byte[] parse(InputStream stream) {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = stream.read(buf)) != -1) out.write(buf, 0, n);
                return out.toByteArray();
            } catch (Exception e) {
                return new byte[0];
            }
        }
    }
}
