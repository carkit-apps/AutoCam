package com.kooo.evcam.camera;


import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.FileTransferManager;
import com.kooo.evcam.StorageHelper;
import android.content.Context;
import android.os.Environment;
import android.util.Log;
import android.util.Size;
import android.view.TextureView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 四路摄像头管理器
 */
public class MultiCameraManager {
    private static final String TAG = "MultiCameraManager";

    private static final int DEFAULT_MAX_OPEN_CAMERAS = 4;
    private static final long RECORDING_STABLE_FRAME_MAX_AGE_MS = 1500;
    private static final int MAX_STABLE_WAIT_ATTEMPTS = 10;
    private static final long STABLE_WAIT_INTERVAL_MS = 200;
    // 录制分辨率将使用预览的实际分辨率，不再硬编码

    private final Context context;
    private final Map<String, SingleCamera> cameras = new LinkedHashMap<>();
    private final Map<String, VideoRecorder> recorders = new LinkedHashMap<>();
    private final Map<String, CodecVideoRecorder> codecRecorders = new LinkedHashMap<>();  // 软编码录制器
    private final List<String> activeCameraKeys = new ArrayList<>();
    private int maxOpenCameras = DEFAULT_MAX_OPEN_CAMERAS;

    private boolean isRecording = false;
    private volatile boolean repairSuppressed = false;  // 主动关闭摄像头时抑制 repair loop
    private boolean useCodecRecording = false;  // 是否使用软编码录制（用于 L6/L7）
    private boolean useRelayWrite = false;      // 是否使用中转写入（录制到内部存储，异步传输到U盘）
    private File finalSaveDir = null;           // 最终存储目录（用于中转写入模式）
    // AutoCam: the folder the running recording writes to (for unique names on a clock jump, #7)
    private volatile File currentSaveDir = null;
    // AutoCam (#6): stops still running on their thread; a MediaRecorder start waits for them (its recorders are
    // shared per camera). Codec recorders are new for each recording and are handed to the stop thread.
    private final java.util.concurrent.atomic.AtomicInteger stopsInProgress = new java.util.concurrent.atomic.AtomicInteger();
    // AutoCam: counts the starts, so a stop's late clean-up never touches the recording started after it
    private volatile int startSerial = 0;
    // AutoCam (#18): a stop cancels any start still on its way (session wait, stable-frame wait, forced reopen)
    private volatile boolean startCancelled = false;
    // AutoCam: bytes one segment of all cameras takes (for the free-space check at each new segment, #5)
    private volatile long segmentEstimateBytes = 0;
    private volatile boolean recordingToStick = false;
    private static final String[] CAMERA_KEYS = {"front", "back", "left", "right"};
    private volatile int lastNotifiedSegmentIndex = -1;  // 已通知的分段索引，避免重复通知
    private long overrideSegmentDurationMs = 0;  // 临时覆盖分段时长（0=使用配置值，>0=使用此值）
    
    // 统一分段时间戳管理（解决多路摄像头分段切换时时间戳差1秒的问题）
    private String cachedSegmentTimestamp = null;  // 缓存的分段时间戳
    private long timestampGeneratedTime = 0;  // 时间戳生成时间（毫秒）
    private static final long TIMESTAMP_CACHE_DURATION_MS = 10000;  // 时间戳缓存有效期（10秒，需覆盖各摄像头首次写入的时间差）
    private final Object timestampLock = new Object();  // 时间戳访问锁
    
    // Watchdog 回退相关
    private String currentRecordingTimestamp = null;  // 当前录制的时间戳（用于重建时继续录制）
    private Set<String> currentEnabledCameras = null;  // 当前启用的摄像头集合
    private int rebuildAttemptCount = 0;  // 重建尝试次数（0=首次, 1=重建MediaRecorder, 2+=回退Codec）
    private static final int CODEC_FALLBACK_THRESHOLD = 2;  // 触发 Codec 回退的阈值
    private volatile boolean isRebuildingRecording = false;  // 是否正在重建录制（防止多摄像头并发触发）
    private StatusCallback statusCallback;
    private PreviewSizeCallback previewSizeCallback;
    private volatile int sessionConfiguredCount = 0;
    private volatile int expectedSessionCount = 0;
    private Runnable pendingRecordingStart = null;
    private android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable sessionTimeoutRunnable = null;
    private final Object sessionLock = new Object();  // 用于同步 session 配置计数
    
    // 按摄像头维度跟踪配置状态（解决超时强制启动问题）
    private final Map<String, Boolean> cameraSessionReady = new LinkedHashMap<>();
    private final Map<String, Boolean> cameraRecordingActive = new LinkedHashMap<>();
    private RecordingStatusCallback recordingStatusCallback;

    public interface StatusCallback {
        void onCameraStatusUpdate(String cameraId, String status);
    }

    public interface PreviewSizeCallback {
        void onPreviewSizeChosen(String cameraKey, String cameraId, Size previewSize);
    }
    
    public interface SegmentSwitchCallback {
        void onSegmentSwitch(int newSegmentIndex);
    }

    /**
     * AutoCam: recording was really lost (an empty file that no other file took the place of).
     */
    public interface RecordingLostCallback {
        /** @param position "front", "back", "left" or "right"; main thread */
        void onRecordingLost(String position, int seconds);
    }

    /**
     * Codec 回退通知回调
     */
    public interface CodecFallbackCallback {
        void onCodecFallback();
    }
    
    /**
     * 录制状态回调（用于通知部分摄像头录制失败）
     */
    public interface RecordingStatusCallback {
        /**
         * 当部分摄像头启动录制成功，部分失败时调用
         * @param activeCameras 成功启动录制的摄像头 key 集合
         * @param failedCameras 启动录制失败的摄像头 key 集合
         */
        void onPartialRecordingStart(Set<String> activeCameras, Set<String> failedCameras);
    }

    /**
     * 首次数据写入回调
     * 用于通知外部录制已真正开始（有数据写入），可以开始计时
     */
    public interface FirstDataWrittenCallback {
        /**
         * 当任一摄像头首次成功写入数据时调用（只通知一次）
         */
        void onFirstDataWritten();
    }

    /**
     * 录制时间戳更新回调
     * 当 Watchdog 触发重建录制时，时间戳会改变，需要通知外部更新
     */
    public interface TimestampUpdateCallback {
        /**
         * 当录制时间戳更新时调用（通常在 Watchdog 重建后）
         * @param newTimestamp 新的录制时间戳
         */
        void onTimestampUpdated(String newTimestamp);
    }

    public MultiCameraManager(Context context) {
        this.context = context;
    }

    /**
     * 统一的分段时间戳提供者
     * 确保在短时间内（3秒）所有摄像头获取到相同的时间戳
     * 解决多路摄像头分段切换时因启动时机不同导致时间戳差1秒的问题
     */
    private final VideoRecorder.SegmentTimestampProvider segmentTimestampProvider = 
            new VideoRecorder.SegmentTimestampProvider() {
        @Override
        public String getSegmentTimestamp() {
            synchronized (timestampLock) {
                long now = System.currentTimeMillis();
                // 如果缓存的时间戳仍在有效期内，返回缓存值
                if (cachedSegmentTimestamp != null && 
                    (now - timestampGeneratedTime) < TIMESTAMP_CACHE_DURATION_MS) {
                    AppLog.d(TAG, "Using cached segment timestamp: " + cachedSegmentTimestamp + 
                            " (age: " + (now - timestampGeneratedTime) + "ms)");
                    return cachedSegmentTimestamp;
                }
                // 生成新的时间戳
                // AutoCam (#7): never a moment that already has files (the clock went back): "-2", "-3", ...
                String fresh = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
                cachedSegmentTimestamp = uniqueTimestamp(fresh);
                timestampGeneratedTime = now;
                AppLog.d(TAG, "Generated new segment timestamp: " + cachedSegmentTimestamp);
                return cachedSegmentTimestamp;
            }
        }
    };

    /** AutoCam (#7): the start's moment made unique; the outside is told if it changed (remote recording finds files by it). */
    private String startTimestamp(String ts) {
        String u = uniqueTimestamp(ts);
        if (!u.equals(ts) && timestampUpdateCallback != null) {
            final String nu = u;
            mainHandler.post(() -> { if (timestampUpdateCallback != null) timestampUpdateCallback.onTimestampUpdated(nu); });
        }
        return u;
    }

    /** AutoCam (#7): the moment itself, or with "-2", "-3"... if files of it exist in the folders written to. */
    private String uniqueTimestamp(String ts) {
        File[] dirs = {currentSaveDir, finalSaveDir};
        String u = com.kooo.evcam.storage.SegmentNames.uniqueTimestamp(ts,
                com.kooo.evcam.storage.SegmentNames.takenIn(dirs, CAMERA_KEYS));
        if (!u.equals(ts)) AppLog.w(TAG, "Files of " + ts + " exist already (clock went back?): using " + u);
        return u;
    }

    /**
     * AutoCam (#5, #18): chooses where this recording goes and makes room there. Returns the folder to write to;
     * sets finalSaveDir (relay) and currentSaveDir. A full stick (the oldest recordings could not make room above the
     * reserve) or a missing stick: the recording goes to the car, and StorageHelper.recordingWarning() says so.
     */
    private File chooseRecordingDirs(AppConfig appConfig, int cameraCount, long segmentDurationMs, int frameRate) {
        long perCamera = appConfig.getActualBitrate(1280, 800, frameRate);
        segmentEstimateBytes = com.kooo.evcam.storage.StorageRules.segmentEstimateBytes(perCamera * Math.max(1, cameraCount), segmentDurationMs);
        boolean stickChosen = appConfig.isUsingExternalSdCard();
        boolean stickThere = stickChosen && !StorageHelper.isSdCardFallback(context);
        useRelayWrite = appConfig.shouldUseRelayWrite() && stickThere;
        File internalVideo = StorageHelper.getVideoDir(context, false);
        File saveDir;
        if (stickThere) {
            File stickDir = StorageHelper.getFinalVideoDir(context);
            if (!stickDir.exists()) stickDir.mkdirs();
            if (com.kooo.evcam.storage.StorageGuard.ensureForStart(context, stickDir, segmentEstimateBytes, true)) {
                recordingToStick = true;
                if (useRelayWrite) {
                    finalSaveDir = stickDir;
                    saveDir = StorageHelper.getRecordingDir(context);
                } else {
                    finalSaveDir = null;
                    saveDir = stickDir;
                }
            } else {
                AppLog.w(TAG, "USB stick full: this recording goes to the car's storage");
                recordingToStick = false;
                useRelayWrite = false;
                finalSaveDir = null;
                saveDir = internalVideo;
            }
        } else {
            if (stickChosen) AppLog.w(TAG, "No USB stick: this recording goes to the car's storage");
            recordingToStick = false;
            useRelayWrite = false;
            finalSaveDir = null;
            saveDir = internalVideo;
        }
        if (!saveDir.exists()) saveDir.mkdirs();
        // the car's own storage: the recording itself (direct) or its segments waiting for the stick (relay)
        com.kooo.evcam.storage.StorageGuard.ensureForStart(context, internalVideo, segmentEstimateBytes, false);
        currentSaveDir = saveDir;
        return saveDir;
    }

    /** AutoCam (#5): a new segment begins: make room for the one after it, in the background. */
    private void checkSpaceForNextSegment() {
        long est = segmentEstimateBytes;
        if (est <= 0) return;
        File stick = recordingToStick ? (finalSaveDir != null ? finalSaveDir : currentSaveDir) : null;
        if (stick != null) com.kooo.evcam.storage.StorageGuard.ensureAsync(context, stick, est, true);
        com.kooo.evcam.storage.StorageGuard.ensureAsync(context, StorageHelper.getVideoDir(context, false), est, false);
    }

    /**
     * 清除缓存的分段时间戳
     * 在开始新的录制时调用，确保使用新的时间戳
     */
    private void clearCachedSegmentTimestamp() {
        synchronized (timestampLock) {
            cachedSegmentTimestamp = null;
            timestampGeneratedTime = 0;
        }
    }
    
    private SegmentSwitchCallback segmentSwitchCallback;
    private RecordingLostCallback recordingLostCallback;
    private CodecFallbackCallback codecFallbackCallback;
    private FirstDataWrittenCallback firstDataWrittenCallback;
    private TimestampUpdateCallback timestampUpdateCallback;
    private boolean hasNotifiedFirstDataWritten = false;  // 是否已通知首次写入（每次录制只通知一次）

    public void setStatusCallback(StatusCallback callback) {
        this.statusCallback = callback;
    }

    public void setPreviewSizeCallback(PreviewSizeCallback callback) {
        this.previewSizeCallback = callback;
    }
    
    public void setRecordingLostCallback(RecordingLostCallback callback) {
        this.recordingLostCallback = callback;
    }
    
    public void setRecordingStatusCallback(RecordingStatusCallback callback) {
        this.recordingStatusCallback = callback;
    }
    
    public void setSegmentSwitchCallback(SegmentSwitchCallback callback) {
        this.segmentSwitchCallback = callback;
    }

    /**
     * 设置临时分段时长覆盖值
     * 用于远程录制时禁用分段（设置为录制时长+余量）
     * @param durationMs 分段时长（毫秒），0表示使用配置值
     */
    public void setSegmentDurationOverride(long durationMs) {
        this.overrideSegmentDurationMs = durationMs;
        AppLog.d(TAG, "Segment duration override set to: " + (durationMs > 0 ? (durationMs / 1000) + " seconds" : "disabled"));
    }

    /**
     * 清除分段时长覆盖，恢复使用配置值
     */
    public void clearSegmentDurationOverride() {
        this.overrideSegmentDurationMs = 0;
        AppLog.d(TAG, "Segment duration override cleared, using config value");
    }

    public void setCodecFallbackCallback(CodecFallbackCallback callback) {
        this.codecFallbackCallback = callback;
    }

    public void setFirstDataWrittenCallback(FirstDataWrittenCallback callback) {
        this.firstDataWrittenCallback = callback;
    }

    public void setTimestampUpdateCallback(TimestampUpdateCallback callback) {
        this.timestampUpdateCallback = callback;
    }

    public void setMaxOpenCameras(int maxOpenCameras) {
        this.maxOpenCameras = Math.max(1, maxOpenCameras);
    }

    /**
     * 设置单一输出模式（用于不支持多路输出的车机平台，如 L6/L7）
     * 在此模式下，录制时只使用 MediaRecorder Surface，不使用 TextureView Surface
     * 这会导致录制期间预览冻结，但能确保录制正常工作
     * 
     * @param enabled true 表示启用单一输出模式
     * @deprecated 请使用 setCodecRecordingMode(true) 代替，它使用 OpenGL 渲染方案
     */
    @Deprecated
    public void setSingleOutputMode(boolean enabled) {
        AppLog.d(TAG, "Setting single output mode: " + (enabled ? "ENABLED" : "DISABLED"));
        for (SingleCamera camera : cameras.values()) {
            camera.setSingleOutputMode(enabled);
        }
    }

    /**
     * 设置软编码录制模式（用于 L6/L7 等不支持 MediaRecorder 直接录制的车机平台）
     * 在此模式下，使用 OpenGL 渲染 + MediaCodec 编码 + MediaMuxer 写入文件
     * 
     * 优点：
     * - 预览保持流畅，不会冻结
     * - 不依赖硬件对 MediaRecorder Surface 的支持
     * 
     * @param enabled true 表示启用软编码录制模式
     */
    public void setCodecRecordingMode(boolean enabled) {
        this.useCodecRecording = enabled;
        AppLog.d(TAG, "Codec recording mode: " + (enabled ? "ENABLED" : "DISABLED"));
    }

    /**
     * 检查是否使用软编码录制模式
     */
    public boolean isCodecRecordingMode() {
        return useCodecRecording;
    }

    /**
     * 获取指定位置的摄像头实例
     * @param position 位置（front/back/left/right）
     * @return SingleCamera实例，如果不存在则返回null
     */
    public SingleCamera getCamera(String position) {
        return cameras.get(position);
    }

    // AutoCam 1.5.1: the live views, kept for when the cameras are made anew (CameraLayout)
    private final Map<String, TextureView> views = new java.util.HashMap<>();
    private Runnable remadeCallback;
    private volatile boolean gone;

    /** Called after the cameras were made anew. */
    public void setRemadeCallback(Runnable r) { remadeCallback = r; }

    private void keepViews(TextureView front, TextureView back, TextureView left, TextureView right) {
        views.put("front", front);
        views.put("back", back);
        views.put("left", left);
        views.put("right", right);
    }

    /** Whether other cameras are used now than these (front, rear, left, right). */
    boolean usesOthers(String[] ids) {
        if (ids == null || gone) return false;
        for (int i = 0; i < 4; i++) {
            SingleCamera c = cameras.get(CameraLayout.POSITIONS[i]);
            if (c == null || !ids[i].equals(c.getCameraId())) return true;
        }
        return false;
    }

    /**
     * The four cameras made anew with the numbers CameraLayout gives. False: not now, a recording has them, or, without
     * evenIfOpen, one is open.
     */
    boolean remake(boolean evenIfOpen) {
        String[] ids = CameraLayout.get(context).now();
        if (!usesOthers(ids)) return true;
        if (isRecording || isRebuildingRecording || pendingRecordingStart != null || stopsInProgress.get() > 0 || !evenIfOpen && hasConnectedCameras()) return false;
        AppLog.i(TAG, "Other cameras than before: made anew");
        for (SingleCamera c : cameras.values()) c.retire();
        for (VideoRecorder r : recorders.values()) r.release();
        for (CodecVideoRecorder r : codecRecorders.values()) r.release();
        codecRecorders.clear();
        activeCameraKeys.clear();
        setMaxOpenCameras(4);
        initCameras(ids[0], views.get("front"), ids[1], views.get("back"), ids[2], views.get("left"), ids[3], views.get("right"));
        BlockedCamera.get(context).remade();
        Runnable r = remadeCallback;
        if (r != null) mainHandler.post(r);
        return true;
    }

    public void updatePreviewTextureViews(TextureView frontView,
                                          TextureView backView,
                                          TextureView leftView,
                                          TextureView rightView) {
        keepViews(frontView, backView, leftView, rightView);
        updatePreviewTextureView("front", frontView);
        updatePreviewTextureView("back", backView);
        updatePreviewTextureView("left", leftView);
        updatePreviewTextureView("right", rightView);
    }

    public void onPreviewTextureDestroyed(String cameraKey) {
        views.remove(cameraKey);
        SingleCamera camera = cameras.get(cameraKey);
        if (camera == null) {
            return;
        }
        camera.setTextureView(null);     // clears its preview surface too
        if (camera.liveViewIsStraightened()) return;     // AutoCam 1.3.0: the camera goes on as it is
        if (isRecording && useCodecRecording) {
            // AutoCam (#25): the app went to the background while recording. The recorder has its own surface, so
            // the session is not rebuilt for the preview that went away (each rebuild cost every camera a gap in
            // the recording). Buffers for the gone preview are dropped by the camera framework. Safety net: if the
            // camera stops delivering frames because of it, SingleCamera's health check rebuilds the session (without
            // the preview) after 2.5 s. The preview comes back with the usual rebuild when the app is opened again.
            AppLog.d(TAG, "Camera " + cameraKey + ": preview gone while recording, session kept");
            return;
        }
        camera.recreateSession();
    }

    private void updatePreviewTextureView(String cameraKey, TextureView view) {
        views.put(cameraKey, view);
        SingleCamera camera = cameras.get(cameraKey);
        if (camera == null) {
            return;
        }
        camera.setTextureView(view);
        if (!camera.liveViewIsStraightened()) camera.recreateSession();
    }

    /**
     * 手动触发所有已有 previewSize 的摄像头的 PreviewSizeCallback。
     * 用于后台初始化（CameraManagerHolder）复用场景：
     * 摄像头在 BlindSpotService 中已打开并确定了预览尺寸，
     * 但 MainActivity 的回调（旋转变换等）此时尚未注册。
     * 在 MainActivity 注册回调后调用此方法，补偿缺失的回调触发。
     */
    public void firePreviewSizeCallbacks() {
        if (previewSizeCallback == null) return;
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            SingleCamera camera = entry.getValue();
            Size size = camera.getPreviewSize();
            if (size != null) {
                previewSizeCallback.onPreviewSizeChosen(entry.getKey(), camera.getCameraId(), size);
            }
        }
    }

    /**
     * 初始化摄像头
     * 支持 null 参数以适配不同数量的摄像头配置（1摄/2摄/4摄）
     */
    public void initCameras(String frontId, TextureView frontView,
                           String backId, TextureView backView,
                           String leftId, TextureView leftView,
                           String rightId, TextureView rightView) {

        keepViews(frontView, backView, leftView, rightView);

        // 清空之前的摄像头实例
        cameras.clear();
        
        // 根据参数创建摄像头实例（支持 null TextureView 用于后台初始化）
        if (frontId != null) {
            SingleCamera frontCamera = new SingleCamera(context, frontId, frontView);
            frontCamera.setCameraPosition("front");
            cameras.put("front", frontCamera);
            AppLog.d(TAG, "初始化前摄像头: ID=" + frontId);
        }

        if (backId != null) {
            SingleCamera backCamera = new SingleCamera(context, backId, backView);
            backCamera.setCameraPosition("back");
            cameras.put("back", backCamera);
            AppLog.d(TAG, "初始化后摄像头: ID=" + backId);
        }

        if (leftId != null) {
            SingleCamera leftCamera = new SingleCamera(context, leftId, leftView);
            leftCamera.setCameraPosition("left");
            cameras.put("left", leftCamera);
            AppLog.d(TAG, "初始化左摄像头: ID=" + leftId);
        }

        if (rightId != null) {
            SingleCamera rightCamera = new SingleCamera(context, rightId, rightView);
            rightCamera.setCameraPosition("right");
            cameras.put("right", rightCamera);
            AppLog.d(TAG, "初始化右摄像头: ID=" + rightId);
        }
        
        AppLog.d(TAG, "共初始化 " + cameras.size() + " 个摄像头");

        // 检测重复的cameraId，只让第一个实例成为主实例
        Set<String> primaryIds = new HashSet<>();
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            SingleCamera camera = entry.getValue();
            String id = camera.getCameraId();
            
            if (primaryIds.add(id)) {
                // 第一次遇到这个ID，设为主实例
                camera.setPrimaryInstance(true);
                AppLog.d(TAG, "Camera " + id + " at position " + entry.getKey() + " set as PRIMARY");
            } else {
                // 重复的ID，设为从属实例
                camera.setPrimaryInstance(false);
                AppLog.d(TAG, "Camera " + id + " at position " + entry.getKey() + " set as SECONDARY (sharing with primary)");
            }
        }

        // 为每个摄像头设置回调
        CameraCallback callback = new CameraCallback() {
            @Override
            public void onCameraOpened(String cameraId) {
                AppLog.d(TAG, "Callback: Camera " + cameraId + " opened");
                if (statusCallback != null) {
                    statusCallback.onCameraStatusUpdate(cameraId, "Opened");
                }
            }

            @Override
            public void onCameraConfigured(String cameraId) {
                AppLog.d(TAG, "Callback: Camera " + cameraId + " configured");
                if (statusCallback != null) {
                    statusCallback.onCameraStatusUpdate(cameraId, "Preview started");
                }

                // 检查是否有录制器正在等待会话重新配置（分段切换）
                for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
                    if (entry.getValue().getCameraId().equals(cameraId)) {
                        String key = entry.getKey();
                        VideoRecorder recorder = recorders.get(key);

                        if (recorder != null && recorder.isWaitingForSessionReconfiguration()) {
                            AppLog.d(TAG, "Camera " + cameraId + " session reconfigured, starting next segment recording");
                            recorder.clearWaitingForSessionReconfiguration();
                            recorder.startRecording();
                        }
                        break;
                    }
                }

                // 检查是否所有会话都已配置完成（线程安全处理）
                synchronized (sessionLock) {
                    if (expectedSessionCount > 0) {
                        // 找到对应的摄像头 key 并标记为就绪
                        String cameraKey = null;
                        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
                            if (entry.getValue().getCameraId().equals(cameraId)) {
                                cameraKey = entry.getKey();
                                break;
                            }
                        }
                        if (cameraKey != null) {
                            Boolean wasReady = cameraSessionReady.get(cameraKey);
                            if (wasReady != null && wasReady) {
                                AppLog.d(TAG, "Camera " + cameraKey + " (id=" + cameraId + ") session already marked ready, skipping count");
                            } else {
                                cameraSessionReady.put(cameraKey, true);
                                sessionConfiguredCount++;
                                AppLog.d(TAG, "Camera " + cameraKey + " (id=" + cameraId + ") session marked as ready");
                                AppLog.d(TAG, "Session configured: " + sessionConfiguredCount + "/" + expectedSessionCount);
                            }
                        }

                        if (sessionConfiguredCount >= expectedSessionCount) {
                            // 所有会话都已配置完成，执行待处理的录制启动
                            final Runnable recordingTask = pendingRecordingStart;
                            if (recordingTask != null) {
                                AppLog.d(TAG, "All sessions configured, starting recording...");
                                // 取消超时任务
                                if (sessionTimeoutRunnable != null) {
                                    mainHandler.removeCallbacks(sessionTimeoutRunnable);
                                    sessionTimeoutRunnable = null;
                                }
                                pendingRecordingStart = null;
                                sessionConfiguredCount = 0;
                                expectedSessionCount = 0;
                                // 延迟 300ms 再启动录制，让 Camera Session 稳定
                                // 某些车机设备需要这个延迟才能正确将帧发送到 MediaRecorder Surface
                                mainHandler.postDelayed(recordingTask, 300);
                            }
                        }
                    }
                }
            }

            @Override
            public void onCameraClosed(String cameraId) {
                AppLog.d(TAG, "Callback: Camera " + cameraId + " closed");
                if (statusCallback != null) {
                    statusCallback.onCameraStatusUpdate(cameraId, "Closed");
                }
            }

            @Override
            public void onCameraError(String cameraId, int errorCode) {
                String errorMsg = getErrorMessage(errorCode);
                AppLog.e(TAG, "Callback: Camera " + cameraId + " error: " + errorCode + " - " + errorMsg);
                if (statusCallback != null) {
                    statusCallback.onCameraStatusUpdate(cameraId, "Error: " + errorMsg);
                }

                // 如果在等待会话配置期间发生错误，减少期望计数（线程安全处理）
                synchronized (sessionLock) {
                    if (expectedSessionCount > 0 && errorCode == -3) {
                        expectedSessionCount--;
                        AppLog.d(TAG, "Session configuration failed, adjusted expected count: " + sessionConfiguredCount + "/" + expectedSessionCount);

                        // 检查是否所有剩余会话都已配置完成
                        if (sessionConfiguredCount >= expectedSessionCount && expectedSessionCount > 0) {
                            final Runnable recordingTask = pendingRecordingStart;
                            if (recordingTask != null) {
                                AppLog.d(TAG, "Remaining sessions configured, starting recording...");
                                // 取消超时任务
                                if (sessionTimeoutRunnable != null) {
                                    mainHandler.removeCallbacks(sessionTimeoutRunnable);
                                    sessionTimeoutRunnable = null;
                                }
                                pendingRecordingStart = null;
                                // 延迟 300ms 再启动录制，让 Camera Session 稳定
                                mainHandler.postDelayed(recordingTask, 300);
                            }
                            sessionConfiguredCount = 0;
                            expectedSessionCount = 0;
                        } else if (expectedSessionCount == 0) {
                            // 所有会话都失败了
                            AppLog.e(TAG, "All sessions failed to configure");
                            if (sessionTimeoutRunnable != null) {
                                mainHandler.removeCallbacks(sessionTimeoutRunnable);
                                sessionTimeoutRunnable = null;
                            }
                            sessionConfiguredCount = 0;
                            expectedSessionCount = 0;
                            pendingRecordingStart = null;
                        }
                    }
                }
            }

            @Override
            public void onPreviewSizeChosen(String cameraId, Size previewSize) {
                AppLog.d(TAG, "Callback: Camera " + cameraId + " preview size: " + previewSize);
                // 找到对应的 camera key
                for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
                    if (entry.getValue().getCameraId().equals(cameraId)) {
                        if (previewSizeCallback != null) {
                            previewSizeCallback.onPreviewSizeChosen(entry.getKey(), cameraId, previewSize);
                        }
                    }
                }
            }
        };

        // 为已初始化的摄像头设置回调
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            entry.getValue().setCallback(callback);
        }

        // 为已初始化的摄像头创建录制器实例
        recorders.clear();
        if (frontId != null && cameras.containsKey("front")) {
            VideoRecorder recorder = new VideoRecorder(frontId);
            recorder.setTimestampProvider(segmentTimestampProvider);  // 设置统一时间戳提供者
            recorders.put("front", recorder);
        }
        if (backId != null && cameras.containsKey("back")) {
            VideoRecorder recorder = new VideoRecorder(backId);
            recorder.setTimestampProvider(segmentTimestampProvider);  // 设置统一时间戳提供者
            recorders.put("back", recorder);
        }
        if (leftId != null && cameras.containsKey("left")) {
            VideoRecorder recorder = new VideoRecorder(leftId);
            recorder.setTimestampProvider(segmentTimestampProvider);  // 设置统一时间戳提供者
            recorders.put("left", recorder);
        }
        if (rightId != null && cameras.containsKey("right")) {
            VideoRecorder recorder = new VideoRecorder(rightId);
            recorder.setTimestampProvider(segmentTimestampProvider);  // 设置统一时间戳提供者
            recorders.put("right", recorder);
        }

        // 为每个录制器设置回调
        RecordCallback recordCallback = new RecordCallback() {
            @Override
            public void onRecordStart(String cameraId) {
                AppLog.d(TAG, "Recording started for camera " + cameraId);
            }

            @Override
            public void onRecordStop(String cameraId) {
                AppLog.d(TAG, "Recording stopped for camera " + cameraId);
            }

            @Override
            public void onRecordError(String cameraId, String error) {
                AppLog.e(TAG, "Recording error for camera " + cameraId + ": " + error);
            }

            @Override
            public void onPrepareSegmentSwitch(String cameraId, int currentSegmentIndex) {
                AppLog.d(TAG, "Prepare segment switch for camera " + cameraId + " (current segment: " + currentSegmentIndex + ")");
                // 找到对应的 camera 并切换到仅预览模式
                // 使用优化的 switchToPreviewOnlyMode() 方法：预览继续流畅，只停止向录制 Surface 发送帧
                for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
                    if (entry.getValue().getCameraId().equals(cameraId)) {
                        SingleCamera camera = entry.getValue();
                        // 优先使用新的仅预览模式（保持预览不卡顿）
                        boolean success = camera.switchToPreviewOnlyMode();
                        AppLog.d(TAG, "Camera " + cameraId + " switched to preview-only mode: " + (success ? "success" : "fallback to pause"));
                        break;
                    }
                }
            }

            @Override
            public void onSegmentSwitch(String cameraId, int newSegmentIndex, String completedFilePath) {
                AppLog.d(TAG, "Segment switch for camera " + cameraId + " to segment " + newSegmentIndex);
                // 找到对应的 camera key 和 camera
                for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
                    if (entry.getValue().getCameraId().equals(cameraId)) {
                        String key = entry.getKey();
                        SingleCamera camera = entry.getValue();
                        VideoRecorder recorder = recorders.get(key);

                        if (camera != null && recorder != null) {
                            // 如果使用中转写入，将上一个分段的文件传输到最终目录
                            if (useRelayWrite && finalSaveDir != null && newSegmentIndex > 0 && completedFilePath != null) {
                                // 传输已完成的文件（由回调提供确切路径，避免传输正在录制的新文件）
                                scheduleRelayTransfer(completedFilePath);
                            }
                            
                            // 更新录制 Surface 并重新创建会话（MediaRecorder 模式）
                            camera.setRecordSurface(recorder.getSurface(), false);
                            camera.recreateSession();
                            AppLog.d(TAG, "Recreated session for camera " + cameraId + " after segment switch");
                        }
                        
                        // 通知分段切换回调（只通知一次，第一个触发的摄像头会通知）
                        if (newSegmentIndex > lastNotifiedSegmentIndex) {
                            lastNotifiedSegmentIndex = newSegmentIndex;
                            checkSpaceForNextSegment();
                            if (segmentSwitchCallback != null) segmentSwitchCallback.onSegmentSwitch(newSegmentIndex);
                        }
                        break;
                    }
                }
            }

            @Override
            public void onCorruptedFilesDeleted(String cameraId, List<String> deletedFiles, int lostSeconds) {
                for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
                    if (entry.getValue().getCameraId().equals(cameraId)) {
                        reportLost(entry.getKey(), lostSeconds);
                        break;
                    }
                }
            }

            @Override
            public void onRecordingRebuildRequested(String cameraId, String reason) {
                AppLog.e(TAG, "Recording rebuild requested for camera " + cameraId + ", reason: " + reason);
                handleRecordingRebuildRequest(cameraId, reason);
            }

            @Override
            public void onFirstDataWritten(String cameraId) {
                AppLog.d(TAG, "First data written for camera " + cameraId);
                // 只在第一个摄像头首次写入时通知外部（每次录制只通知一次）
                if (!hasNotifiedFirstDataWritten && firstDataWrittenCallback != null) {
                    hasNotifiedFirstDataWritten = true;
                    AppLog.d(TAG, "Notifying external: first data written, recording truly started");
                    mainHandler.post(() -> firstDataWrittenCallback.onFirstDataWritten());
                }
            }
        };

        // 为已创建的录制器设置回调
        for (Map.Entry<String, VideoRecorder> entry : recorders.entrySet()) {
            entry.getValue().setCallback(recordCallback);
        }

        AppLog.d(TAG, "Cameras initialized");
    }

    private void reportLost(String position, int seconds) {
        RecordingLostCallback cb = recordingLostCallback;
        if (seconds > 0 && cb != null) {
            mainHandler.post(() -> cb.onRecordingLost(position, seconds));
        }
    }

    /**
     * 获取错误信息描述
     */
    private String getErrorMessage(int errorCode) {
        switch (errorCode) {
            case 1: // ERROR_CAMERA_IN_USE
                return "Camera is currently in use";
            case 2: // ERROR_MAX_CAMERAS_IN_USE
                return "Maximum number of cameras reached";
            case 3: // ERROR_CAMERA_DISABLED
                return "Camera is disabled";
            case 4: // ERROR_CAMERA_DEVICE
                return "Camera device error (insufficient resources?)";
            case 5: // ERROR_CAMERA_SERVICE
                return "Camera service error";
            case -1:
                return "Access failed";
            case -2:
                return "Insufficient permissions";
            case -3:
                return "Session configuration failed";
            case -4:
                return "Camera disconnected (resources exhausted)";
            default:
                return "Unknown error(" + errorCode + ")";
        }
    }

    /**
     * 打开所有摄像头
     */
    public void openAllCameras() {
        AppLog.d(TAG, "Opening all cameras...");
        if (!com.kooo.evcam.side.SideCameras.showing()) remake(false);     // AutoCam 1.5.1: the car may list others by now
        repairSuppressed = false;

        activeCameraKeys.clear();
        int opened = 0;
        Set<String> openedIds = new HashSet<>();
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            if (opened >= maxOpenCameras) {
                break;
            }
            SingleCamera camera = entry.getValue();
            String id = camera.getCameraId();
            if (!openedIds.add(id)) {
                continue;
            }
            activeCameraKeys.add(entry.getKey());
            camera.openCamera();
            opened++;
        }

        AppLog.d(TAG, "Requested open cameras: " + activeCameraKeys);
    }

    /**
     * 关闭所有摄像头
     */
    public void closeAllCameras() {
        repairSuppressed = true;
        for (SingleCamera camera : cameras.values()) {
            camera.closeCamera();
        }
        AppLog.d(TAG, "All cameras closed (repair suppressed)");
    }

    /**
     * 开始录制所有摄像头（自动生成时间戳）
     */
    public boolean startRecording() {
        // 生成统一的时间戳
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        return startRecording(timestamp);
    }

    /**
     * 开始录制所有摄像头（使用指定的时间戳）
     * @param timestamp 统一的时间戳，用于所有摄像头的文件命名
     */
    public boolean startRecording(String timestamp) {
        return startRecording(timestamp, null);
    }

    /**
     * 开始录制指定的摄像头（使用指定的时间戳和摄像头列表）
     * @param timestamp 统一的时间戳，用于所有摄像头的文件命名
     * @param enabledCameras 要录制的摄像头位置集合（如 ["front", "back"]），为 null 时录制所有摄像头
     */
    public boolean startRecording(String timestamp, Set<String> enabledCameras) {
        if (isRecording) {
            AppLog.w(TAG, "Already recording");
            return false;
        }
        startCancelled = false;
        startSerial++;

        // 清除缓存的分段时间戳，开始新的录制周期
        clearCachedSegmentTimestamp();

        // 根据模式选择录制方式
        if (useCodecRecording) {
            return startCodecRecording(timestamp, enabledCameras);
        }
        if (stopsInProgress.get() > 0) {
            // AutoCam (#6): the MediaRecorder of each camera is shared; the previous stop must finish with it first
            AppLog.w(TAG, "A stop is still running: starting when it is done");
            final int serial = startSerial;
            final long since = android.os.SystemClock.uptimeMillis();
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (serial != startSerial || startCancelled || isRecording) return;
                    if (stopsInProgress.get() > 0 && android.os.SystemClock.uptimeMillis() - since < 5000) {
                        mainHandler.postDelayed(this, 100);
                        return;
                    }
                    startMediaRecorderRecording(timestamp, enabledCameras);
                }
            });
            return true;
        }
        return startMediaRecorderRecording(timestamp, enabledCameras);
    }

    /**
     * 使用 MediaRecorder 开始录制（标准模式）
     * @param timestamp 时间戳
     * @param enabledCameras 要录制的摄像头位置集合，为 null 时录制所有摄像头
     */
    private boolean startMediaRecorderRecording(String timestamp, Set<String> enabledCameras) {
        AppLog.d(TAG, "Starting MediaRecorder recording with timestamp: " + timestamp);

        // 重置首次写入通知标志（每次录制只通知一次）
        hasNotifiedFirstDataWritten = false;

        // 记录当前录制参数（用于 Watchdog 重建）
        currentRecordingTimestamp = timestamp;
        currentEnabledCameras = enabledCameras;

        // AutoCam (#5, #18): where it goes (a full or missing stick: the car), room made there, a unique moment (#7)
        AppConfig appConfig = new AppConfig(context);
        File saveDir = chooseRecordingDirs(appConfig, Math.max(1, getActiveCameraKeys().size()),
                overrideSegmentDurationMs > 0 ? overrideSegmentDurationMs : appConfig.getSegmentDurationMs(),
                appConfig.getActualFrameRate(25));
        timestamp = startTimestamp(timestamp);
        currentRecordingTimestamp = timestamp;

        List<String> allKeys = withoutBlocked(getActiveCameraKeys());
        if (allKeys.isEmpty()) {
            AppLog.e(TAG, "No active cameras for recording");
            return false;
        }

        // 如果指定了摄像头列表，过滤 keys
        final List<String> keys;
        if (enabledCameras != null && !enabledCameras.isEmpty()) {
            List<String> filteredKeys = new ArrayList<>();
            for (String key : allKeys) {
                if (enabledCameras.contains(key)) {
                    filteredKeys.add(key);
                }
            }
            keys = filteredKeys;
            AppLog.d(TAG, "Filtered recording cameras: " + keys);
        } else {
            keys = allKeys;
        }

        if (keys.isEmpty()) {
            AppLog.e(TAG, "No enabled cameras for recording after filtering");
            return false;
        }

        // 获取录制配置（使用上面已创建的 appConfig）
        // 如果有临时覆盖值（远程录制），使用覆盖值；否则使用配置值
        long segmentDurationMs = (overrideSegmentDurationMs > 0) 
                ? overrideSegmentDurationMs 
                : appConfig.getSegmentDurationMs();
        if (overrideSegmentDurationMs > 0) {
            AppLog.d(TAG, "Segment duration (override for remote recording): " + (segmentDurationMs / 1000) + " seconds");
        } else {
            AppLog.d(TAG, "Segment duration: " + (segmentDurationMs / 1000) + " seconds (" + appConfig.getSegmentDurationMinutes() + " minutes)");
        }
        
        // 获取帧率配置（根据帧率等级设置计算）
        int targetFrameRate = appConfig.getActualFrameRate(25);  // 使用25fps降低CPU占用
        AppLog.d(TAG, "Target frame rate: " + targetFrameRate + " fps (level: " + appConfig.getFramerateLevel() + ")");

        // 第一步：准备所有 MediaRecorder（但不启动）
        // 使用每个摄像头的实际预览分辨率，而不是硬编码的值
        boolean prepareSuccess = true;
        for (String key : keys) {
            SingleCamera camera = cameras.get(key);
            VideoRecorder recorder = recorders.get(key);
            if (camera == null || recorder == null) {
                continue;
            }
            
            // 获取摄像头的实际预览分辨率
            Size previewSize = camera.getPreviewSize();
            if (previewSize == null) {
                AppLog.e(TAG, "Camera " + key + " preview size not available, using fallback 1280x720");
                previewSize = new Size(1280, 720);  // 回退到常见分辨率
            }
            
            // 计算码率（基于分辨率和帧率）
            int bitrate = appConfig.getActualBitrate(
                    previewSize.getWidth(), 
                    previewSize.getHeight(), 
                    targetFrameRate);
            
            // 设置录制参数
            recorder.setSegmentDuration(segmentDurationMs);
            recorder.setVideoBitrate(bitrate);
            recorder.setVideoFrameRate(targetFrameRate);
            // 注：最大编码分辨率限制使用 VideoRecorder 内部默认值（4096x4096）
            
            AppLog.d(TAG, "Recording params for " + key + ": " + 
                    previewSize.getWidth() + "x" + previewSize.getHeight() + 
                    " @ " + targetFrameRate + "fps, " + AppConfig.formatBitrate(bitrate));
            
            // 所有摄像头使用统一的时间戳：日期_时间_摄像头位置.mp4
            String path = new File(saveDir, timestamp + "_" + key + ".mp4").getAbsolutePath();
            // 只准备 MediaRecorder，获取 Surface，使用预览的实际分辨率
            AppLog.d(TAG, "Preparing recording for " + key + " with size: " + previewSize.getWidth() + "x" + previewSize.getHeight());
            if (!recorder.prepareRecording(path, previewSize.getWidth(), previewSize.getHeight())) {
                prepareSuccess = false;
                break;
            }
        }

        if (!prepareSuccess) {
            AppLog.e(TAG, "Failed to prepare recording");
            // 清理已准备的录制器
            for (String key : keys) {
                VideoRecorder recorder = recorders.get(key);
                if (recorder != null) {
                    recorder.release();
                }
            }
            return false;
        }

        // 第二步：将录制 Surface 添加到摄像头会话并重新创建会话
        synchronized (sessionLock) {
            sessionConfiguredCount = 0;
            expectedSessionCount = keys.size();
            // 初始化每个摄像头的配置状态跟踪
            cameraSessionReady.clear();
            cameraRecordingActive.clear();
        }

        for (String key : keys) {
            SingleCamera camera = cameras.get(key);
            VideoRecorder recorder = recorders.get(key);
            if (camera == null || recorder == null) {
                continue;
            }
            camera.setRecordSurface(recorder.getSurface(), false);  // MediaRecorder 模式
            camera.recreateSession();
        }

        // 第三步：设置待处理的录制启动任务（将被 executeRecordingStart 替代）
        final List<String> recordingKeys = new ArrayList<>(keys);
        pendingRecordingStart = () -> executeRecordingStart(recordingKeys, false);

        // 设置超时机制：如果 3 秒内没有所有会话配置完成，只启动已就绪的摄像头
        sessionTimeoutRunnable = () -> {
            AppLog.w(TAG, "Session configuration timeout after 3 seconds");
            synchronized (sessionLock) {
                // 标记未响应的摄像头为失败
                for (String key : recordingKeys) {
                    if (!cameraSessionReady.containsKey(key)) {
                        cameraSessionReady.put(key, false);
                        AppLog.w(TAG, "Camera " + key + " session not configured in time");
                    }
                }
                // 执行录制启动（仅已就绪的摄像头）
                executeRecordingStart(recordingKeys, true);
            }
        };
        mainHandler.postDelayed(sessionTimeoutRunnable, 3000);

        return true;
    }
    
    /**
     * 执行录制启动（仅启动已就绪的摄像头）
     * @param keys 要启动录制的摄像头 key 列表
     * @param fromTimeout 是否是从超时触发的
     */
    private void executeRecordingStart(List<String> keys, boolean fromTimeout) {
        executeRecordingStart(keys, fromTimeout, 0, false);
    }

    private void executeRecordingStart(List<String> keys, boolean fromTimeout, int stableAttempt, boolean forcedReopen) {
        if (startCancelled) {
            AppLog.d(TAG, "Recording start dropped: a stop came first");
            return;
        }
        if (!fromTimeout) {
            long now = System.currentTimeMillis();
            List<String> unstable = getUnstableCameras(keys, now);
            if (!unstable.isEmpty()) {
                if (stableAttempt < MAX_STABLE_WAIT_ATTEMPTS) {
                    AppLog.w(TAG, "Waiting for stable frames before recording, attempt " + (stableAttempt + 1) +
                            "/" + MAX_STABLE_WAIT_ATTEMPTS + ", unstable=" + unstable);
                    mainHandler.postDelayed(() -> executeRecordingStart(keys, false, stableAttempt + 1, forcedReopen), STABLE_WAIT_INTERVAL_MS);
                    return;
                }
                if (!forcedReopen) {
                    AppLog.w(TAG, "Frames still unstable after wait, forcing reopen all cameras once: " + unstable);
                    forceReopenAllCameras();
                    mainHandler.postDelayed(() -> executeRecordingStart(keys, false, 0, true), 500);
                    return;
                }
                AppLog.w(TAG, "Frames still unstable after force reopen, starting recording with stable subset: " + unstable);
                fromTimeout = true;
            }
        }

        Set<String> activeCameras = new HashSet<>();
        Set<String> failedCameras = new HashSet<>();
        
        AppLog.d(TAG, "Executing recording start for " + keys.size() + " cameras" + 
                (fromTimeout ? " (from timeout)" : ""));
        
        for (String key : keys) {
            // 检查摄像头会话是否已就绪
            Boolean ready = cameraSessionReady.get(key);
            if (ready == null || !ready) {
                // 会话未就绪
                if (fromTimeout) {
                    failedCameras.add(key);
                    AppLog.w(TAG, "Camera " + key + " session not ready, skipping");
                }
                continue;
            }

            // 帧稳定性检查：如果是从超时触发的，检查帧稳定性
            // 但如果会话已经就绪，即使帧暂时不稳定也尝试启动录制（针对后台启动场景）
            if (fromTimeout && !isFrameStable(key, System.currentTimeMillis())) {
                AppLog.w(TAG, "Camera " + key + " frame not stable, but session is ready, will try to start anyway");
                // 不再跳过，而是继续尝试启动录制
            }
            
            VideoRecorder recorder = recorders.get(key);
            if (recorder != null) {
                if (recorder.startRecording()) {
                    cameraRecordingActive.put(key, true);
                    activeCameras.add(key);
                } else {
                    cameraRecordingActive.put(key, false);
                    failedCameras.add(key);
                    AppLog.e(TAG, "Failed to start recording for " + key);
                }
            } else {
                failedCameras.add(key);
            }
        }
        
        if (!activeCameras.isEmpty()) {
            isRecording = true;
            lastNotifiedSegmentIndex = -1;
            AppLog.d(TAG, activeCameras.size() + " camera(s) started recording successfully: " + activeCameras);
            
            // 如果有失败的摄像头，通知上层
            if (!failedCameras.isEmpty() && recordingStatusCallback != null) {
                AppLog.w(TAG, failedCameras.size() + " camera(s) failed to start: " + failedCameras);
                recordingStatusCallback.onPartialRecordingStart(activeCameras, failedCameras);
            }
        } else {
            AppLog.e(TAG, "All cameras failed to start recording");
            isRecording = false;
            // 清理所有录制器
            for (String key : keys) {
                VideoRecorder recorder = recorders.get(key);
                if (recorder != null) {
                    recorder.release();
                }
            }
            // 通知上层完全失败
            if (statusCallback != null) {
                statusCallback.onCameraStatusUpdate("all", "recording_failed");
            }
            // 同时通知 recordingStatusCallback（如果有设置）
            if (recordingStatusCallback != null) {
                recordingStatusCallback.onPartialRecordingStart(activeCameras, failedCameras);
            }
        }
        
        // 清理状态
        pendingRecordingStart = null;
        sessionConfiguredCount = 0;
        expectedSessionCount = 0;
    }

    private boolean isFrameStable(String key, long nowMs) {
        SingleCamera camera = cameras.get(key);
        if (camera == null) {
            return false;
        }
        long last = camera.getLastFrameTimestampMs();
        return last > 0 && (nowMs - last) <= RECORDING_STABLE_FRAME_MAX_AGE_MS;
    }

    private List<String> getUnstableCameras(List<String> keys, long nowMs) {
        List<String> unstable = new ArrayList<>();
        for (String key : keys) {
            Boolean ready = cameraSessionReady.get(key);
            if (ready == null || !ready) {
                unstable.add(key);
                continue;
            }
            if (!isFrameStable(key, nowMs)) {
                unstable.add(key);
            }
        }
        return unstable;
    }

    /**
     * 使用软编码开始录制（L6/L7 模式）
     * 使用 OpenGL 渲染 + MediaCodec 编码 + MediaMuxer 写入
     * @param timestamp 时间戳
     * @param enabledCameras 要录制的摄像头位置集合，为 null 时录制所有摄像头
     */
    private boolean startCodecRecording(String timestamp, Set<String> enabledCameras) {
        AppLog.d(TAG, "Starting CODEC recording with timestamp: " + timestamp);

        // 重置首次写入通知标志（每次录制只通知一次）
        hasNotifiedFirstDataWritten = false;

        // AutoCam (#5, #18): where it goes (a full or missing stick: the car), room made there, a unique moment (#7)
        AppConfig appConfig = new AppConfig(context);
        File saveDir = chooseRecordingDirs(appConfig, Math.max(1, getActiveCameraKeys().size()),
                overrideSegmentDurationMs > 0 ? overrideSegmentDurationMs : appConfig.getSegmentDurationMs(),
                appConfig.getActualFrameRate(25));
        timestamp = startTimestamp(timestamp);
        currentRecordingTimestamp = timestamp;

        List<String> allKeys = withoutBlocked(getActiveCameraKeys());
        if (allKeys.isEmpty()) {
            AppLog.e(TAG, "No active cameras for codec recording");
            return false;
        }

        // 如果指定了摄像头列表，过滤 keys
        final List<String> keys;
        if (enabledCameras != null && !enabledCameras.isEmpty()) {
            List<String> filteredKeys = new ArrayList<>();
            for (String key : allKeys) {
                if (enabledCameras.contains(key)) {
                    filteredKeys.add(key);
                }
            }
            keys = filteredKeys;
            AppLog.d(TAG, "Filtered codec recording cameras: " + keys);
        } else {
            keys = allKeys;
        }

        if (keys.isEmpty()) {
            AppLog.e(TAG, "No enabled cameras for codec recording after filtering");
            return false;
        }

        // 获取录制配置（使用上面已创建的 appConfig）
        // 如果有临时覆盖值（远程录制），使用覆盖值；否则使用配置值
        long segmentDurationMs = (overrideSegmentDurationMs > 0) 
                ? overrideSegmentDurationMs 
                : appConfig.getSegmentDurationMs();
        if (overrideSegmentDurationMs > 0) {
            AppLog.d(TAG, "Codec segment duration (override for remote recording): " + (segmentDurationMs / 1000) + " seconds");
        } else {
            AppLog.d(TAG, "Codec segment duration: " + (segmentDurationMs / 1000) + " seconds (" + appConfig.getSegmentDurationMinutes() + " minutes)");
        }
        
        // 获取帧率配置（根据帧率等级设置计算）
        int targetFrameRate = appConfig.getActualFrameRate(25);  // 使用25fps降低CPU占用
        AppLog.d(TAG, "Codec target frame rate: " + targetFrameRate + " fps (level: " + appConfig.getFramerateLevel() + ")");

        // 清理之前的软编码录制器
        for (CodecVideoRecorder recorder : codecRecorders.values()) {
            recorder.release();
        }
        codecRecorders.clear();

        // 为每个摄像头创建软编码录制器并准备
        boolean prepareSuccess = true;
        final Map<String, CodecVideoRecorder> toPrepare = new LinkedHashMap<>();
        final Map<String, String> preparePaths = new LinkedHashMap<>();
        for (String key : keys) {
            SingleCamera camera = cameras.get(key);
            if (camera == null) {
                continue;
            }

            // 获取摄像头的实际预览分辨率
            Size previewSize = camera.getPreviewSize();
            if (previewSize == null) {
                AppLog.e(TAG, "Camera " + key + " preview size not available, using fallback 1280x800");
                previewSize = new Size(1280, 800);
            }
            
            // 最大编码分辨率限制（H.264 编码器硬件限制，固定值）
            final int MAX_ENCODE_SIZE = 4096;
            
            // 计算调整后的编码分辨率（防止超大分辨率摄像头导致编码失败）
            int encodeWidth = previewSize.getWidth();
            int encodeHeight = previewSize.getHeight();
            if (encodeWidth > MAX_ENCODE_SIZE || encodeHeight > MAX_ENCODE_SIZE) {
                float widthRatio = (float) MAX_ENCODE_SIZE / encodeWidth;
                float heightRatio = (float) MAX_ENCODE_SIZE / encodeHeight;
                float scaleFactor = Math.min(widthRatio, heightRatio);
                encodeWidth = ((int) (encodeWidth * scaleFactor) / 2) * 2;  // 确保是偶数
                encodeHeight = ((int) (encodeHeight * scaleFactor) / 2) * 2;
                if (encodeWidth < 2) encodeWidth = 2;
                if (encodeHeight < 2) encodeHeight = 2;
                AppLog.w(TAG, "Camera " + key + " codec resolution adjusted: " + 
                        previewSize.getWidth() + "x" + previewSize.getHeight() + " -> " + 
                        encodeWidth + "x" + encodeHeight + " (max: " + MAX_ENCODE_SIZE + ")");
            }
            
            // 计算码率（基于调整后的分辨率和帧率）
            int bitrate = appConfig.getActualBitrate(encodeWidth, encodeHeight, targetFrameRate);

            // 创建软编码录制器（使用调整后的分辨率）
            CodecVideoRecorder codecRecorder = new CodecVideoRecorder(
                    camera.getCameraId(), 
                    encodeWidth, 
                    encodeHeight
            );

            // 设置统一时间戳提供者（确保多路摄像头分段切换时使用相同时间戳）
            codecRecorder.setTimestampProvider(segmentTimestampProvider);

            // 设置录制参数
            codecRecorder.setSegmentDuration(segmentDurationMs);
            codecRecorder.setBitRate(bitrate);
            codecRecorder.setFrameRate(targetFrameRate);
            // AutoCam (#26): the bit rate set above follows the quality setting (it was overridden by a fixed level)
            codecRecorder.setForceH264(appConfig.isForceH264Encoding());

            AppLog.d(TAG, "Codec recording params for " + key + ": " +
                    encodeWidth + "x" + encodeHeight +
                    " @ " + targetFrameRate + "fps, " + AppConfig.formatBitrate(bitrate));

            // 设置时间水印（从配置读取，使用方法开头已创建的 appConfig）
            codecRecorder.setWatermarkEnabled(appConfig.isTimestampWatermarkEnabled());

            // 设置回调
            codecRecorder.setCallback(new RecordCallback() {
                @Override
                public void onRecordStart(String cameraId) {
                    AppLog.d(TAG, "Codec recording started for camera " + cameraId);
                }

                @Override
                public void onRecordStop(String cameraId) {
                    AppLog.d(TAG, "Codec recording stopped for camera " + cameraId);
                }

                @Override
                public void onRecordError(String cameraId, String error) {
                    AppLog.e(TAG, "Codec recording error for camera " + cameraId + ": " + error);
                }

                @Override
                public void onPrepareSegmentSwitch(String cameraId, int currentSegmentIndex) {
                    AppLog.d(TAG, "Codec prepare segment switch for camera " + cameraId + " (current segment: " + currentSegmentIndex + ")");
                    // 软编码录制器使用独立的 SurfaceTexture，不需要暂停 Camera CaptureSession
                    // 但为了一致性，我们记录日志
                }

                @Override
                public void onSegmentSwitch(String cameraId, int newSegmentIndex, String completedFilePath) {
                    AppLog.d(TAG, "Codec segment switch for camera " + cameraId + " to segment " + newSegmentIndex);
                    
                    // 如果使用中转写入，将上一个分段的文件传输到最终目录
                    if (useRelayWrite && finalSaveDir != null && newSegmentIndex > 0 && completedFilePath != null) {
                        // 传输已完成的文件（由回调提供确切路径，避免传输正在录制的新文件）
                        scheduleRelayTransfer(completedFilePath);
                    }
                    
                    // 通知分段切换回调（只通知一次，第一个触发的摄像头会通知）
                    if (newSegmentIndex > lastNotifiedSegmentIndex) {
                        lastNotifiedSegmentIndex = newSegmentIndex;
                        checkSpaceForNextSegment();
                        if (segmentSwitchCallback != null) segmentSwitchCallback.onSegmentSwitch(newSegmentIndex);
                    }
                }

                @Override
                public void onCorruptedFilesDeleted(String cameraId, List<String> deletedFiles, int lostSeconds) {
                    reportLost(key, lostSeconds);
                }

                @Override
                public void onRecordingRebuildRequested(String cameraId, String reason) {
                    // CodecVideoRecorder 通常不会触发此回调，但为了接口完整性实现
                    AppLog.e(TAG, "Codec recording rebuild requested for camera " + cameraId + ", reason: " + reason);
                    // Codec 模式不需要回退，记录日志即可
                }

                @Override
                public void onFirstDataWritten(String cameraId) {
                    AppLog.d(TAG, "Codec first data written for camera " + cameraId);
                    // 只在第一个摄像头首次写入时通知外部（每次录制只通知一次）
                    if (!hasNotifiedFirstDataWritten && firstDataWrittenCallback != null) {
                        hasNotifiedFirstDataWritten = true;
                        AppLog.d(TAG, "Notifying external: first data written, recording truly started");
                        mainHandler.post(() -> firstDataWrittenCallback.onFirstDataWritten());
                    }
                }
            });

            // 准备录制
            String path = new File(saveDir, timestamp + "_" + key + ".mp4").getAbsolutePath();
            AppLog.d(TAG, "Preparing codec recording for " + key + " with size: " + previewSize.getWidth() + "x" + previewSize.getHeight());
            toPrepare.put(key, codecRecorder);
            preparePaths.put(key, path);
        }

        // AutoCam (#26): the cameras' encoders are set up at the same time, each on its own thread (one after the other
        // on the UI thread, this held it for the sum of them)
        final Map<String, android.graphics.SurfaceTexture> prepared = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.CountDownLatch prepareDone = new java.util.concurrent.CountDownLatch(toPrepare.size());
        com.kooo.evcam.straight.Straightener.recorderStarts(true);
        for (Map.Entry<String, CodecVideoRecorder> e : toPrepare.entrySet()) {
            final String key = e.getKey();
            final CodecVideoRecorder rec = e.getValue();
            final String path = preparePaths.get(key);
            new Thread(() -> {
                try {
                    android.graphics.SurfaceTexture st = rec.prepareRecording(path);
                    if (st != null) prepared.put(key, st);
                } catch (Exception ex) {
                    AppLog.e(TAG, "Codec prepare failed for " + key + ": " + ex.getMessage());
                } finally {
                    prepareDone.countDown();
                }
            }, "AutoCamPrepare-" + key).start();
        }
        try {
            if (!prepareDone.await(8, java.util.concurrent.TimeUnit.SECONDS)) {
                AppLog.e(TAG, "Codec prepare timed out");
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } finally {
            com.kooo.evcam.straight.Straightener.recorderStarts(false);
        }
        for (Map.Entry<String, CodecVideoRecorder> e : toPrepare.entrySet()) {
            codecRecorders.put(e.getKey(), e.getValue());  // released with the others on failure
            if (!prepared.containsKey(e.getKey())) {
                AppLog.e(TAG, "Failed to prepare codec recording for " + e.getKey());
                prepareSuccess = false;
            }
        }
        for (Map.Entry<String, CodecVideoRecorder> e : toPrepare.entrySet()) {
            if (!prepareSuccess) break;  // no record surface is handed to a camera for a recording that won't start
            String key = e.getKey();
            CodecVideoRecorder codecRecorder = e.getValue();
            SingleCamera camera = cameras.get(key);
            if (camera == null) {
                continue;
            }
            // 将 SurfaceTexture 设置给 Camera（通过 Surface）
            // AutoCam (P3): the recorder's own Surface, released with the recorder (was a new one per recording, never released)
            android.view.Surface recordSurface = codecRecorder.getRecordSurface();
            camera.setRecordSurface(recordSurface, true);  // Codec 模式
        }

        if (!prepareSuccess) {
            AppLog.e(TAG, "Failed to prepare codec recording");
            // 清理已准备的录制器
            for (CodecVideoRecorder recorder : codecRecorders.values()) {
                recorder.release();
            }
            codecRecorders.clear();
            return false;
        }

        // 重新创建摄像头会话
        synchronized (sessionLock) {
            sessionConfiguredCount = 0;
            expectedSessionCount = keys.size();
            cameraSessionReady.clear();
            cameraRecordingActive.clear();
        }

        for (String key : keys) {
            SingleCamera camera = cameras.get(key);
            if (camera != null) {
                camera.recreateSession();
            }
        }

        final List<String> recordingKeys = new ArrayList<>(keys);
        pendingRecordingStart = () -> executeCodecRecordingStart(recordingKeys, 0, false);

        // 设置超时机制
        sessionTimeoutRunnable = () -> {
            AppLog.w(TAG, "Session configuration timeout, starting codec recording with available cameras");
            synchronized (sessionLock) {
                final Runnable recordingTask = pendingRecordingStart;
                if (recordingTask != null) {
                    pendingRecordingStart = null;
                    recordingTask.run();
                }
                sessionConfiguredCount = 0;
                expectedSessionCount = 0;
            }
        };
        mainHandler.postDelayed(sessionTimeoutRunnable, 3000);

        return true;
    }

    private void executeCodecRecordingStart(List<String> keys, int stableAttempt, boolean forcedReopen) {
        AppLog.d(TAG, "Attempting to start codec recording...");
        if (startCancelled) {
            AppLog.d(TAG, "Codec recording start dropped: a stop came first");
            return;
        }
        if (isRecording) {
            AppLog.w(TAG, "Codec recording already active, skipping duplicate start");
            synchronized (sessionLock) {
                pendingRecordingStart = null;
                sessionConfiguredCount = 0;
                expectedSessionCount = 0;
                cameraSessionReady.clear();
                cameraRecordingActive.clear();
            }
            if (sessionTimeoutRunnable != null) {
                mainHandler.removeCallbacks(sessionTimeoutRunnable);
                sessionTimeoutRunnable = null;
            }
            return;
        }

        long now = System.currentTimeMillis();
        List<String> unstable = getUnstableCameras(keys, now);
        if (!unstable.isEmpty()) {
            if (stableAttempt < MAX_STABLE_WAIT_ATTEMPTS) {
                AppLog.w(TAG, "Waiting for stable frames before codec recording, attempt " + (stableAttempt + 1) +
                        "/" + MAX_STABLE_WAIT_ATTEMPTS + ", unstable=" + unstable);
                mainHandler.postDelayed(() -> executeCodecRecordingStart(keys, stableAttempt + 1, forcedReopen), STABLE_WAIT_INTERVAL_MS);
                return;
            }
            if (!forcedReopen) {
                AppLog.w(TAG, "Codec frames still unstable after wait, forcing reopen all cameras once: " + unstable);
                forceReopenAllCameras();
                // 延迟等待摄像头重新打开和会话配置完成
                mainHandler.postDelayed(() -> {
                    // 检查哪些摄像头实际可用且会话已配置
                    List<String> availableKeys = new ArrayList<>();
                    for (String key : keys) {
                        SingleCamera camera = cameras.get(key);
                        Boolean ready = cameraSessionReady.get(key);
                        if (camera != null && camera.isCameraOpened() && ready != null && ready) {
                            availableKeys.add(key);
                        }
                    }
                    AppLog.d(TAG, "After force reopen, available cameras with ready session: " + availableKeys);
                    if (!availableKeys.isEmpty()) {
                        executeCodecRecordingStart(availableKeys, 0, true);
                    } else {
                        // 没有摄像头会话就绪，尝试只为实际打开的摄像头重新准备录制
                        AppLog.w(TAG, "No camera sessions ready after force reopen, re-preparing for available cameras only");
                        // 找出实际打开的摄像头
                        List<String> openedCameras = new ArrayList<>();
                        for (String key : keys) {
                            SingleCamera camera = cameras.get(key);
                            if (camera != null && camera.isCameraOpened()) {
                                openedCameras.add(key);
                            }
                        }
                        AppLog.d(TAG, "Opened cameras: " + openedCameras);
                        if (!openedCameras.isEmpty()) {
                            // 重新准备只为这些摄像头
                            reprepareCodecRecordingForCameras(openedCameras);
                        } else {
                            AppLog.e(TAG, "No cameras opened after force reopen");
                            isRecording = false;
                        }
                    }
                }, 2000);  // 增加等待时间到2秒，确保会话配置完成
                return;
            }
            AppLog.w(TAG, "Codec frames still unstable after force reopen, will try to start anyway: " + unstable);
            // 强制重新打开后仍然不稳定，直接尝试启动录制（不再跳过）
            unstable.clear();
        }

        boolean anyActive = false;
        int activeCount = 0;

        AppLog.d(TAG, "executeCodecRecordingStart: keys=" + keys + ", codecRecorders=" + codecRecorders.keySet() + ", cameraSessionReady=" + cameraSessionReady);

        for (String key : keys) {
            Boolean ready = cameraSessionReady.get(key);
            AppLog.d(TAG, "Checking camera " + key + ": ready=" + ready + ", codecRecorder=" + codecRecorders.get(key) + ", forcedReopen=" + forcedReopen);
            // 强制重新打开后，跳过 session ready 检查，直接尝试启动录制
            if (!forcedReopen && (ready == null || !ready)) {
                AppLog.w(TAG, "Camera " + key + " session not ready, skipping");
                continue;
            }
            // 帧稳定性检查：如果已经尝试了最大次数并强制重新打开过，就不再检查帧稳定性
            // 这样可以确保在后台启动录制时，即使帧暂时不稳定也能开始录制
            if (!unstable.isEmpty() && !forcedReopen && !isFrameStable(key, System.currentTimeMillis())) {
                AppLog.w(TAG, "Camera " + key + " frame not stable, skipping (forcedReopen=" + forcedReopen + ")");
                continue;
            }
            CodecVideoRecorder codecRecorder = codecRecorders.get(key);
            if (codecRecorder == null) {
                AppLog.e(TAG, "Camera " + key + " codecRecorder is null");
                continue;
            }
            if (codecRecorder.isRecording()) {
                anyActive = true;
                activeCount++;
                continue;
            }
            AppLog.d(TAG, "Starting codec recording for camera " + key);
            boolean started = codecRecorder.startRecording();
            AppLog.d(TAG, "Camera " + key + " startRecording returned: " + started + ", isRecording=" + codecRecorder.isRecording());
            if (started || codecRecorder.isRecording()) {
                anyActive = true;
                activeCount++;
                AppLog.d(TAG, "Camera " + key + " codec recording started successfully");
            } else {
                AppLog.e(TAG, "Failed to start codec recording for " + key);
            }
        }

        if (anyActive) {
            lastNotifiedSegmentIndex = -1;
            isRecording = true;
            AppLog.d(TAG, activeCount + " camera(s) started codec recording successfully");
        } else {
            AppLog.e(TAG, "Failed to start codec recording on all cameras");
            isRecording = false;
            for (CodecVideoRecorder recorder : codecRecorders.values()) {
                recorder.release();
            }
            codecRecorders.clear();
        }

        synchronized (sessionLock) {
            pendingRecordingStart = null;
            sessionConfiguredCount = 0;
            expectedSessionCount = 0;
            cameraSessionReady.clear();
            cameraRecordingActive.clear();
        }
        if (sessionTimeoutRunnable != null) {
            mainHandler.removeCallbacks(sessionTimeoutRunnable);
            sessionTimeoutRunnable = null;
        }
    }

    /**
     * 重新准备 Codec 录制（只为指定的摄像头）
     * 用于强制重新打开后，只为实际可用的摄像头准备录制
     */
    private void reprepareCodecRecordingForCameras(List<String> cameraKeys) {
        if (startCancelled) {
            AppLog.d(TAG, "Codec re-prepare dropped: a stop came first");
            return;
        }
        AppLog.d(TAG, "Re-preparing codec recording for cameras: " + cameraKeys);

        // 清理之前的录制器（只保留指定摄像头的）
        for (Map.Entry<String, CodecVideoRecorder> entry : new ArrayList<>(codecRecorders.entrySet())) {
            if (!cameraKeys.contains(entry.getKey())) {
                entry.getValue().release();
                codecRecorders.remove(entry.getKey());
            }
        }

        // 获取录制目录 (AutoCam: the folder this recording chose at its start)
        File saveDir = currentSaveDir != null ? currentSaveDir : StorageHelper.getRecordingDir(context);
        if (!saveDir.exists()) {
            saveDir.mkdirs();
        }

        // 生成新的时间戳 (AutoCam #7: unique)
        String timestamp = uniqueTimestamp(new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()));

        // 为每个指定的摄像头准备录制
        boolean prepareSuccess = true;
        for (String key : cameraKeys) {
            SingleCamera camera = cameras.get(key);
            if (camera == null) {
                continue;
            }

            // 获取摄像头的实际预览分辨率
            Size previewSize = camera.getPreviewSize();
            if (previewSize == null) {
                previewSize = new Size(1280, 800);
            }

            // 创建软编码录制器
            CodecVideoRecorder codecRecorder = new CodecVideoRecorder(
                    camera.getCameraId(),
                    previewSize.getWidth(),
                    previewSize.getHeight()
            );

            // 设置录制参数
            AppConfig appConfig = new AppConfig(context);
            codecRecorder.setSegmentDuration(appConfig.getSegmentDurationMs());
            codecRecorder.setBitRate(appConfig.getActualBitrate(previewSize.getWidth(), previewSize.getHeight(), 25));  // 使用25fps降低CPU占用
            codecRecorder.setFrameRate(appConfig.getActualFrameRate(25));  // 使用25fps降低CPU占用
            codecRecorder.setForceH264(appConfig.isForceH264Encoding());
            codecRecorder.setWatermarkEnabled(appConfig.isTimestampWatermarkEnabled());
            codecRecorder.setTimestampProvider(segmentTimestampProvider);

            // 准备录制
            String path = new File(saveDir, timestamp + "_" + key + ".mp4").getAbsolutePath();
            android.graphics.SurfaceTexture surfaceTexture = codecRecorder.prepareRecording(path);
            if (surfaceTexture == null) {
                AppLog.e(TAG, "Failed to prepare codec recording for " + key);
                prepareSuccess = false;
                break;
            }

            // 将 SurfaceTexture 设置给 Camera
            android.view.Surface recordSurface = codecRecorder.getRecordSurface();
            camera.setRecordSurface(recordSurface, true);

            // AutoCam (#18): the recorder this one replaces is released (its MediaCodec was leaked before)
            CodecVideoRecorder replaced = codecRecorders.put(key, codecRecorder);
            if (replaced != null && replaced != codecRecorder) {
                try { replaced.release(); } catch (Exception e) { AppLog.e(TAG, "Error releasing the replaced codec recorder", e); }
            }
        }

        if (!prepareSuccess) {
            AppLog.e(TAG, "Failed to re-prepare codec recording");
            for (CodecVideoRecorder recorder : codecRecorders.values()) {
                recorder.release();
            }
            codecRecorders.clear();
            isRecording = false;
            return;
        }

        // 重新创建摄像头会话
        synchronized (sessionLock) {
            sessionConfiguredCount = 0;
            expectedSessionCount = cameraKeys.size();
            cameraSessionReady.clear();
            cameraRecordingActive.clear();
        }

        for (String key : cameraKeys) {
            SingleCamera camera = cameras.get(key);
            if (camera != null) {
                camera.recreateSession();
            }
        }

        // 设置待处理的录制启动任务
        final List<String> recordingKeys = new ArrayList<>(cameraKeys);
        pendingRecordingStart = () -> executeCodecRecordingStart(recordingKeys, 0, true);

        // 设置超时机制
        sessionTimeoutRunnable = () -> {
            AppLog.w(TAG, "Re-prepare session configuration timeout");
            synchronized (sessionLock) {
                final Runnable recordingTask = pendingRecordingStart;
                if (recordingTask != null) {
                    pendingRecordingStart = null;
                    mainHandler.post(recordingTask);
                }
            }
        };
        mainHandler.postDelayed(sessionTimeoutRunnable, 3000);
    }

    /**
     * 停止录制所有摄像头
     */
    public void stopRecording() {
        stopRecording(false);
    }

    /**
     * 停止录制所有摄像头（异步执行，避免阻塞主线程）
     * @param skipRelayTransfer 是否跳过自动传输（用于远程录制，上传完成后再传输）
     */
    public void stopRecording(boolean skipRelayTransfer) {
        AppLog.d(TAG, "stopRecording called, isRecording=" + isRecording + ", useCodecRecording=" + useCodecRecording + ", skipRelayTransfer=" + skipRelayTransfer);

        // 立即标记停止状态，防止新的录制请求
        final boolean wasRecording = isRecording;
        isRecording = false;
        startCancelled = true;     // AutoCam (#18): a start still on its way is dropped

        // AutoCam (#4, #6): everything the stop thread needs is taken here, on the caller's thread, before a new
        // recording can begin: its own codec recorders (the map is emptied for the next recording), the folders and
        // the relay flag (finalSaveDir was nulled below before the thread read it, so the last segment never reached
        // the stick), and which start it belongs to.
        final List<String> keys = getActiveCameraKeys();
        final Map<String, CodecVideoRecorder> myCodecRecorders = new LinkedHashMap<>(codecRecorders);
        codecRecorders.clear();
        final Map<String, VideoRecorder> myRecorders = new LinkedHashMap<>(recorders);
        final boolean myRelay = useRelayWrite;
        final File myFinalDir = finalSaveDir;
        final File myTempDir = currentSaveDir;
        final int mySerial = startSerial;
        stopsInProgress.incrementAndGet();

        // 清理待处理的录制启动任务和会话计数器
        synchronized (sessionLock) {
            if (pendingRecordingStart != null) {
                AppLog.d(TAG, "Cancelling pending recording start");
                pendingRecordingStart = null;
            }
            sessionConfiguredCount = 0;
            expectedSessionCount = 0;
        }
        if (sessionTimeoutRunnable != null) {
            mainHandler.removeCallbacks(sessionTimeoutRunnable);
            sessionTimeoutRunnable = null;
        }

        // 在后台线程执行停止操作，避免阻塞主线程
        new Thread(() -> {
            try {
                if (!wasRecording) {
                    AppLog.w(TAG, "Not recording, but cleaning up anyway");
                    for (String key : keys) {
                        try {
                            VideoRecorder recorder = myRecorders.get(key);
                            if (recorder != null && mySerial == startSerial) {
                                recorder.release();
                            }
                        } catch (Exception e) {
                            AppLog.e(TAG, "Error releasing recorder for " + key, e);
                        }
                    }
                    for (CodecVideoRecorder codecRecorder : myCodecRecorders.values()) {
                        try {
                            codecRecorder.release();
                        } catch (Exception e) {
                            AppLog.e(TAG, "Error releasing codec recorder", e);
                        }
                    }
                    return;
                }

                // 停止软编码录制（带超时保护）
                if (!myCodecRecorders.isEmpty()) {
                    AppLog.d(TAG, "Stopping codec recorders...");
                    for (CodecVideoRecorder codecRecorder : myCodecRecorders.values()) {
                        try {
                            codecRecorder.stopRecording();
                        } catch (Exception e) {
                            AppLog.e(TAG, "Error stopping codec recorder", e);
                        }
                    }
                    for (CodecVideoRecorder recorder : myCodecRecorders.values()) {
                        try {
                            recorder.release();
                        } catch (Exception e) {
                            AppLog.e(TAG, "Error releasing codec recorder", e);
                        }
                    }
                }

                // 停止 MediaRecorder 录制（带超时保护）
                for (String key : keys) {
                    try {
                        VideoRecorder recorder = myRecorders.get(key);
                        if (recorder != null && recorder.isRecording()) {
                            recorder.stopRecording();
                        }
                    } catch (Exception e) {
                        AppLog.e(TAG, "Error stopping recorder for " + key, e);
                    }
                }

                // 在主线程清理摄像头会话（使用短延迟确保录制器已完全停止）
                // AutoCam (#6): not if a new recording started meanwhile (it set its own record surfaces)
                mainHandler.postDelayed(() -> {
                    if (mySerial != startSerial || isRecording) {
                        AppLog.d(TAG, "A new recording started meanwhile: its sessions are left as they are");
                        return;
                    }
                    for (String key : keys) {
                        try {
                            SingleCamera camera = cameras.get(key);
                            if (camera != null) {
                                camera.clearRecordSurface();
                                camera.recreateSession();
                            }
                        } catch (Exception e) {
                            AppLog.e(TAG, "Error clearing record surface for " + key, e);
                        }
                    }
                }, 100);

                // 如果使用中转写入，将临时目录中的所有文件传输到最终目录
                // AutoCam (#4): with the folders taken above; files a newer recording writes are left to it (the
                // transfer waits for a file that is still being written)
                if (myRelay && myFinalDir != null && !skipRelayTransfer) {
                    File tempDir = myTempDir != null ? myTempDir : new File(context.getCacheDir(), FileTransferManager.TEMP_VIDEO_DIR);
                    final File[] filesToTransfer = tempDir.exists()
                            ? tempDir.listFiles((dir, name) -> name.endsWith(".mp4")) : null;
                    AppLog.d(TAG, "Scheduling relay transfer for remaining files: " + (filesToTransfer != null ? filesToTransfer.length : 0));
                    mainHandler.postDelayed(() -> transferSpecificTempFiles(myFinalDir, filesToTransfer), 500);
                }
                AppLog.d(TAG, "stopRecording completed successfully");
            } catch (Exception e) {
                AppLog.e(TAG, "Error in stopRecording", e);
            } finally {
                stopsInProgress.decrementAndGet();
                if (mySerial == startSerial && !isRecording) com.kooo.evcam.drive.RecorderPulse.reset();
            }
        }, "StopRecording-" + System.currentTimeMillis()).start();
        if (mySerial == startSerial) {
            useRelayWrite = false;
            finalSaveDir = null;
        }
        com.kooo.evcam.drive.RecorderPulse.reset();

        // 清理 Watchdog 回退状态
        currentRecordingTimestamp = null;
        currentEnabledCameras = null;
        rebuildAttemptCount = 0;
        isRebuildingRecording = false;  // 重置重建标志

        AppLog.d(TAG, "All cameras stopped recording");
    }

    /**
     * 处理录制重建请求（Watchdog 触发）
     * 
     * 重建策略：
     * 1. 第一次触发：尝试重建 MediaRecorder（不切换模式）
     * 2. 第二次触发：如果录制模式为"Auto"，则切换到 Codec 模式
     * 3. 已在 Codec 模式或非自动模式：不再处理
     * 
     * 注意：多个摄像头可能同时触发此方法，需要防重入保护
     * 
     * @param cameraId 触发重建的相机ID
     * @param reason 重建原因
     */
    private void handleRecordingRebuildRequest(String cameraId, String reason) {
        // 【关键】防重入保护：多个摄像头可能同时触发 Watchdog
        // 只处理第一个触发的请求，忽略后续的
        synchronized (this) {
            if (isRebuildingRecording) {
                AppLog.w(TAG, "Recording rebuild already in progress, ignoring request from camera " + cameraId);
                return;
            }
            isRebuildingRecording = true;
        }
        
        rebuildAttemptCount++;
        AppLog.w(TAG, "Handling recording rebuild request from camera " + cameraId + 
                ", reason: " + reason + ", attempt: " + rebuildAttemptCount);
        
        // 如果已经在 Codec 模式，则不再处理
        if (useCodecRecording) {
            AppLog.w(TAG, "Already using Codec recording, no further fallback available");
            isRebuildingRecording = false;
            return;
        }
        
        // 保存当前录制参数
        final String savedTimestamp = currentRecordingTimestamp;
        final Set<String> savedEnabledCameras = currentEnabledCameras;
        
        if (savedTimestamp == null) {
            AppLog.w(TAG, "No recording timestamp saved, cannot rebuild");
            isRebuildingRecording = false;
            return;
        }
        
        // 停止当前录制（不清理状态）
        stopRecordingForRebuild();
        
        // 注意：不自动清除调试标志，让用户通过 UI 手动控制
        // 调试模式作为持久开关，直到用户手动关闭
        
        // 检查是否需要回退到 Codec
        if (rebuildAttemptCount >= CODEC_FALLBACK_THRESHOLD) {
            // 达到阈值，检查是否可以回退到 Codec
            AppConfig appConfig = new AppConfig(context);
            String recordingMode = appConfig.getRecordingMode();
            
            if (AppConfig.RECORDING_MODE_AUTO.equals(recordingMode)) {
                // 自动模式：切换到 Codec 录制
                AppLog.w(TAG, "Rebuild attempt " + rebuildAttemptCount + " failed, switching to Codec mode...");
                
                mainHandler.postDelayed(() -> {
                    try {
                        // 生成新的时间戳（避免文件名冲突）
                        String newTimestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
                        
                        AppLog.d(TAG, "Restarting recording with Codec mode, new timestamp: " + newTimestamp);
                        useCodecRecording = true;  // 切换到 Codec 模式
                        startCodecRecording(newTimestamp, savedEnabledCameras);
                        
                        // 通知外部时间戳已更新（用于远程录制查找文件）
                        if (timestampUpdateCallback != null) {
                            timestampUpdateCallback.onTimestampUpdated(newTimestamp);
                        }
                        
                        // 通知外部发生了 Codec 回退
                        if (codecFallbackCallback != null) {
                            codecFallbackCallback.onCodecFallback();
                        }
                    } finally {
                        isRebuildingRecording = false;  // 重建完成
                    }
                }, 500);
            } else {
                // 非自动模式，只能再次尝试 MediaRecorder
                AppLog.w(TAG, "Recording mode is '" + recordingMode + "' (not auto), retrying MediaRecorder...");
                
                mainHandler.postDelayed(() -> {
                    try {
                        String newTimestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
                        AppLog.d(TAG, "Retrying MediaRecorder recording, new timestamp: " + newTimestamp);
                        startMediaRecorderRecording(newTimestamp, savedEnabledCameras);
                        
                        // 通知外部时间戳已更新（用于远程录制查找文件）
                        if (timestampUpdateCallback != null) {
                            timestampUpdateCallback.onTimestampUpdated(newTimestamp);
                        }
                    } finally {
                        isRebuildingRecording = false;  // 重建完成
                    }
                }, 500);
            }
        } else {
            // 未达到阈值，先尝试重建 MediaRecorder
            AppLog.w(TAG, "Rebuild attempt " + rebuildAttemptCount + ", retrying MediaRecorder first...");
            
            mainHandler.postDelayed(() -> {
                try {
                    // 生成新的时间戳（避免文件名冲突）
                    String newTimestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
                    
                    AppLog.d(TAG, "Restarting recording with MediaRecorder, new timestamp: " + newTimestamp);
                    startMediaRecorderRecording(newTimestamp, savedEnabledCameras);
                    
                    // 通知外部时间戳已更新（用于远程录制查找文件）
                    if (timestampUpdateCallback != null) {
                        timestampUpdateCallback.onTimestampUpdated(newTimestamp);
                    }
                } finally {
                    isRebuildingRecording = false;  // 重建完成
                }
            }, 500);
        }
    }
    
    /**
     * 为重建停止录制（不清理 Watchdog 状态）
     * 使用 reset() 而不是 release()，以便保留 Handler/Thread 供重建时使用
     */
    private void stopRecordingForRebuild() {
        AppLog.d(TAG, "Stopping recording for rebuild...");
        
        List<String> keys = getActiveCameraKeys();
        
        // 重置 MediaRecorder 录制器（保留 Handler/Thread）
        for (String key : keys) {
            VideoRecorder recorder = recorders.get(key);
            if (recorder != null) {
                recorder.reset();  // 重置而不是释放，保留 Handler/Thread
            }
        }
        
        // 清理摄像头会话
        for (String key : keys) {
            SingleCamera camera = cameras.get(key);
            if (camera != null) {
                camera.clearRecordSurface();
                camera.recreateSession();
            }
        }
        
        isRecording = false;
    }
    
    /**
     * 调度将指定的已完成文件传输到最终目录
     * @param completedFilePath 已完成录制的文件完整路径
     */
    private void scheduleRelayTransfer(String completedFilePath) {
        if (finalSaveDir == null || completedFilePath == null) {
            return;
        }
        
        File tempFile = new File(completedFilePath);
        if (!tempFile.exists()) {
            AppLog.w(TAG, "Completed file does not exist: " + completedFilePath);
            return;
        }
        
        // 检查文件大小，避免传输空文件或损坏文件
        if (tempFile.length() < 1024) {
            AppLog.w(TAG, "Completed file too small, skipping transfer: " + completedFilePath + " (" + tempFile.length() + " bytes)");
            return;
        }
        
        File targetFile = new File(finalSaveDir, tempFile.getName());
        
        AppLog.d(TAG, "Scheduling relay transfer: " + tempFile.getName() + 
                " -> " + targetFile.getAbsolutePath());
        
        FileTransferManager transferManager = FileTransferManager.getInstance(context);
        transferManager.addTransferTask(tempFile, targetFile, 
                new FileTransferManager.TransferCallback() {
            @Override
            public void onTransferComplete(File sourceFile, File targetFile) {
                AppLog.d(TAG, "Relay transfer complete: " + targetFile.getName());
            }
            
            @Override
            public void onTransferFailed(File sourceFile, File targetFile, String error) {
                AppLog.e(TAG, "Relay transfer failed: " + sourceFile.getName() + " - " + error);
            }
        });
    }
    
    /**
     * 将临时目录中的所有视频文件传输到最终目录
     * @param targetDir 目标目录
     */
    private void transferAllTempFiles(File targetDir) {
        if (targetDir == null) {
            AppLog.w(TAG, "Target directory is null, skipping transfer");
            return;
        }
        
        File tempDir = new File(context.getCacheDir(), FileTransferManager.TEMP_VIDEO_DIR);
        if (!tempDir.exists()) {
            AppLog.d(TAG, "Temp directory does not exist");
            return;
        }
        
        File[] files = tempDir.listFiles((dir, name) -> name.endsWith(".mp4"));
        
        // 确保 FileTransferManager 已启动
        FileTransferManager.getInstance(context).start();
        
        transferSpecificTempFiles(targetDir, files);
    }
    
    /**
     * 将指定的临时视频文件传输到最终目录
     * 【重要】此方法只传输预先指定的文件列表，避免传输在调用后新创建的文件
     * @param targetDir 目标目录
     * @param files 要传输的文件列表（在调用前收集）
     */
    private void transferSpecificTempFiles(File targetDir, File[] files) {
        if (targetDir == null) {
            AppLog.w(TAG, "Target directory is null, skipping transfer");
            return;
        }
        
        if (files == null || files.length == 0) {
            AppLog.d(TAG, "No temp files to transfer");
            return;
        }
        
        AppLog.d(TAG, "Transferring " + files.length + " temp file(s) to " + targetDir.getAbsolutePath());
        
        FileTransferManager transferManager = FileTransferManager.getInstance(context);
        
        // 确保 FileTransferManager 已启动（如果从后台服务录制，可能未启动）
        transferManager.start();
        
        for (File tempFile : files) {
            // 检查文件是否仍然存在（可能已经被删除或移动）
            if (!tempFile.exists()) {
                AppLog.d(TAG, "Skipping non-existent file: " + tempFile.getName());
                continue;
            }
            
            // 跳过空文件（可能是正在被其他录制使用的新文件）
            if (tempFile.length() == 0) {
                AppLog.d(TAG, "Skipping empty file (may be in use): " + tempFile.getName());
                continue;
            }
            
            File targetFile = new File(targetDir, tempFile.getName());
            
            transferManager.addTransferTask(tempFile, targetFile, 
                    new FileTransferManager.TransferCallback() {
                @Override
                public void onTransferComplete(File sourceFile, File targetFile) {
                    AppLog.d(TAG, "Transfer complete: " + targetFile.getName());
                }
                
                @Override
                public void onTransferFailed(File sourceFile, File targetFile, String error) {
                    AppLog.e(TAG, "Transfer failed: " + sourceFile.getName() + " - " + error);
                }
            });
        }
    }

    /**
     * 释放所有资源
     * 添加完善的清理逻辑和异常保护
     */
    public void release() {
        AppLog.d(TAG, "Releasing MultiCameraManager resources");
        gone = true;
        
        try {
            // 1. 首先清理所有待执行的 Handler 任务（防止内存泄漏）
            if (mainHandler != null) {
                mainHandler.removeCallbacksAndMessages(null);
            }
            
            // 2. 清理超时 Runnable 引用
            if (sessionTimeoutRunnable != null) {
                sessionTimeoutRunnable = null;
            }
            pendingRecordingStart = null;
            
            // 3. 重置会话配置计数器
            synchronized (sessionLock) {
                sessionConfiguredCount = 0;
                expectedSessionCount = 0;
            }
            
            // 4. 停止录制
            try {
                stopRecording();
            } catch (Exception e) {
                AppLog.e(TAG, "Error stopping recording during release", e);
            }
            
            // 5. 关闭所有摄像头
            try {
                closeAllCameras();
            } catch (Exception e) {
                AppLog.e(TAG, "Error closing cameras during release", e);
            }
            
            // 6. 释放 VideoRecorder
            for (VideoRecorder recorder : recorders.values()) {
                try {
                    recorder.release();
                } catch (Exception e) {
                    AppLog.e(TAG, "Error releasing VideoRecorder", e);
                }
            }
            
            // 7. 释放 CodecVideoRecorder
            for (CodecVideoRecorder codecRecorder : codecRecorders.values()) {
                try {
                    codecRecorder.release();
                } catch (Exception e) {
                    AppLog.e(TAG, "Error releasing CodecVideoRecorder", e);
                }
            }
            
        } catch (Exception e) {
            AppLog.e(TAG, "Unexpected error during release", e);
        } finally {
            // 8. 清理集合（确保执行）
            cameras.clear();
            recorders.clear();
            codecRecorders.clear();
            isRecording = false;
            isRebuildingRecording = false;
            currentRecordingTimestamp = null;
            currentEnabledCameras = null;
            AppLog.d(TAG, "All resources released");
        }
    }

    /**
     * release() 后 cameras map 为空，此方法用于外部判断实例是否已失效。
     */
    public boolean isReleased() {
        return cameras.isEmpty();
    }

    /**
     * 是否正在录制
     */
    public boolean isRecording() {
        return isRecording;
    }

    /**
     * 拍照（所有活动的摄像头顺序拍照，避免资源耗尽）
     */
    /**
     * 拍照（所有摄像头，自动生成时间戳）
     */
    public void takePicture() {
        // 生成统一的时间戳
        String timestamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
                .format(new java.util.Date());
        takePicture(timestamp);
    }

    /**
     * 拍照（所有摄像头，使用指定的时间戳）
     * @param timestamp 统一的时间戳，用于所有摄像头的文件命名
     */
    public void takePicture(String timestamp) {
        List<String> keys = getActiveCameraKeys();
        if (keys.isEmpty()) {
            AppLog.e(TAG, "No active cameras for taking picture");
            return;
        }

        AppLog.d(TAG, "Taking picture with " + keys.size() + " camera(s) using timestamp: " + timestamp);

        // 快速拍照，每个摄像头间隔300ms触发拍照，但保存文件时按顺序延迟1秒
        for (int i = 0; i < keys.size(); i++) {
            final String key = keys.get(i);
            final int captureDelay = i * 300;      // 拍照触发延迟：300ms（快速抓拍画面）
            final int saveDelay = i * 1000;        // 文件保存延迟：1秒（分散磁盘I/O）

            mainHandler.postDelayed(() -> {
                SingleCamera camera = cameras.get(key);
                if (camera != null && camera.isConnected()) {
                    AppLog.d(TAG, "Taking picture with camera " + key);
                    camera.takePicture(timestamp, saveDelay);  // 传递统一时间戳和保存延迟
                } else {
                    AppLog.w(TAG, "Camera " + key + " not available for taking picture");
                }
            }, captureDelay);
        }
    }

    /** AutoCam 1.3.0: without a camera that the car's own software holds. The others don't wait for it, and no empty video is made. */
    private List<String> withoutBlocked(List<String> keys) {
        List<String> others = new ArrayList<>();
        for (String k : keys) if (!BlockedCamera.get(context).isBlocked(k)) others.add(k);
        return others.isEmpty() ? keys : others;
    }

    private List<String> getActiveCameraKeys() {
        if (!activeCameraKeys.isEmpty()) {
            return new ArrayList<>(activeCameraKeys);
        }
        List<String> keys = new ArrayList<>();
        int opened = 0;
        Set<String> openedIds = new HashSet<>();
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            if (opened >= maxOpenCameras) {
                break;
            }
            SingleCamera camera = entry.getValue();
            String id = camera.getCameraId();
            if (!openedIds.add(id)) {
                continue;
            }
            keys.add(entry.getKey());
            opened++;
        }
        return keys;
    }

    /**
     * 检查是否有已连接的相机
     */
    public boolean hasConnectedCameras() {
        for (SingleCamera camera : cameras.values()) {
            if (camera.isConnected()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 获取已连接的相机数量
     */
    public int getConnectedCameraCount() {
        int count = 0;
        for (SingleCamera camera : cameras.values()) {
            if (camera.isConnected()) {
                count++;
            }
        }
        return count;
    }

    /**
     * 生命周期：暂停所有摄像头（App退到后台时调用）
     * 注意：如果正在录制，不应该调用此方法
     */
    public void pauseAllCamerasByLifecycle() {
        AppLog.d(TAG, "Pausing all cameras by lifecycle");
        for (SingleCamera camera : cameras.values()) {
            camera.pauseByLifecycle();
        }
    }

    /**
     * 生命周期：恢复所有摄像头（App返回前台时调用）
     */
    public void resumeAllCamerasByLifecycle() {
        AppLog.d(TAG, "Resuming all cameras by lifecycle");
        for (SingleCamera camera : cameras.values()) {
            camera.resumeByLifecycle();
        }
    }

    /**
     * 检查并修复摄像头连接（返回前台时调用）
     * 如果发现摄像头断开，自动重新打开
     * @return 需要重新打开的摄像头数量
     */
    public int checkAndRepairCameras() {
        if (repairSuppressed) {
            return 0;
        }
        int disconnectedCount = 0;
        
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            SingleCamera camera = entry.getValue();
            if (!camera.isConnected()) {
                // AutoCam (#26): a camera that is opening, waiting for its next reconnect try (backoff), or held by
                // another app (the car's 360 view) is left to that; forceReopen would cancel the backoff and fight
                if (camera.isOpeningOrBackingOff()) {
                    continue;
                }
                disconnectedCount++;
                AppLog.d(TAG, "Camera " + entry.getKey() + " reconnecting...");
                camera.forceReopen();
            }
        }
        
        if (disconnectedCount > 0) {
            AppLog.d(TAG, disconnectedCount + " camera(s) reconnecting");
        }
        
        return disconnectedCount;
    }

    /**
     * 强制重新打开所有摄像头（用于从后台返回前台时）
     */
    public void forceReopenAllCameras() {
        AppLog.d(TAG, "Force reopening all cameras...");
        repairSuppressed = false;
        for (SingleCamera camera : cameras.values()) {
            camera.forceReopen();
        }
    }

    /**
     * 获取所有摄像头当前使用的分辨率信息
     * @return 格式化的分辨率信息字符串
     */
    /**
     * 获取所有摄像头的实时调试信息（FPS + 分辨率）
     */
    public String getDebugStats() {
        StringBuilder sb = new StringBuilder();
        String[] order = {"front", "back", "left", "right"};
        String[] labels = {"Front", "Rear", "Left", "Right"};
        for (int i = 0; i < order.length; i++) {
            SingleCamera camera = cameras.get(order[i]);
            if (camera == null) continue;
            if (sb.length() > 0) sb.append("\n");
            android.util.Size previewSize = camera.getPreviewSize();
            String res = previewSize != null
                    ? previewSize.getWidth() + "×" + previewSize.getHeight()
                    : "-";
            float fps = camera.getCurrentFps();
            sb.append(labels[i]).append("(").append(camera.getCameraId()).append(") ");
            sb.append(String.format(java.util.Locale.US, "%.1f fps  ", fps));
            sb.append(res);
        }
        return sb.toString();
    }

    public String getCameraResolutionsInfo() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, SingleCamera> entry : cameras.entrySet()) {
            String key = entry.getKey();
            SingleCamera camera = entry.getValue();
            String cameraId = camera.getCameraId();
            Size previewSize = camera.getPreviewSize();
            
            if (sb.length() > 0) {
                sb.append("\n");
            }
            
            sb.append(key).append(" (Camera ").append(cameraId).append("): ");
            if (previewSize != null) {
                sb.append(previewSize.getWidth()).append("×").append(previewSize.getHeight());
            } else {
                sb.append("Uninitialized");
            }
        }
        return sb.toString();
    }
}
