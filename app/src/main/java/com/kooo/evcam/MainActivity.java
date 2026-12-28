package com.kooo.evcam;


import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Bundle;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.kooo.evcam.camera.ImageAdjustManager;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.camera.SingleCamera;
import com.kooo.evcam.telegram.TelegramApiClient;
import com.kooo.evcam.telegram.TelegramBotManager;
import com.kooo.evcam.telegram.TelegramConfig;
import com.kooo.evcam.remote.RemoteCommandDispatcher;
import com.kooo.evcam.remote.handler.RemoteCommandHandler;
import com.kooo.evcam.drive.DriveRecordingManager;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";
    private static final int REQUEST_PERMISSIONS = 100;
    
    // 静态实例引用（用于悬浮窗等外部组件访问）
    private static MainActivity instance;

    // EVCam Car: start without being seen (boot, car start, recording while driving)
    public static final String EXTRA_HIDDEN = "evcamcar_hidden";
    public static final String EXTRA_DRIVE_START = "evcamcar_drive_start";
    public static final String EXTRA_DRIVE_WARM = "evcamcar_drive_warm";   // car3: open the cameras in P, no recording
    /** AutoCam (#1): create this screen hidden while in P, cameras left closed, then step back at once. */
    public static final String EXTRA_HOST = "autocam_host";
    /**
     * AutoCam (#13): the one way in for the app's own starts (hidden starts, the floating record button, remote
     * commands): a non-exported alias of this activity. Their extras are ignored when they come through the exported
     * launcher entry, so no other app can make AutoCam record, start hidden or run a remote command.
     */
    public static final String HIDDEN_ALIAS = "com.kooo.evcam.InternalStart";
    /** AutoCam 1.1.0: the steering-wheel key: Live cameras over the whole screen. */
    public static final String EXTRA_LARGE_VIEW = "autocam_large_view";
    /** A page to open ("recording", "sentry", ...): for the tests and screenshots, harmless from outside. */
    public static final String EXTRA_SECTION = "section";
    private static final String[] INTERNAL_EXTRAS = {EXTRA_HIDDEN, EXTRA_DRIVE_START, EXTRA_DRIVE_WARM, EXTRA_HOST,
            "remote_action", "remote_wake_up", "remote_duration", "auto_start_recording", "telegram_chat_id", EXTRA_LARGE_VIEW};
    private boolean hostOnlyStart = false;
    private boolean exitReleaseDone = false;

    /** An intent for the app's own starts of this screen (see HIDDEN_ALIAS), hidden. */
    public static Intent hiddenStartIntent(Context context) {
        Intent i = internalStartIntent(context);
        i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        i.putExtra(EXTRA_HIDDEN, true);
        return i;
    }

    /** An intent for the app's own starts of this screen through the non-exported alias. */
    public static Intent internalStartIntent(Context context) {
        Intent i = new Intent();
        i.setClassName(context.getPackageName(), HIDDEN_ALIAS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static boolean viaInternalAlias(Intent i) {
        return i != null && i.getComponent() != null && HIDDEN_ALIAS.equals(i.getComponent().getClassName());
    }

    /** AutoCam (#13): the internal extras count only through the alias. */
    private static void dropInternalExtrasIfExternal(Intent i) {
        if (i == null || viaInternalAlias(i) || i.getExtras() == null) return;
        boolean dropped = false;
        for (String k : INTERNAL_EXTRAS) {
            if (i.hasExtra(k)) { i.removeExtra(k); dropped = true; }
        }
        if (dropped) AppLog.w(TAG, "Start through the launcher entry with internal extras: ignored");
    }
    private static final long HIDDEN_PHASE_MAX_MS = 30000;   // the emulator once took 11 s for the first frame
    private boolean hiddenPhase = false;      // started hidden and not yet moved back
    private boolean windowHidden = false;     // the window is transparent and not touchable
    private boolean quietRecordingToasts = false;
    private boolean driveStartPending = false;
    private Runnable driveStartRunnable;
    private boolean driveWarmPending = false;      // car3: opening the cameras in P without recording
    private Runnable driveWarmRunnable;
    private boolean keepServiceOnStop = false;     // car3: a stop that keeps the cameras open keeps the service too
    private Runnable hiddenSafetyRunnable;

    // 根据Android版本动态获取需要的权限
    private String[] getRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+
            return new String[]{
                    Manifest.permission.CAMERA   // AutoCam: no RECORD_AUDIO, no sound is recorded
            };
        } else {
            // Android 12及以下
            return new String[]{
                    Manifest.permission.CAMERA,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE
            };
        }
    }

    private AutoFitTextureView textureFront, textureBack, textureLeft, textureRight;
    // 调试信息覆盖层（连点5下空白处显示）
    private TextView tvDebugOverlay;
    private boolean debugOverlayVisible = false;
    private final android.os.Handler debugUpdateHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable debugUpdateRunnable;

    private Button btnStartRecord;
    private com.kooo.evcam.ui.MainScreen mainScreen;   // AutoCam: the main screen's pill, chip, badges (car layout only)
    private MultiCameraManager cameraManager;

    public MultiCameraManager getCameraManager() {
        if (cameraManager == null) {
            cameraManager = com.kooo.evcam.camera.CameraManagerHolder.getInstance().getCameraManager();
        }
        return cameraManager;
    }
    private ImageAdjustManager imageAdjustManager;  // 亮度/降噪调节管理器
    private int textureReadyCount = 0;  // 记录准备好的TextureView数量
    private int requiredTextureCount = 4;  // 需要准备好的TextureView数量（根据摄像头数量）
    private boolean isRecording = false;  // 录制状态标志
    private boolean isInBackground = false;  // 是否在后台
    private boolean pendingRemoteCommand = false;  // 是否有待处理的远程命令
    private boolean isRemoteWakeUp = false;  // 是否是远程命令唤醒的（用于完成后自动退回后台）
    private boolean hasBeenResumedOnce = false;  // Activity 是否已经完全恢复过一次（用于区分新创建和已存在）
    
    // 防双击保护
    private long lastRecordButtonClickTime = 0;  // 上次点击录制按钮的时间
    private static final long RECORD_BUTTON_CLICK_INTERVAL = 1000;  // 最小点击间隔（1秒）
    
    // 录制异常提示防抖
    private static final long RECORDING_LOST_REPEAT_MS = 10 * 60_000L;
    private boolean isAutoRecordingPending = false;  // 标记自动录制已计划但尚未开始（防止 onPause 关闭摄像头）
    
    
    // 主题切换后恢复录制相关
    private boolean shouldResumeRecordingAfterRecreate = false;  // 主题切换后是否需要恢复录制
    private long savedRecordingStartTime = 0;  // 保存的录制开始时间（用于计时器恢复）
    private int savedSegmentCount = 1;  // 保存的分段数
    
    // 摄像头重连防抖相关
    private android.os.Handler reopenCameraHandler;  // 重新打开摄像头的 Handler
    private Runnable reopenCameraRunnable;  // 重新打开摄像头的 Runnable
    
    // 息屏录制相关
    private android.content.BroadcastReceiver screenStateReceiver;  // 屏幕状态广播接收器
    private android.content.BroadcastReceiver backgroundCommandReceiver;  // 后台切换广播接收器
    private android.content.BroadcastReceiver toggleRecordingReceiver;  // 录制切换广播接收器（来自悬浮窗）
    private android.content.BroadcastReceiver usbStateReceiver;  // USB 存储设备状态广播接收器
    private android.os.Handler screenStateHandler;  // 息屏/亮屏延迟处理
    private Runnable screenOffBackgroundRunnable;  // 息屏退后台的延迟任务
    private boolean isScreenOff = false;  // 当前是否息屏
    private static final long SCREEN_OFF_BACKGROUND_DELAY_MS = 15000;  // 息屏后等待15秒（退后台）
    
    
    // 车型配置相关
    private AppConfig appConfig;
    private int configuredCameraCount = 4;  // 配置的摄像头数量

    // the running recording
    private long recordingStartTime = 0;  // 录制开始时间
    private int currentSegmentCount = 1;  // 当前分段数
    // the frame (rail and pages) and the camera view for driving
    private com.kooo.evcam.ui.AppShell shell;
    private com.kooo.evcam.ui.LargeView largeView;

    public com.kooo.evcam.ui.AppShell shell() { return shell; }

    // 远程录制相关
    private android.os.Handler autoStopHandler;  // 自动停止录制的 Handler
    private Runnable autoStopRunnable;  // 自动停止录制的 Runnable
    private String remoteRecordingTimestamp;  // 远程录制统一时间戳（用于文件命名和查找）
    private boolean isRemoteRecording = false;  // 是否正在进行远程录制
    private boolean wasManualRecordingBeforeRemote = false;  // 远程录制前是否有手动录制在进行
    private int pendingRemoteDurationSeconds = 0;  // 待启动的远程录制时长（等待首次写入后启动定时器）
    private boolean isPreparingRecording = false;  // 是否正在准备录制（等待首次写入）

    // Telegram 远程服务相关
    private TelegramConfig telegramConfig;
    private TelegramApiClient telegramApiClient;
    private TelegramBotManager telegramBotManager;
    private volatile String telegramError;   // why the last connection failed, for the page "Phone"
    public String telegramError() { return telegramError; }
    private long pendingTelegramChatId = 0;  // 待处理的 Telegram Chat ID

    // 状态信息提供者（必须保持强引用，否则会被 GC 回收导致远程状态查询失败）
    private RemoteServiceManager.StatusInfoProvider statusInfoProvider;
    
    // 存储清理管理器
    private StorageCleanupManager storageCleanupManager;
    
    // 远程命令分发器（重构后的统一入口）
    private RemoteCommandDispatcher remoteCommandDispatcher;
    
    private boolean waitingForConsent;     // AutoCam 1.2.5: ended in onCreate, nothing was set up

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!Consent.mayRun(this)) {     // AutoCam 1.2.5: a new install: the terms first; this screen starts again after the yes
            waitingForConsent = true;
            if (!isHiddenIntent(getIntent())) ConsentActivity.ask(this, null);
            finish();
            return;
        }
        instance = this;  // 设置静态实例引用
        AppLog.init(this);
        dropInternalExtrasIfExternal(getIntent());   // AutoCam (#13)

        // EVCam Car: a start for recording in the background is never shown (see applyHiddenWindow).
        if (isHiddenIntent(getIntent())) {
            hiddenPhase = true;
            applyHiddenWindow();
            if (getIntent().getBooleanExtra(EXTRA_HOST, false)) {
                getIntent().removeExtra(EXTRA_HOST);
                hostOnlyStart = true;     // AutoCam (#1): only exist, cameras closed
                AppLog.d(TAG, "Host start: the screen is created hidden in P, cameras stay closed");
            }
        }

        appConfig = new AppConfig(this);
        com.kooo.evcam.ui.Upgrade.run(this, appConfig);   // settings that no longer exist are put back once
        
        // 重置U盘回退提示标志（每次冷启动重置）
        AppConfig.resetSdFallbackFlag();
        
        // the EX5 has four cameras; another car what it has (AutoCam 1.2.3); "phone" (two) is for the emulator tests
        setContentView(R.layout.activity_main);
        configuredCameraCount = appConfig.getCameraCount();
        requiredTextureCount = configuredCameraCount;
        setupStatusBar();
        initViews();

        // 检查是否需要在主题切换后恢复录制
        if (savedInstanceState != null) {
            boolean wasRecording = savedInstanceState.getBoolean("wasRecording", false);
            if (wasRecording) {
                shouldResumeRecordingAfterRecreate = true;
                savedRecordingStartTime = savedInstanceState.getLong("recordingStartTime", 0);
                savedSegmentCount = savedInstanceState.getInt("segmentCount", 1);
                AppLog.d(TAG, "onCreate: 检测到主题切换，需要恢复录制 - savedStartTime=" + savedRecordingStartTime + ", savedSegment=" + savedSegmentCount);
            }
        }

        // 检查是否首次启动（EVCam Car: not during a hidden start: the guide waits for the first time the app is opened）
        if (!hiddenPhase) {
            com.kooo.evcam.ui.FirstSteps.showOnce(this, appConfig);
        }

        // 初始化 Telegram 配置
        telegramConfig = new TelegramConfig(this);

        // 初始化自动停止 Handler
        autoStopHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        
        // 初始化远程录制时间戳
        remoteRecordingTimestamp = null;
        
        // 初始化远程命令分发器
        initRemoteCommandDispatcher();

        // 权限检查，但不立即初始化摄像头
        // 等待TextureView准备好后再初始化
        if (!checkPermissions()) {
            if (hiddenPhase) {
                // EVCam Car: no permission dialog over another app; it is asked when the app is opened.
                AppLog.w(TAG, "Hidden start without camera/storage permissions: nothing to record, back to the background");
                DriveRecordingManager.get(this).onAutoStartFailed("permissions missing");
                finishHiddenPhase();
            } else {
                requestPermissions();
            }
        }

        // Telegram, if it is set up and set to connect by itself: the service may have started it already
        if (telegramConfig.isConfigured() && telegramConfig.isAutoStart()) {
            if (RemoteServiceManager.getInstance().isTelegramStartingOrRunning()) {
                takeTelegramFromService();
                if (telegramApiClient == null || telegramBotManager == null) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::takeTelegramFromService, 500);
                }
            } else {
                startTelegramService();
            }
        }

        // 注册状态信息提供者，让远程服务能获取完整的状态信息
        // 注意：必须保持强引用（statusInfoProvider 成员变量），否则 WeakReference 会导致对象被 GC
        statusInfoProvider = new RemoteServiceManager.StatusInfoProvider() {
            @Override
            public String getFullStatusInfo() {
                // 直接使用外部类引用，因为 statusInfoProvider 的生命周期与 MainActivity 绑定
                if (!isDestroyed()) {
                    return buildStatusInfo();
                }
                return null; // 返回 null 会触发使用基本状态信息
            }
        };
        RemoteServiceManager.getInstance().setStatusInfoProvider(statusInfoProvider);
        AppLog.d(TAG, "StatusInfoProvider 已注册");

        // 启动定时保活任务（车机必需，始终开启）
        KeepAliveManager.startKeepAliveWork(this);
        AppLog.d(TAG, "定时保活任务已启动");
        
        // 防止休眠（PARTIAL，不亮屏）：WakeLock 主要在 CameraForegroundService 中维护，这里作为备份
        WakeUpHelper.acquirePersistentWakeLock(this);
        
        // 启动存储清理任务（如果用户设置了限制）
        storageCleanupManager = new StorageCleanupManager(this);
        storageCleanupManager.start();
        
        // 启动文件传输服务（用于U盘中转写入模式）
        FileTransferManager.getInstance(this).start();

        // EVCam Car: upstream's start at boot / after a restart of the service with "Auto-Start Recording" is gone;
        // the only automatic start is the car's gear (DriveRecordingManager, hidden start below).

        // EVCam Car: started to record because the car left P (DriveRecordingManager)
        if (getIntent().getBooleanExtra(EXTRA_DRIVE_START, false)) {
            getIntent().removeExtra(EXTRA_DRIVE_START);
            beginDriveStart();
        }
        // car3: started to open the cameras in P, ready to record
        if (getIntent().getBooleanExtra(EXTRA_DRIVE_WARM, false)) {
            getIntent().removeExtra(EXTRA_DRIVE_WARM);
            beginDriveWarm();
        }
        DriveRecordingManager.get(this).ensureRunning();

        // 检查是否是从录制悬浮按钮启动（需要自动开始录制）
        boolean autoStartRecording = getIntent().getBooleanExtra("auto_start_recording", false);
        if (autoStartRecording) {
            getIntent().removeExtra("auto_start_recording");
            AppLog.d(TAG, "从录制悬浮按钮启动，准备自动开始录制");
            // 标记自动录制等待中，防止 onPause 关闭摄像头
            isAutoRecordingPending = true;
            // 延迟等待摄像头初始化完成（需要更长时间确保摄像头完全准备好）
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (cameraManager != null && !cameraManager.isRecording()) {
                    // 确保摄像头已连接
                    if (!cameraManager.hasConnectedCameras()) {
                        AppLog.d(TAG, "摄像头未连接，先打开摄像头");
                        cameraManager.openAllCameras();
                    }
                    // 再等待一段时间确保摄像头完全准备好
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        if (cameraManager != null && cameraManager.hasConnectedCameras() && !cameraManager.isRecording()) {
                            AppLog.d(TAG, "摄像头已准备好，自动开始录制");
                            startRecording();
                            // 录制开始后，延迟将 Activity 移到后台（让用户看到录制已开始）
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                if (isRecording) {
                                    AppLog.d(TAG, "录制已开始，将 Activity 移到后台");
                                    moveTaskToBack(true);
                                }
                            }, 1500);
                        } else {
                            AppLog.w(TAG, "摄像头未准备好，无法开始录制");
                            isAutoRecordingPending = false;
                            say("The cameras are not ready yet. Try again in a moment.");
                        }
                    }, 2000);
                }
            }, 1000);
        }

        // 检查是否有启动时传入的远程命令（冷启动）
        handleRemoteCommandFromIntent(getIntent());

        // 启动悬浮窗服务（如果已启用）
        if (appConfig.isFloatingWindowEnabled() && WakeUpHelper.hasOverlayPermission(this)) {
            FloatingWindowService.start(this);
            AppLog.d(TAG, "悬浮窗服务已启动");
            
            // 延迟发送当前状态（等待服务启动完成）
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                // 发送当前录制状态
                broadcastCurrentRecordingState();
                // 应用在前台，隐藏悬浮窗
                FloatingWindowService.sendAppForegroundState(this, shell == null || !"screen".equals(shell.current()));   // on their own page the buttons show
            }, 500);
        }

        // 启动录制悬浮按钮服务（如果已启用，默认开启）
        if (appConfig.isRecordingFloatingEnabled() && WakeUpHelper.hasOverlayPermission(this)) {
            Intent intent = new Intent(this, com.kooo.evcam.service.RecordingFloatingService.class);
            intent.setAction(com.kooo.evcam.service.RecordingFloatingService.ACTION_SHOW);
            startService(intent);
            AppLog.d(TAG, "录制悬浮按钮服务已启动");
        }

        // the side cameras' windows and the steering-wheel key listen to the car too
        DriveRecordingManager.get(this).ensureRunning();

        // 初始化息屏录制检测
        initScreenStateReceiver();

        if (savedInstanceState != null && savedInstanceState.getString("page") != null) shell.show(savedInstanceState.getString("page"));
        openFromIntent(getIntent());
    }

    /** Uses the Telegram connection that the foreground service made before this screen existed. */
    private void takeTelegramFromService() {
        telegramApiClient = RemoteServiceManager.getInstance().getTelegramApiClient();
        telegramBotManager = RemoteServiceManager.getInstance().getTelegramBotManager();
        if (telegramApiClient != null && remoteCommandDispatcher != null) remoteCommandDispatcher.setTelegramApiClient(telegramApiClient);
    }

    /** The parts of an intent that choose what is shown. */
    private void openFromIntent(Intent i) {
        if (i == null || hiddenPhase) return;
        if (i.getBooleanExtra(EXTRA_LARGE_VIEW, false)) {
            i.removeExtra(EXTRA_LARGE_VIEW);
            com.kooo.evcam.ui.kit.Kit.closeBoxes();
            openLargeView(null, true);
        }
        String page = i.getStringExtra(EXTRA_SECTION);
        if (page != null) {
            i.removeExtra(EXTRA_SECTION);
            com.kooo.evcam.ui.kit.Kit.closeBoxes();
            closeLargeInPlace();
            if (page.startsWith("large")) openLargeView(page.length() > 6 ? page.substring(6) : null, false);
            else shell.show(page);
        }
    }

    // ==================== AutoCam 1.1.0: the large view ====================

    /** Live cameras over the whole screen. byKey: opened with the steering-wheel key, closing goes back to what was there. */
    public void openLargeView(String camera, boolean byKey) {
        if (configuredCameraCount == 0) { say("There is no camera here that AutoCam can use."); return; }
        shell.showLive();
        largeEnds = false;
        largeView.open(camera, byKey);
        driveHandler.removeCallbacks(largeWatch);
        driveHandler.postDelayed(largeWatch, 500);
    }

    /** Closed by hand (or Back). */
    public void closeLargeView() {
        boolean byKey = largeView.byKey();
        closeLargeInPlace();
        if (byKey) moveTaskToBack(true);
    }

    /** The steering-wheel key once more: what was there before comes back. */
    public void closeByKey() {
        closeLargeInPlace();
        moveTaskToBack(true);
    }

    private void closeLargeInPlace() {
        driveHandler.removeCallbacks(largeWatch);
        largeEnds = false;
        if (largeView != null) largeView.close();
    }

    /** The driver sees the cameras now: Live cameras, large or not. For the steering-wheel key. */
    public boolean isLiveOnScreen() { return !isInBackground && !windowHidden && shell != null && shell.isLive(); }

    /** The large view was interrupted by R or by the car's own 360 view: it does not come back after it. */
    private boolean largeEnds = false;

    /**
     * R and the car's own 360 view end the large view. While they last nothing is moved or changed (the car hides its
     * 360 view as soon as another task comes to the front); once they are over, it is closed as if by hand.
     */
    private final Runnable largeWatch = new Runnable() {
        @Override public void run() {
            if (largeView == null || !largeView.isOpen()) return;
            int gear = gearNow();
            boolean front = !isInBackground && !windowHidden;
            if (gear == com.kooo.evcam.drive.DriveSignalSource.GEAR_REVERSE) largeEnds = true;
            else if (largeEnds && front) {
                AppLog.d(TAG, "Large view closed after R or the 360 view");
                closeLargeView();
                return;
            }
            if (front || largeEnds) driveHandler.postDelayed(this, 500);
        }
    };

    private static int gearNow() {
        DriveRecordingManager m = DriveRecordingManager.peek();
        return m != null ? m.gearNow() : -1;
    }

    private boolean is360InFront() {
        return com.kooo.evcam.drive.ForegroundApp.isInFront(this, DriveRecordingManager.AVM_PACKAGE);
    }

    /** What is said to the person: a line at the bottom of the screen while AutoCam shows, a toast otherwise. */
    public void say(String text) {
        if (shell != null && !isInBackground && !windowHidden) shell.kit().snackbar(text);
        else Toast.makeText(getApplicationContext(), com.kooo.evcam.ui.kit.Kit.nice(text), Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        dropInternalExtrasIfExternal(intent);   // AutoCam (#13)
        intent.removeExtra(EXTRA_HOST);         // the screen exists already
        setIntent(intent);
        AppLog.d(TAG, "onNewIntent called");

        // EVCam Car: hidden start for recording, or the user opening the app
        if (isHiddenIntent(intent)) {
            if (isInBackground || windowHidden) {
                hiddenPhase = true;
                applyHiddenWindow();
            } else {
                AppLog.d(TAG, "Hidden start asked while the app is open on screen: it stays as it is");
            }
        } else if (windowHidden) {
            hiddenPhase = false;
            restoreVisibleWindow();
        }
        if (intent.getBooleanExtra(EXTRA_DRIVE_START, false)) {
            intent.removeExtra(EXTRA_DRIVE_START);
            beginDriveStart();
        }
        if (intent.getBooleanExtra(EXTRA_DRIVE_WARM, false)) {
            intent.removeExtra(EXTRA_DRIVE_WARM);
            beginDriveWarm();
        }

        openFromIntent(intent);

        // 处理远程命令
        handleRemoteCommandFromIntent(intent);

        // 处理从录制悬浮按钮启动（需要自动开始录制）
        boolean autoStartRecording = intent.getBooleanExtra("auto_start_recording", false);
        if (autoStartRecording) {
            intent.removeExtra("auto_start_recording");
            AppLog.d(TAG, "从录制悬浮按钮启动（onNewIntent），准备自动开始录制");
            // 标记自动录制等待中，防止 onPause 关闭摄像头
            isAutoRecordingPending = true;
            // 延迟等待摄像头准备好
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (cameraManager != null && !cameraManager.isRecording()) {
                    // 确保摄像头已连接
                    if (!cameraManager.hasConnectedCameras()) {
                        AppLog.d(TAG, "摄像头未连接，先打开摄像头");
                        cameraManager.openAllCameras();
                    }
                    // 再等待一段时间确保摄像头完全准备好
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        if (cameraManager != null && cameraManager.hasConnectedCameras() && !cameraManager.isRecording()) {
                            AppLog.d(TAG, "摄像头已准备好，自动开始录制");
                            startRecording();
                            // 录制开始后，延迟将 Activity 移到后台
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                if (isRecording) {
                                    AppLog.d(TAG, "录制已开始，将 Activity 移到后台");
                                    moveTaskToBack(true);
                                }
                            }, 1500);
                        } else {
                            AppLog.w(TAG, "摄像头未准备好，无法开始录制");
                            isAutoRecordingPending = false;
                            say("The cameras are not ready yet. Try again in a moment.");
                        }
                    }, 2000);
                }
            }, 500);
        }
    }

    /**
     * 处理来自 Intent 的远程命令
     * 由 WakeUpHelper 启动时传入
     */
    private void handleRemoteCommandFromIntent(Intent intent) {
        if (intent == null) {
            return;
        }

        String action = intent.getStringExtra("remote_action");
        if (action == null || action.isEmpty()) {
            return;
        }

        AppLog.d(TAG, "Received remote command from intent: " + action);

        // 处理前台切换指令（不需要等待摄像头）
        if ("foreground".equals(action)) {
            intent.removeExtra("remote_action");
            AppLog.d(TAG, "Foreground command executed - app brought to front");
            // Activity 已经被启动到前台，不需要额外操作
            return;
        }
        
        // 注意：后台指令现在通过广播处理（WakeUpHelper.ACTION_MOVE_TO_BACKGROUND）
        // 不再通过 startActivity 方式，避免闪屏问题

        // 先切换到主界面（录制界面），确保显示正确的界面
        showRecordingInterface();
        AppLog.d(TAG, "Switched to recording interface");

        // 检查是否是 Telegram 命令
        String remoteSource = intent.getStringExtra("remote_source");
        if ("telegram".equals(remoteSource)) {
            long chatId = intent.getLongExtra("telegram_chat_id", 0);
            int duration = intent.getIntExtra("remote_duration", 60);
            
            // 清除 Intent 中的命令，避免重复执行
            intent.removeExtra("remote_action");
            intent.removeExtra("remote_source");
            
            AppLog.d(TAG, "Telegram command: action=" + action + ", chatId=" + chatId + ", duration=" + duration);
            
            // 标记有待处理的远程命令
            pendingRemoteCommand = true;
            
            // 判断是否应该在完成后返回后台
            boolean isRemoteWakeUpIntent = intent.getBooleanExtra("remote_wake_up", false);
            boolean wasAlreadyInForeground = hasBeenResumedOnce && !isInBackground;
            boolean shouldReturnToBackground = isRemoteWakeUpIntent && !isRecording && !wasAlreadyInForeground;
            
            if (shouldReturnToBackground) {
                isRemoteWakeUp = true;
                AppLog.d(TAG, "Telegram: Remote wake-up flag set, will return to background after completion");
            } else if (wasAlreadyInForeground) {
                isRemoteWakeUp = false;
                AppLog.d(TAG, "Telegram: App was in foreground, will stay in foreground after completion");
            } else {
                isRemoteWakeUp = false;
                AppLog.d(TAG, "Telegram: Recording in progress or no wake-up flag, staying in foreground");
            }
            
            // 延迟执行命令，等待摄像头准备好
            int delay = wasAlreadyInForeground ? 1500 : 3000;
            final String finalAction = action;
            
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                pendingRemoteCommand = false;
                
                // 检查摄像头是否准备好
                if (cameraManager == null) {
                    AppLog.e(TAG, "Telegram: CameraManager is null");
                    executeTelegramCommand(finalAction, chatId, duration);
                    return;
                }
                
                int connectedCount = cameraManager.getConnectedCameraCount();
                AppLog.d(TAG, "Telegram: Connected cameras: " + connectedCount);
                
                // 如果连接的摄像头不足，继续等待
                if (!cameraManager.hasConnectedCameras()) {
                    AppLog.w(TAG, "Telegram: No cameras connected yet, waiting 1.5s more...");
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        boolean hasCamera = cameraManager != null && cameraManager.hasConnectedCameras();
                        AppLog.d(TAG, "Telegram: After waiting, hasConnectedCameras: " + hasCamera);
                        executeTelegramCommand(finalAction, chatId, duration);
                    }, 1500);
                } else {
                    AppLog.d(TAG, "Telegram: Cameras ready, executing command");
                    executeTelegramCommand(finalAction, chatId, duration);
                }
            }, delay);
            return;
        }

        // commands without a sender: start or stop recording (the floating button and Telegram's /start_rec, /stop)
        intent.removeExtra("remote_action");
        pendingRemoteCommand = true;
        boolean wasOnScreen = hasBeenResumedOnce && !isInBackground;
        isRemoteWakeUp = intent.getBooleanExtra("remote_wake_up", false) && !isRecording && !wasOnScreen;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            pendingRemoteCommand = false;
            if (cameraManager == null || cameraManager.getConnectedCameraCount() >= configuredCameraCount) {
                executeCommand(action);
            } else {
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> executeCommand(action), 1500);
            }
        }, wasOnScreen ? 1500 : 3000);
    }

    private void executeCommand(String action) {
        if ("start_recording".equals(action)) executeStartPersistentRecording();
        else if ("stop_recording".equals(action)) executeStopRecordingAndBackground();
        else AppLog.w(TAG, "Unknown remote action: " + action);
    }

    /**
     * 执行 Telegram 远程命令
     */
    private void executeTelegramCommand(String action, long chatId, int duration) {
        AppLog.d(TAG, "Executing Telegram command: " + action);
        
        if ("record".equals(action)) {
            AppLog.d(TAG, "Telegram: Starting remote recording for " + duration + " seconds");
            if (remoteCommandDispatcher != null) {
                remoteCommandDispatcher.startTelegramRecording(chatId, duration);
            }
        } else if ("photo".equals(action)) {
            AppLog.d(TAG, "Telegram: Taking remote photo");
            if (remoteCommandDispatcher != null) {
                remoteCommandDispatcher.startTelegramPhoto(chatId);
            }
        } else {
            AppLog.w(TAG, "Telegram: Unknown action: " + action);
        }
    }

    /**
     * 执行启动持续录制（等同点击录制按钮）
     */
    private void executeStartPersistentRecording() {
        if (isRecording) {
            AppLog.d(TAG, "Already recording, skip");
            return;
        }
        
        startRecording();
        AppLog.d(TAG, "Persistent recording started");
        
        // 启动录制后不退到后台，保持前台
        isRemoteWakeUp = false;
    }
    
    /**
     * 执行停止录制并退到后台
     */
    private void executeStopRecordingAndBackground() {
        if (!isRecording) {
            AppLog.d(TAG, "Not recording, just move to background");
            moveTaskToBack(true);
            return;
        }
        
        stopRecording();
        AppLog.d(TAG, "Recording stopped");
        
        // 延迟退到后台
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            moveTaskToBack(true);
            AppLog.d(TAG, "Moved to background");
        }, 1000);
    }

    private void setupStatusBar() {
        getWindow().setStatusBarColor(getColor(R.color.kit_bg));
        getWindow().setNavigationBarColor(getColor(R.color.kit_bg));
        boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        getWindow().getDecorView().setSystemUiVisibility(night ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    }

    private void initViews() {
        textureFront = findViewById(R.id.texture_front);
        textureBack = findViewById(R.id.texture_back);
        textureLeft = findViewById(R.id.texture_left);
        textureRight = findViewById(R.id.texture_right);
        btnStartRecord = findViewById(R.id.btn_start_record);
        btnStartRecord.setOnClickListener(v -> toggleRecording());
        // AutoCam (#17): Hide leaves it running; Quit is on the App page, with a confirmation
        findViewById(R.id.btn_exit).setOnClickListener(v -> hideApp());
        findViewById(R.id.btn_take_photo).setOnClickListener(v -> takePicture());
        tvDebugOverlay = findViewById(R.id.tv_debug_overlay);

        textureFront.setSurfaceTextureListener(buildSurfaceListener("front"));
        textureBack.setSurfaceTextureListener(buildSurfaceListener("back"));
        if (configuredCameraCount >= 4) {
            textureLeft.setSurfaceTextureListener(buildSurfaceListener("left"));
            textureRight.setSurfaceTextureListener(buildSurfaceListener("right"));
        }

        shell = new com.kooo.evcam.ui.AppShell(this);
        mainScreen = new com.kooo.evcam.ui.MainScreen(this, new com.kooo.evcam.ui.MainScreen.Host() {
            @Override public boolean isRecording() { return isRecording || isRemoteRecording; }
            @Override public boolean isPreparing() { return isPreparingRecording; }
            @Override public long recordingStartedAt() { return isRecording ? recordingStartTime : 0; }
            @Override public MultiCameraManager cameras() { return cameraManager; }
            @Override public boolean isOnScreen() { return !isInBackground && !windowHidden; }
            @Override public void openPage(String id) { shell.show(id); }
            @Override public void openLarge(String camera) { openLargeView(camera, false); }
        });
        mainScreen.setCameraCount(configuredCameraCount);
        placeSideTiles();
        largeView = new com.kooo.evcam.ui.LargeView(this);
        mainScreen.setLargeView(largeView);
    }

    private TextureView.SurfaceTextureListener buildSurfaceListener(String cameraKey) {
        return new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull android.graphics.SurfaceTexture surface, int width, int height) {
                textureReadyCount++;
                AppLog.d(TAG, "TextureView " + cameraKey + " ready: " + textureReadyCount + "/" + requiredTextureCount);

                if (textureReadyCount >= requiredTextureCount && checkPermissions()) {
                    if (cameraManager == null) {
                        initCamera();
                    } else {
                        cameraManager.updatePreviewTextureViews(textureFront, textureBack, textureLeft, textureRight);
                    }
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull android.graphics.SurfaceTexture surface, int width, int height) {
                AppLog.d(TAG, "TextureView " + cameraKey + " size changed: " + width + "x" + height);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull android.graphics.SurfaceTexture surface) {
                textureReadyCount--;
                AppLog.d(TAG, "TextureView " + cameraKey + " destroyed, remaining: " + textureReadyCount);
                if (cameraManager != null) {
                    cameraManager.onPreviewTextureDestroyed(cameraKey);
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull android.graphics.SurfaceTexture surface) {
            }
        };
    }
    

    
    private void startRecordingTimer(long savedStartTime, int savedSegment) {
        recordingStartTime = savedStartTime > 0 ? savedStartTime : System.currentTimeMillis();
        currentSegmentCount = savedStartTime > 0 ? savedSegment : 1;
        if (mainScreen != null) mainScreen.refresh();
    }
    
    private void stopRecordingTimer() {
        recordingStartTime = 0;
        currentSegmentCount = 1;
    }
    
    /** A new file of the running recording began. */
    public void onSegmentSwitch(int newSegmentIndex) {
        currentSegmentCount = newSegmentIndex + 1;
        AppLog.d(TAG, "Next file: " + currentSegmentCount);
    }
    
    /**
     * 获取当前各摄像头的分辨率信息（供分辨率设置界面使用）
     * @return 格式化的分辨率信息字符串
     */
    public String getCurrentCameraResolutionsInfo() {
        if (cameraManager != null) {
            return cameraManager.getCameraResolutionsInfo();
        }
        return null;
    }

    /**
     * 初始化远程命令分发器
     * 设置 CameraController 和 RecordingStateListener
     */
    private void initRemoteCommandDispatcher() {
        remoteCommandDispatcher = new RemoteCommandDispatcher(this);
        
        // 设置摄像头控制器
        remoteCommandDispatcher.setCameraController(new RemoteCommandHandler.CameraController() {
            @Override
            public boolean isRecording() {
                return MainActivity.this.isRecording || (cameraManager != null && cameraManager.isRecording());
            }
            
            @Override
            public boolean hasConnectedCameras() {
                return cameraManager != null && cameraManager.hasConnectedCameras();
            }
            
            @Override
            public boolean startRecording(String timestamp) {
                if (cameraManager != null) {
                    return cameraManager.startRecording(timestamp);
                }
                return false;
            }
            
            @Override
            public void stopRecording(boolean skipTransfer) {
                if (cameraManager != null) {
                    cameraManager.stopRecording(skipTransfer);
                }
            }
            
            @Override
            public void takePicture(String timestamp) {
                if (cameraManager != null) {
                    cameraManager.takePicture(timestamp);
                }
            }
            
            @Override
            public void stopRecordingTimer() {
                MainActivity.this.stopRecordingTimer();
            }
            
            @Override
            public void stopBlinkAnimation() {
                MainActivity.this.stopBlinkAnimation();
            }
            
            @Override
            public void startRecording() {
                MainActivity.this.startRecording();
            }
            
            @Override
            public void setSegmentDurationOverride(long durationMs) {
                if (cameraManager != null) {
                    cameraManager.setSegmentDurationOverride(durationMs);
                }
            }
            
            @Override
            public void clearSegmentDurationOverride() {
                if (cameraManager != null) {
                    cameraManager.clearSegmentDurationOverride();
                }
            }
        });
        
        // 设置录制状态监听器
        remoteCommandDispatcher.setRecordingStateListener(new RemoteCommandHandler.RecordingStateListener() {
            @Override
            public void onRemoteRecordingStart() {
                isRemoteRecording = true;
            }
            
            @Override
            public void onRemoteRecordingStop() {
                isRemoteRecording = false;
                isPreparingRecording = false;
                stopBlinkAnimation();
            }
            
            @Override
            public void onPreparing() {
                isPreparingRecording = true;
                showPreparingIndicator();
            }
            
            @Override
            public void onPreparingComplete() {
                isPreparingRecording = false;
                hidePreparingIndicator();
            }
            
            @Override
            public void returnToBackgroundIfRemoteWakeUp() {
                MainActivity.this.returnToBackgroundIfRemoteWakeUp();
            }
            
            @Override
            public boolean isRemoteWakeUp() {
                return MainActivity.this.isRemoteWakeUp;
            }
        });
        
        AppLog.d(TAG, "RemoteCommandDispatcher 初始化完成");
        
        // 从 RemoteServiceManager 同步已运行服务的 API 客户端
        // 这确保 Activity 重建后，远程命令处理器能正确使用已有的 API 客户端
        syncApiClientsFromRemoteServiceManager();
    }
    
    /** After this screen was made again: the Telegram connection that is running already. */
    private void syncApiClientsFromRemoteServiceManager() {
        com.kooo.evcam.telegram.TelegramApiClient telegram = RemoteServiceManager.getInstance().getTelegramApiClient();
        if (telegram != null && remoteCommandDispatcher != null) takeTelegramFromService();
    }
    
    /** Live cameras in front of the other pages. */
    public void showRecordingInterface() {
        closeLargeInPlace();
        shell.showLive();
    }

    private boolean checkPermissions() {
        for (String permission : getRequiredPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                AppLog.d(TAG, "Missing permission: " + permission);
                return false;
            }
        }
        return true;
    }

    private void requestPermissions() {
        AppLog.d(TAG, "Requesting permissions...");
        ActivityCompat.requestPermissions(this, getRequiredPermissions(), REQUEST_PERMISSIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS) {
            if (checkPermissions()) {
                // 权限已授予，但需要等待TextureView准备好
                // 如果TextureView已经准备好，立即初始化摄像头
                if (textureReadyCount >= requiredTextureCount) {
                    initCamera();
                }
            } else {
                Toast.makeText(getApplicationContext(), "AutoCam can't record yet: it needs the camera and the files. Open AutoCam to allow them.", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    /** AutoCam 1.2.4: "Allow all" is done: the cameras start now, not only at the next start. */
    public void onAllowedThroughAdb() {
        if (cameraManager == null && checkPermissions() && textureReadyCount >= requiredTextureCount) initCamera();
    }

    private void initCamera() {
        if (textureReadyCount < requiredTextureCount) {
            AppLog.w(TAG, "Not all TextureViews are ready yet: " + textureReadyCount + "/" + requiredTextureCount);
            return;
        }
        if (cameraManager != null) {
            AppLog.d(TAG, "Camera already initialized, skipping");
            return;
        }

        // the side cameras' service may have made the camera manager in the background: take it over
        com.kooo.evcam.camera.CameraManagerHolder holder = com.kooo.evcam.camera.CameraManagerHolder.getInstance();
        MultiCameraManager existingManager = holder.getCameraManager();
        if (existingManager != null && existingManager.isReleased()) {
            AppLog.w(TAG, "The holder's camera manager was released already: dropped");
            holder.setCameraManager(null);
            existingManager = null;
        }
        if (existingManager != null) {
            cameraManager = existingManager;
            setCameraCallbacks();   // the background start had none of these
            takeOverScreenless();
            cameraManager.updatePreviewTextureViews(textureFront, textureBack, textureLeft, textureRight);
            // all cameras (the background start may have opened one only); open ones are skipped inside
            if (hostOnlyStart) AppLog.d(TAG, "Host start: cameras left closed");
            else if (livePicturesWanted() || hiddenPhase || isAutoRecordingPending || pendingRemoteCommand) cameraManager.openAllCameras();
            cameraManager.firePreviewSizeCallbacks();   // sizes known already: turn and fit the pictures
            imageAdjustManager = new ImageAdjustManager(this);
            registerCamerasToImageAdjustManager();
            AppLog.d(TAG, "Camera initialized with " + configuredCameraCount + " cameras (reused from background)");
            checkResumeRecordingAfterRecreate();
            return;
        }

        cameraManager = new MultiCameraManager(this);
        cameraManager.setMaxOpenCameras(configuredCameraCount);
        holder.setCameraManager(cameraManager);
        imageAdjustManager = new ImageAdjustManager(this);
        setCameraCallbacks();

        textureFront.post(() -> {
            try {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                String[] cameraIds = cm.getCameraIdList();
                logCameras(cm, cameraIds);
                if (configuredCameraCount < 4) initCamerasForPhone(cameraIds);
                else initCamerasForGalaxyE5(cameraIds);

                boolean useCodecRecording = appConfig.shouldUseCodecRecording();
                cameraManager.setCodecRecordingMode(useCodecRecording);
                AppLog.d(TAG, "Recording engine: " + (useCodecRecording ? "MediaCodec" : "MediaRecorder") + " (setting: " + appConfig.getRecordingMode() + ")");

                if (hostOnlyStart) AppLog.d(TAG, "Host start: cameras left closed");
                else if (livePicturesWanted() || hiddenPhase || isAutoRecordingPending || pendingRemoteCommand) cameraManager.openAllCameras();
                registerCamerasToImageAdjustManager();
                AppLog.d(TAG, "Camera initialized with " + configuredCameraCount + " cameras");
                checkResumeRecordingAfterRecreate();
            } catch (CameraAccessException e) {
                AppLog.e(TAG, "Failed to access camera", e);
                say("The cameras could not be opened: " + e.getMessage());
            }
        });
    }

    /** AutoCam 1.5.0: a recording that began without this screen (a start in R) goes on as this screen's own. */
    private void takeOverScreenless() {
        com.kooo.evcam.drive.ScreenlessRecorder.Left left = com.kooo.evcam.drive.ScreenlessRecorder.handOver();
        if (left == null) return;
        hostOnlyStart = false;
        if (left.recording && cameraManager.isRecording()) {
            AppLog.d(TAG, "Takes over the recording that began without a screen");
            isRecording = true;
            isAutoRecordingPending = false;
            isPreparingRecording = !left.written;
            if (left.written) { startRecordingTimer(left.since, 1); startBlinkAnimation(); }
            else showPreparingIndicator();
        } else beginDriveStart();
    }

    /** What the cameras and the recorder report to this screen. */
    private void setCameraCallbacks() {
        cameraManager.setStatusCallback((cameraId, status) -> {
            AppLog.d(TAG, "Camera " + cameraId + ": " + status);
            if (driveOnCameraStatus(cameraId, status)) return;   // EVCam Car car3: warm camera lost, let go
            if (status.contains("Error") || status.contains("Disconnected")) {
                runOnUiThread(() -> {
                    if (status.contains("ERROR_CAMERA_IN_USE") || status.contains("DISCONNECTED")) {
                        say(cameraWords(cameraId) + " is in use by another app. AutoCam keeps trying to get it back.");
                    } else if (status.contains("max reconnect attempts")) {
                        say(cameraWords(cameraId) + " does not come back. Quit AutoCam (page \"App\") and open it again.");
                    }
                });
            }
        });
        cameraManager.setSegmentSwitchCallback(this::onSegmentSwitch);
        cameraManager.setRecordingLostCallback(this::onRecordingLost);
        cameraManager.setCodecFallbackCallback(() -> runOnUiThread(() -> say("The usual way of recording failed, so AutoCam switched to the other one and goes on. If you see this again, see \"If recordings fail\" on the page \"App\".")));
        // the recorder may start again under a new name: files are looked for by it
        cameraManager.setTimestampUpdateCallback(newTimestamp -> {
            if (isRemoteRecording && remoteRecordingTimestamp != null) remoteRecordingTimestamp = newTimestamp;
            if (remoteCommandDispatcher != null) remoteCommandDispatcher.onTimestampUpdated(newTimestamp);
        });
        cameraManager.setRecordingStatusCallback((activeCameras, failedCameras) -> {
            AppLog.d(TAG, "Recording status: " + activeCameras.size() + " cameras started, " + failedCameras.size() + " failed");
            if (!activeCameras.isEmpty()) return;
            runOnUiThread(() -> {
                AppLog.e(TAG, "No camera started recording");
                isRecording = false;
                com.kooo.evcam.drive.RecordingIndicator.update(this, false);
                isAutoRecordingPending = false;
                isPreparingRecording = false;
                hidePreparingIndicator();
                say("Recording did not start. Try again.");
            });
        });
        // the time runs from the first data written, not from the button
        cameraManager.setFirstDataWrittenCallback(() -> {
            AppLog.d(TAG, "First data written: recording for real");
            DriveRecordingManager dm = DriveRecordingManager.peek();
            if (dm != null) dm.onRecorderRunning();   // EVCam Car car3: time from the gear change
            runOnUiThread(() -> {
                if (isPreparingRecording) {
                    isPreparingRecording = false;
                    hidePreparingIndicator();
                }
                if (isRecording && !isRemoteRecording) {
                    if (shouldResumeRecordingAfterRecreate && savedRecordingStartTime > 0) {
                        startRecordingTimer(savedRecordingStartTime, savedSegmentCount);
                        shouldResumeRecordingAfterRecreate = false;
                        savedRecordingStartTime = 0;
                        savedSegmentCount = 1;
                    } else {
                        startRecordingTimer(0, 1);
                    }
                }
                if (remoteCommandDispatcher != null) remoteCommandDispatcher.onFirstDataWritten();
                if (isRemoteRecording && pendingRemoteDurationSeconds > 0) {
                    autoStopHandler.postDelayed(autoStopRunnable, pendingRemoteDurationSeconds * 1000L);
                    pendingRemoteDurationSeconds = 0;
                }
            });
        });
        // the size is known: turn the side pictures upright and fit each one to its tile
        cameraManager.setPreviewSizeCallback((cameraKey, cameraId, previewSize) -> {
            AppLog.d(TAG, "Camera " + cameraId + " picture size: " + previewSize.getWidth() + "x" + previewSize.getHeight());
            runOnUiThread(() -> {
                AutoFitTextureView v = "front".equals(cameraKey) ? textureFront : "back".equals(cameraKey) ? textureBack
                        : "left".equals(cameraKey) ? textureLeft : "right".equals(cameraKey) ? textureRight : null;
                if (v != null) applyPreviewSizeTransform(cameraKey, v, previewSize);
            });
        });
    }

    /** "The rear camera" for the car's camera number. */
    private String cameraWords(String cameraId) {
        if (cameraManager != null) {
            for (String pos : new String[]{"front", "back", "left", "right"}) {
                SingleCamera c = cameraManager.getCamera(pos);
                if (c != null && cameraId != null && cameraId.equals(c.getCameraId())) return "The " + appConfig.getCameraName(pos).toLowerCase(java.util.Locale.ROOT) + " camera";
            }
        }
        return "A camera";
    }

    /** What each camera can do, for the log. */
    private void logCameras(CameraManager cm, String[] ids) {
        AppLog.d(TAG, "Cameras: " + ids.length);
        for (String id : ids) {
            try {
                android.hardware.camera2.CameraCharacteristics c = cm.getCameraCharacteristics(id);
                android.hardware.camera2.params.StreamConfigurationMap map = c.get(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                AppLog.d(TAG, "Camera " + id + ": facing " + c.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                        + ", level " + c.get(android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                        + (map == null ? ", no stream map" : ", PRIVATE " + sizes(map.getOutputSizes(android.graphics.ImageFormat.PRIVATE))
                        + ", YUV " + sizes(map.getOutputSizes(android.graphics.ImageFormat.YUV_420_888))
                        + ", SurfaceTexture " + sizes(map.getOutputSizes(android.graphics.SurfaceTexture.class))));
            } catch (Exception e) {
                AppLog.e(TAG, "Camera " + id + ": " + e.getMessage());
            }
        }
    }

    private static String sizes(android.util.Size[] s) {
        if (s == null) return "none";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(5, s.length); i++) b.append(i == 0 ? "" : " ").append(s[i].getWidth()).append("x").append(s[i].getHeight());
        return s.length > 5 ? b + " and " + (s.length - 5) + " more" : b.toString();
    }
    
    /**
     * 银河E5车型：使用固定的摄像头映射
     */
    private void initCamerasForGalaxyE5(String[] cameraIds) {
        if (cameraIds.length >= 4) {
            // 有4个或更多摄像头
            // 修正摄像头位置映射：前=cameraIds[2], 后=cameraIds[1], 左=cameraIds[3], 右=cameraIds[0]
            cameraManager.initCameras(
                    cameraIds[2], textureFront,  // 前摄像头使用 cameraIds[2]
                    cameraIds[1], textureBack,   // 后摄像头使用 cameraIds[1]
                    cameraIds[3], textureLeft,   // 左摄像头使用 cameraIds[3]
                    cameraIds[0], textureRight   // 右摄像头使用 cameraIds[0]
            );
        } else if (cameraIds.length >= 2) {
            // 只有2个摄像头，复用到四个位置
            // 注意：参数顺序必须与 initCameras(frontId, frontView, backId, backView, leftId, leftView, rightId, rightView) 对应
            cameraManager.initCameras(
                    null, null,
                    null, null,                    
                    cameraIds[0], textureLeft,   // left位置使用 textureLeft
                    cameraIds[1], textureRight   // right位置使用 textureRight
            );
        } else if (cameraIds.length == 1) {
            // 只有1个摄像头，所有位置使用同一个
            cameraManager.initCameras(
                    cameraIds[0], textureFront,
                    cameraIds[0], textureBack,
                    cameraIds[0], textureLeft,
                    cameraIds[0], textureRight
            );
        } else {
            say("No camera found.");
        }
    }
    
    /**
     * 手机模式：使用前后2个摄像头
     * 与银河E5不同，手机布局只有 textureFront 和 textureBack
     */
    private void initCamerasForPhone(String[] cameraIds) {
        if (cameraIds.length >= 2) {
            // 有2个或更多摄像头：使用前后两个摄像头
            // 通常 cameraIds[0] 是后置摄像头，cameraIds[1] 是前置摄像头
            cameraManager.initCameras(
                    cameraIds[1], textureFront,  // 前置摄像头（通常 ID=1）
                    cameraIds[0], textureBack,   // 后置摄像头（通常 ID=0）
                    null, null,
                    null, null
            );
            AppLog.d(TAG, "手机模式初始化：前置=" + cameraIds[1] + ", 后置=" + cameraIds[0]);
        } else if (cameraIds.length == 1) {
            // AutoCam 1.2.3: one camera, one picture and one video (upstream showed and recorded it twice)
            cameraManager.initCameras(
                    cameraIds[0], textureFront,
                    null, null,
                    null, null,
                    null, null
            );
            AppLog.d(TAG, "手机模式初始化：单摄像头=" + cameraIds[0]);
        } else {
            say("No camera found.");
        }
    }
    
    /**
     * 对 TextureView 应用旋转变换 (修正版 - 解决变形问题)
     * @param textureView 要旋转的 TextureView
     * @param previewSize 预览尺寸（原始的 1280x800）
     * @param rotation 旋转角度（90 或 270）
     * @param cameraKey 摄像头标识
     */
    /**
     * AutoCam 1.2.3: the picture of a camera that isn't the EX5's, in its own shape in the middle of its tile (upstream's
     * phone scaling shrank and shifted it). Android turns the picture upright itself; a sensor mounted turned by 90 degrees
     * then gives an upright picture with width and height swapped.
     */
    private void applyOwnShape(AutoFitTextureView textureView, android.util.Size previewSize, String cameraKey) {
        boolean turned = false;
        try {
            com.kooo.evcam.camera.SingleCamera camera = cameraManager == null ? null : cameraManager.getCamera(cameraKey);
            Integer o = camera == null ? null : ((CameraManager) getSystemService(Context.CAMERA_SERVICE)).getCameraCharacteristics(camera.getCameraId())
                    .get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION);
            turned = o != null && o % 180 == 90;
        } catch (Exception e) {
            AppLog.w(TAG, cameraKey + ": how the camera is mounted could not be read: " + e);
        }
        if (turned) textureView.setAspectRatio(previewSize.getHeight(), previewSize.getWidth());
        else textureView.setAspectRatio(previewSize.getWidth(), previewSize.getHeight());
        applyPlainTransform(textureView, cameraKey);
    }

    private void applyPreviewSizeTransform(String cameraKey, AutoFitTextureView textureView, android.util.Size previewSize) {
        textureView.setFillContainer(false);   // each camera has a tile of its own shape: fit, never crop
        if (configuredCameraCount < 4) {
            applyOwnShape(textureView, previewSize, cameraKey);
        } else if (("left".equals(cameraKey) || "right".equals(cameraKey)) && !new com.kooo.evcam.straight.StraightSettings(this).on()) {
            // the car mounts the side cameras turned; they are shown upright
            textureView.setAspectRatio(previewSize.getHeight(), previewSize.getWidth());
            applyRotationTransform(textureView, previewSize, "left".equals(cameraKey) ? 270 : 90, cameraKey);
        } else {
            textureView.setAspectRatio(previewSize.getWidth(), previewSize.getHeight());
            applyPlainTransform(textureView, cameraKey);
        }
    }

    private void applyRotationTransform(AutoFitTextureView textureView, android.util.Size previewSize,
                                        int rotation, String cameraKey) {
        // 延迟执行，确保 TextureView 已经完成布局
        textureView.post(() -> {
            int viewWidth = textureView.getWidth();
            int viewHeight = textureView.getHeight();

            if (viewWidth == 0 || viewHeight == 0) {
                AppLog.d(TAG, cameraKey + " TextureView 尺寸为0，延迟应用旋转");
                // 如果视图还没有尺寸，再次延迟
                textureView.postDelayed(() -> applyRotationTransform(textureView, previewSize, rotation, cameraKey), 100);
                return;
            }

            android.graphics.Matrix matrix = new android.graphics.Matrix();
            android.graphics.RectF viewRect = new android.graphics.RectF(0, 0, viewWidth, viewHeight);
            
            // 缓冲区矩形，使用 float 精度
            android.graphics.RectF bufferRect = new android.graphics.RectF(0, 0, previewSize.getWidth(), previewSize.getHeight());

            float centerX = viewRect.centerX();
            float centerY = viewRect.centerY();

            if (rotation == 90 || rotation == 270) {
                // 1. 将 bufferRect 中心移动到 viewRect 中心
                bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY());
                
                // 2. 将 buffer 映射到 view，这一步会处理拉伸校正
                matrix.setRectToRect(viewRect, bufferRect, android.graphics.Matrix.ScaleToFit.FILL);
                
                // 3. 计算缩放比例以填满屏幕 (Center Crop)
                // 因为旋转了 90 度，所以 viewHeight 对应 previewWidth，viewWidth 对应 previewHeight
                float scale = Math.max(
                        (float) viewHeight / previewSize.getWidth(),
                        (float) viewWidth / previewSize.getHeight());
                
                // 4. 应用缩放
                matrix.postScale(scale, scale, centerX, centerY);
                
                // 5. 应用旋转
                matrix.postRotate(rotation, centerX, centerY);
            } else if (android.view.Surface.ROTATION_180 == rotation) {
                // 如果需要处理 180 度翻转
                matrix.postRotate(180, centerX, centerY);
            }


            textureView.setTransform(matrix);
            AppLog.d(TAG, cameraKey + " 应用修正旋转: " + rotation + "度");
        });
    }

    private void applyPlainTransform(AutoFitTextureView textureView, String cameraKey) {
        textureView.setTransform(new android.graphics.Matrix());
        if (!"back".equals(cameraKey)) return;
        textureView.post(() -> {      // the rear picture is shown as in the inside mirror
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(-1f, 1f, textureView.getWidth() / 2f, textureView.getHeight() / 2f);
            textureView.setTransform(m);
        });
    }

    // ==================== AutoCam 1.3.0: straight pictures ====================

    /** "Straighten the pictures" was switched: the cameras' sessions, and the shape of the side cameras' tiles. */
    public void straightenSwitched() {
        placeSideTiles();
        if (cameraManager == null) return;
        for (String pos : new String[]{"front", "back", "left", "right"}) {
            SingleCamera c = cameraManager.getCamera(pos);
            if (c != null) c.straightenSwitched();
        }
        cameraManager.firePreviewSizeCallbacks();
    }

    /** Another view, or a camera's own adjustment: drawn from the next picture on. */
    public void straightenChanged() {
        if (cameraManager == null) return;
        for (String pos : new String[]{"front", "back", "left", "right"}) {
            SingleCamera c = cameraManager.getCamera(pos);
            if (c != null) c.reloadStraight();
        }
    }

    /** Straightened, the side cameras look along the car like any other camera: wide pictures, not upright ones. */
    private void placeSideTiles() {
        ((com.kooo.evcam.ui.CameraGridLayout) findViewById(R.id.autocam_grid)).setSidesWide(new com.kooo.evcam.straight.StraightSettings(this).on());
    }

    // ==================== 调试信息覆盖层（连点5下显示） ====================

    /** Camera speeds, memory and engine over Live cameras: for finding faults ("If recordings fail"). */
    public void setDebugOverlay(boolean on) {
        debugOverlayVisible = on;
        tvDebugOverlay.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) startDebugUpdates(); else stopDebugUpdates();
    }

    public boolean isDebugOverlayShown() { return debugOverlayVisible; }

    private void startDebugUpdates() {
        stopDebugUpdates();
        debugUpdateRunnable = new Runnable() {
            @Override
            public void run() {
                if (!debugOverlayVisible) return;
                updateDebugInfo();
                debugUpdateHandler.postDelayed(this, 1000);
            }
        };
        debugUpdateHandler.post(debugUpdateRunnable);
    }

    private void stopDebugUpdates() {
        if (debugUpdateRunnable != null) {
            debugUpdateHandler.removeCallbacks(debugUpdateRunnable);
            debugUpdateRunnable = null;
        }
    }

    private void updateDebugInfo() {
        if (tvDebugOverlay == null) return;

        StringBuilder sb = new StringBuilder();
        

        // 摄像头 FPS 和分辨率
        if (cameraManager != null) {
            sb.append(cameraManager.getDebugStats());
        } else {
            sb.append("Cameras: not started");
        }

        // 录制状态
        sb.append("\n\n");
        sb.append("Rec: ").append(isRecording ? "● REC" : "○ STOP");
        if (isRecording) {
            sb.append("  Mode: ").append(appConfig.getRecordingMode());
        }

        // 内存使用
        Runtime rt = Runtime.getRuntime();
        long usedMB = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long totalMB = rt.maxMemory() / (1024 * 1024);
        sb.append("\n");
        sb.append("RAM: ").append(usedMB).append("/").append(totalMB).append(" MB");

        // 版本
        try {
            String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            sb.append("\n");
            sb.append("Version: ").append(versionName);
        } catch (Exception ignored) {}

        tvDebugOverlay.setText(sb.toString());
    }

    /**
     * 检查是否需要在主题切换后恢复录制
     * 在摄像头初始化完成后调用，如果之前正在录制（非钉钉指令），则自动恢复录制
     */
    private void checkResumeRecordingAfterRecreate() {
        if (!shouldResumeRecordingAfterRecreate) {
            return;
        }
        
        AppLog.d(TAG, "检测到需要恢复录制（主题切换后），将在2秒后自动恢复...");
        
        // 延迟2秒后恢复录制，确保所有摄像头都已准备就绪
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            // 再次检查是否已经在录制（可能用户手动开始了）
            if (isRecording) {
                AppLog.d(TAG, "已在录制中，跳过恢复录制");
                shouldResumeRecordingAfterRecreate = false;
                return;
            }
            
            // 检查摄像头是否就绪
            if (cameraManager == null || !cameraManager.hasConnectedCameras()) {
                AppLog.w(TAG, "摄像头未就绪，无法恢复录制");
                say("The cameras are not ready: recording did not go on.");
                shouldResumeRecordingAfterRecreate = false;
                savedRecordingStartTime = 0;
                savedSegmentCount = 1;
                return;
            }
            
            AppLog.d(TAG, "主题切换后自动恢复录制...");
            startRecording();
            // 注意：shouldResumeRecordingAfterRecreate 在首次数据写入回调中重置，
            // 以便计时器使用保存的时间
        }, 2000);  // 延迟2秒
    }
    
    
    
    
    
    /**
     * 初始化息屏状态广播接收器
     * 用于检测屏幕开关状态，实现息屏录制功能
     */
    private void initScreenStateReceiver() {
        screenStateHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        
        screenStateReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                String action = intent.getAction();
                if (action == null) return;
                
                if (android.content.Intent.ACTION_SCREEN_OFF.equals(action)) {
                    onScreenOff();
                } else if (android.content.Intent.ACTION_SCREEN_ON.equals(action)) {
                    onScreenOn();
                }
            }
        };
        
        // 注册广播接收器
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction(android.content.Intent.ACTION_SCREEN_OFF);
        filter.addAction(android.content.Intent.ACTION_SCREEN_ON);
        androidx.core.content.ContextCompat.registerReceiver(this, screenStateReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13)
        
        AppLog.d(TAG, "息屏状态广播接收器已注册");
        
        // 初始化后台切换广播接收器
        initBackgroundCommandReceiver();
        
        // 初始化录制切换广播接收器（来自悬浮窗）
        initToggleRecordingReceiver();

        // 初始化 USB 状态广播接收器
        initUsbStateReceiver();
    }
    
    /**
     * 初始化录制切换广播接收器
     * 用于接收录制悬浮按钮的录制切换指令
     */
    private void initToggleRecordingReceiver() {
        toggleRecordingReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                String action = intent.getAction();
                if ("com.github.autocam.action.TOGGLE_RECORDING".equals(action)) {
                    AppLog.d(TAG, "收到录制切换广播（来自悬浮窗）");
                    // 在主线程执行录制切换
                    runOnUiThread(() -> {
                        toggleRecording();
                    });
                }
            }
        };
        
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction("com.github.autocam.action.TOGGLE_RECORDING");
        androidx.core.content.ContextCompat.registerReceiver(this, toggleRecordingReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13)
        
        AppLog.d(TAG, "录制切换广播接收器已注册");
    }
    
    /**
     * 初始化后台切换广播接收器
     * 用于接收远程"Background"指令，避免使用 startActivity 导致闪屏
     */
    private void initBackgroundCommandReceiver() {
        backgroundCommandReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                String action = intent.getAction();
                if (WakeUpHelper.ACTION_MOVE_TO_BACKGROUND.equals(action)) {
                    AppLog.d(TAG, "收到后台切换广播");
                    // 直接退到后台，无需启动 Activity
                    moveTaskToBack(true);
                    AppLog.d(TAG, "应用已切换到后台（通过广播）");
                }
            }
        };
        
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction(WakeUpHelper.ACTION_MOVE_TO_BACKGROUND);
        androidx.core.content.ContextCompat.registerReceiver(this, backgroundCommandReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13)
        
        AppLog.d(TAG, "后台切换广播接收器已注册");
    }

    /**
     * 初始化 USB 设备插拔与存储状态广播接收器
     */
    private void initUsbStateReceiver() {
        usbStateReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                String action = intent.getAction();
                AppLog.d(TAG, "USB State Receiver received: " + action);

                if (KeepAliveReceiver.ACTION_USB_MOUNTED.equals(action) ||
                    android.content.Intent.ACTION_MEDIA_MOUNTED.equals(action) ||
                    "android.hardware.usb.action.USB_DEVICE_ATTACHED".equals(action)) {

                    StorageHelper.clearCache();
                    if (appConfig != null && appConfig.isAutoMoveLocalToUsbEnabled()) {
                        UsbFootageMigrator.migrateLocalFootageToUsb(MainActivity.this, null);
                    }
                } else if (KeepAliveReceiver.ACTION_USB_UNMOUNTED.equals(action) ||
                           android.content.Intent.ACTION_MEDIA_UNMOUNTED.equals(action) ||
                           android.content.Intent.ACTION_MEDIA_EJECT.equals(action) ||
                           "android.hardware.usb.action.USB_DEVICE_DETACHED".equals(action)) {

                    StorageHelper.clearCache();
                    if (appConfig != null && appConfig.isRecordOnlyWhenUsbDetected()) {
                        if (isRecording) {
                            AppLog.w(TAG, "USB disconnected while 'Record Only When USB' is active: stopping recording");
                            runOnUiThread(() -> {
                                if (isRecording) {
                                    stopRecording();
                                    say("The USB stick was taken out. Recording stopped.");
                                }
                            });
                        }
                    }
                }
            }
        };

        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction(KeepAliveReceiver.ACTION_USB_MOUNTED);
        filter.addAction(KeepAliveReceiver.ACTION_USB_UNMOUNTED);
        filter.addAction("android.hardware.usb.action.USB_DEVICE_ATTACHED");
        filter.addAction("android.hardware.usb.action.USB_DEVICE_DETACHED");
        androidx.core.content.ContextCompat.registerReceiver(this, usbStateReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13)

        AppLog.d(TAG, "USB状态广播接收器已注册");
    }
    
    /**
     * 息屏时的处理逻辑
     * EVCam Car: upstream's "Screen-Off Recording (Sentry Mode)" is gone (sentry mode follows the gear now). The screen
     * going off never stops a recording; when nothing records, the cameras are let go and the app steps back after 15 s.
     */
    private void onScreenOff() {
        isScreenOff = true;
        AppLog.d(TAG, "检测到息屏");

        if (isRecording) {
            AppLog.d(TAG, "录制中，不受息屏影响");
            return;
        }
        AppLog.d(TAG, "未在录制，将在15秒后退到后台释放相机资源...");
        scheduleBackgroundTask();
    }
    
    /**
     * 安排息屏后退到后台的任务
     */
    private void scheduleBackgroundTask() {
        // 取消可能存在的退后台任务
        if (screenOffBackgroundRunnable != null) {
            screenStateHandler.removeCallbacks(screenOffBackgroundRunnable);
        }
        
        screenOffBackgroundRunnable = () -> {
            // 再次检查是否仍然息屏
            if (!isScreenOff) {
                AppLog.d(TAG, "屏幕已亮起，取消退后台");
                return;
            }
            
            // 如果正在录制，不退后台
            if (isRecording) {
                AppLog.d(TAG, "正在录制中，不退后台");
                return;
            }
            
            AppLog.d(TAG, "息屏已持续15秒，退到后台释放相机资源");
            
            // 关闭摄像头释放资源
            if (cameraManager != null) {
                cameraManager.closeAllCameras();
                AppLog.d(TAG, "已关闭所有摄像头");
            }
            
            // 退到后台
            moveTaskToBack(true);
            
            // AutoCam (#27): no toast (it showed over other apps with the screen off)
        };
        
        screenStateHandler.postDelayed(screenOffBackgroundRunnable, SCREEN_OFF_BACKGROUND_DELAY_MS);
    }
    
    /**
     * 亮屏时的处理逻辑
     * EVCam Car: nothing is resumed here any more (upstream resumed its "Auto-Start Recording" 10 s after the screen came
     * on); the pending step back is cancelled.
     */
    private void onScreenOn() {
        isScreenOff = false;
        AppLog.d(TAG, "检测到亮屏");

        // 取消可能存在的退后台任务
        if (screenOffBackgroundRunnable != null) {
            screenStateHandler.removeCallbacks(screenOffBackgroundRunnable);
            screenOffBackgroundRunnable = null;
            AppLog.d(TAG, "亮屏，取消退后台任务");
        }
    }
    /**
     * 切换录制状态（开始/停止）
     */
    private void toggleRecording() {
        // 防双击保护
        long currentTime = System.currentTimeMillis();
        if (currentTime - lastRecordButtonClickTime < RECORD_BUTTON_CLICK_INTERVAL) {
            AppLog.d(TAG, "录制按钮点击过快，忽略（间隔: " + (currentTime - lastRecordButtonClickTime) + "ms）");
            return;
        }
        lastRecordButtonClickTime = currentTime;
        
        if (isRecording) {
            AppLog.d(TAG, "用户手动停止录制");
            stopRecording();
            DriveRecordingManager.get(this).onUserToggledRecording(false);
        } else {
            AppLog.d(TAG, "用户手动开始录制");
            startRecording();
            DriveRecordingManager.get(this).onUserToggledRecording(true);
        }
    }

    private void startRecording() {
        if (configuredCameraCount == 0) {
            if (!quietRecordingToasts) say("There is no camera here that AutoCam can use.");
            return;
        }
        if (cameraManager != null && !cameraManager.isRecording()) {
            // 从配置读取启用的录制摄像头
            AppConfig appConfig = new AppConfig(this);
            java.util.Set<String> enabledCameras = appConfig.getEnabledRecordingCameras();
            
            if (enabledCameras.isEmpty()) {
                if (!quietRecordingToasts) say("No camera is chosen for recording. Choose one on the page \"Recording\".");
                return;
            }

            // 检查"仅在插入U盘时录制"设置
            if (appConfig.isRecordOnlyWhenUsbDetected() && !StorageHelper.hasExternalSdCard(this)) {
                AppLog.w(TAG, "Recording blocked: Record Only With USB is enabled and no USB drive is detected");
                if (!quietRecordingToasts) say("No USB stick, so AutoCam does not record (page \"Storage\", \"Record only with the USB stick\").");
                isAutoRecordingPending = false;
                return;
            }
            
            // 检测U盘回退情况（用户选择了U盘但不可用）
            boolean isFallback = StorageHelper.isSdCardFallback(this);
            
            // 生成统一时间戳
            String timestamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
                    .format(new java.util.Date());
            
            // 使用指定的摄像头进行录制
            boolean success = cameraManager.startRecording(timestamp, enabledCameras);
            if (success) {
                isRecording = true;
                isPreparingRecording = true;  // 标记为准备中状态
                isAutoRecordingPending = false;  // 录制成功，清除等待标记

                // 启动前台服务保护（防止后台录制被中断）
                CameraForegroundService.start(this, "AutoCam", "Recording");

                // 显示准备中指示器（橙色旋转圈）
                // 首次数据写入后会自动切换到绿色闪烁动画
                showPreparingIndicator();
                
                // 注意：录制计时器延迟到首次写入回调中启动
                // 这样计时从"Valid Recording"开始，而不是从"Attempting Recording"开始

                // 发送录制状态广播（通知悬浮窗）
                FloatingWindowService.sendRecordingStateChanged(this, true);

                // 显示提示：优先显示回退提示（每次冷启动只显示一次）
                if (quietRecordingToasts) {
                    // EVCam Car: automatic start, nothing on the screen
                    if (isFallback) AppLog.w(TAG, "U盘回退：用户选择U盘但不可用，使用内部存储");
                } else if (isFallback && !AppConfig.isSdFallbackShownThisSession()) {
                    AppConfig.setSdFallbackShownThisSession(true);
                    say("No USB stick: recording to the car's storage instead.");
                    AppLog.w(TAG, "U盘回退：用户选择U盘但不可用，使用内部存储");
                } else {
                    int n = enabledCameras.size();
                    say(n == configuredCameraCount ? "Recording with all cameras." : "Recording with " + n + (n == 1 ? " camera." : " cameras."));
                }
                AppLog.d(TAG, "Recording started with " + enabledCameras.size() + " camera(s): " + enabledCameras);
            } else if (!quietRecordingToasts) {
                say("Recording did not start. Try again.");
            } else {
                AppLog.w(TAG, "Automatic recording start failed");
            }
        }
    }

    private void stopRecording() {
        if (cameraManager != null) {
            cameraManager.stopRecording();
            isRecording = false;
            isPreparingRecording = false;  // 重置准备中状态

            // 停止前台服务（EVCam Car car3: not when the cameras stay open: the running service is what keeps
            // their camera access in the background; a service started again from the background would not have it）
            // AutoCam (#1): the service is never stopped after a recording: Android 11 gives its camera access only
            // to a service started while the app was visible, and a service started again from the background (as
            // EVCam did 1 s after each stop) could not open the cameras for the next start without a window
            CameraForegroundService.start(this, "AutoCam", "Running in the background");

            // 停止闪烁动画，恢复红色
            stopBlinkAnimation();
            
            // 停止录制计时器
            stopRecordingTimer();

            // 发送录制状态广播（通知悬浮窗）
            FloatingWindowService.sendRecordingStateChanged(this, false);

            if (!quietRecordingToasts) {
                say("Recording stopped.");
            }
            AppLog.d(TAG, keepServiceOnStop ? "Recording stopped, foreground service kept (cameras stay open)" : "Recording stopped, foreground service kept (ready)");
        }
    }

    /**
     * 完全退出应用（包括后台进程）
     * 这是用户主动退出，需要停止所有服务
     */
    private void exitApp() {
        // AutoCam (#3): Parking Comfort is let go (and read back) before the process ends, at most 8 s
        if (!exitReleaseDone) {
            exitReleaseDone = true;
            AppLog.d(TAG, "Quit: letting go of anything held in the car first");
            DriveRecordingManager.get(this).releaseBeforeQuit(this::exitApp);
            return;
        }
        AppLog.d(TAG, "用户请求退出应用，停止所有服务...");
        
        // 停止录制（如果正在录制）
        if (isRecording) {
            stopRecording();
        }

        // 停止前台服务（确保清理）
        CameraForegroundService.stop(this);

        // 停止所有远程服务（钉钉 + Telegram）
        // 通过 RemoteServiceManager 统一管理
        RemoteServiceManager.getInstance().stopAllServices();
        telegramBotManager = null;
        telegramApiClient = null;

        // 释放悬浮窗服务
        FloatingWindowService.stop(this);
        
        // 释放持续唤醒锁
        WakeUpHelper.releasePersistentWakeLock();

        // 释放摄像头资源
        if (cameraManager != null) {
            cameraManager.release();
        }
        com.kooo.evcam.camera.CameraManagerHolder.getInstance().release();
        
        // 保存日志（System.exit 会跳过 onDestroy，所以这里手动保存）
        AppLog.saveToPersistentLog(this);

        // 结束所有Activity并退出应用
        finishAffinity();

        // 完全退出进程
        System.exit(0);
    }

    private void startBlinkAnimation() {   // AutoCam: a solid red square while recording, no blinking
        if (mainScreen != null) mainScreen.setRecordState(com.kooo.evcam.ui.MainScreen.REC_RECORDING);
    }

    private void stopBlinkAnimation() {
        runOnUiThread(() -> { if (mainScreen != null) mainScreen.setRecordState(com.kooo.evcam.ui.MainScreen.REC_IDLE); });
    }

    private void showPreparingIndicator() {
        if (mainScreen != null) mainScreen.setRecordState(com.kooo.evcam.ui.MainScreen.REC_PREPARING);
    }

    private void hidePreparingIndicator() {
        if (isRecording || isRemoteRecording) startBlinkAnimation(); else stopBlinkAnimation();
    }

    private void takePicture() {
        if (configuredCameraCount == 0) {
            say("There is no camera here that AutoCam can use.");
        } else if (cameraManager != null) {
            cameraManager.takePicture();
            say("Photo saved. See the page \"Photos\".");
            AppLog.d(TAG, "Picture taken");
        }
    }

    /**
     * 如果是远程唤醒的，完成后自动退回后台
     * 延迟2秒后执行，让用户看到上传成功的提示
     */
    private void returnToBackgroundIfRemoteWakeUp() {
        if (!isRemoteWakeUp) {
            AppLog.d(TAG, "Not a remote wake-up, staying in foreground");
            return;
        }

        AppLog.d(TAG, "Remote command completed, will return to background in 2 seconds");

        // 延迟2秒后退回后台，让用户看到 Toast 提示
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            // 重置标记
            isRemoteWakeUp = false;

            // 释放唤醒锁，让屏幕可以自然熄灭
            WakeUpHelper.releaseWakeLock();

            // 将应用退到后台
            AppLog.d(TAG, "Moving task to back...");
            moveTaskToBack(true);

            AppLog.d(TAG, "Returned to background successfully");
        }, 2000);
    }

    // ==================== Telegram 服务管理 ====================

    /**
     * 启动 Telegram 远程服务
     */
    public void startTelegramService() {
        if (!telegramConfig.isConfigured()) {
            say("Telegram is not set up yet: the bot token is missing.");
            return;
        }

        // 检查本地实例
        if (telegramBotManager != null && telegramBotManager.isRunning()) {
            AppLog.d(TAG, "Telegram 服务已在运行（本地实例）");
            return;
        }
        
        // 检查 RemoteServiceManager 中是否已有实例（防止竞态条件）
        if (RemoteServiceManager.getInstance().isTelegramStartingOrRunning()) {
            AppLog.d(TAG, "Telegram 服务已在运行（RemoteServiceManager），获取已有实例");
            telegramApiClient = RemoteServiceManager.getInstance().getTelegramApiClient();
            telegramBotManager = RemoteServiceManager.getInstance().getTelegramBotManager();
            return;
        }

        AppLog.d(TAG, "正在启动 Telegram 服务...");

        // 创建 API 客户端
        telegramApiClient = new TelegramApiClient(telegramConfig);

        // 更新远程命令分发器的 API 客户端
        if (remoteCommandDispatcher != null) {
            remoteCommandDispatcher.setTelegramApiClient(telegramApiClient);
        }

        // 创建连接回调
        TelegramBotManager.ConnectionCallback connectionCallback = new TelegramBotManager.ConnectionCallback() {
            @Override
            public void onConnected() {
                runOnUiThread(() -> {
                    AppLog.d(TAG, "Telegram 服务已连接");
                    telegramError = null;
                        });
            }

            @Override
            public void onDisconnected() {
                runOnUiThread(() -> {
                    AppLog.d(TAG, "Telegram 服务已断开");
                        });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    AppLog.e(TAG, "Telegram 服务连接失败: " + error);
                    telegramError = error;
                        });
            }
        };

        // 创建指令回调（使用远程命令分发器）
        TelegramBotManager.CommandCallback commandCallback = new TelegramBotManager.CommandCallback() {
            @Override
            public void onRecordCommand(long chatId, int durationSeconds) {
                pendingTelegramChatId = chatId;
                // 使用分发器处理远程录制
                if (remoteCommandDispatcher != null) {
                    remoteCommandDispatcher.startTelegramRecording(chatId, durationSeconds);
                }
            }

            @Override
            public void onPhotoCommand(long chatId) {
                pendingTelegramChatId = chatId;
                // 使用分发器处理远程拍照
                if (remoteCommandDispatcher != null) {
                    remoteCommandDispatcher.startTelegramPhoto(chatId);
                }
            }

            @Override
            public String getStatusInfo() {
                return buildStatusInfo();
            }

            @Override
            public String onStartRecordingCommand() {
                return handleStartRecordingCommand();
            }

            @Override
            public String onStopRecordingCommand() {
                return handleStopRecordingCommand();
            }

            @Override
            public String onExitCommand(boolean confirmed) {
                return handleExitCommand(confirmed);
            }

            @Override
            public String onForegroundCommand() {
                return handleForegroundCommand();
            }

            @Override
            public String onBackgroundCommand() {
                return handleBackgroundCommand();
            }
        };

        // 创建并启动 Bot 管理器
        telegramBotManager = new TelegramBotManager(this, telegramConfig, telegramApiClient, connectionCallback);
        telegramBotManager.start(commandCallback);
        
        // 注册到 RemoteServiceManager（确保 Activity 被回收后服务仍可运行）
        RemoteServiceManager.getInstance().setTelegramService(telegramBotManager, telegramApiClient);
    }

    /**
     * 停止 Telegram 远程服务
     */
    public void stopTelegramService() {
        if (telegramBotManager != null) {
            AppLog.d(TAG, "正在停止 Telegram 服务...");
            telegramBotManager.stop();
            telegramBotManager = null;
            telegramApiClient = null;
            
            // 从 RemoteServiceManager 清除
            RemoteServiceManager.getInstance().clearTelegramService();
            
        }
    }

    /**
     * 获取 Telegram 服务运行状态
     */
    public boolean isTelegramServiceRunning() {
        return telegramBotManager != null && telegramBotManager.isRunning();
    }

    /** The answer to Telegram's /status. */
    private String buildStatusInfo() {
        StringBuilder sb = new StringBuilder("AutoCam\n");
        try {
            sb.append(isRecording || isRemoteRecording ? "Recording" : "Not recording");
            if (isRecording && recordingStartTime > 0) {
                long s = (System.currentTimeMillis() - recordingStartTime) / 1000;
                sb.append(String.format(java.util.Locale.ROOT, " for %02d:%02d", s / 60, s % 60));
            }
            sb.append("\n");
            sb.append("Cameras: ").append(getConnectedCameraCount()).append(" of ").append(configuredCameraCount).append(" open\n");
            boolean stick = appConfig.isUsingExternalSdCard();
            java.io.File dir = stick ? StorageHelper.getExternalSdCardRoot(this) : android.os.Environment.getExternalStorageDirectory();
            if (dir != null && dir.exists()) sb.append(stick ? "USB stick: " : "Car storage: ").append(com.kooo.evcam.ui.Words.size(StorageHelper.getAvailableSpace(dir))).append(" free\n");
            else if (stick) sb.append("USB stick: not there\n");
            sb.append("Record while driving: ").append(appConfig.isDriveRecordingEnabled() ? "on" : "off").append("\n");
            sb.append("Sentry mode: ").append(appConfig.isDriveRecordingEnabled() && appConfig.isSentryModeEnabled() ? "on" : "off").append("\n");
            sb.append("On the car's screen: ").append(isInBackground ? "no" : "yes");
        } catch (Exception e) {
            AppLog.e(TAG, "Status text failed", e);
            sb.append("\nNo more details: ").append(e.getMessage());
        }
        return sb.toString();
    }

    /**
     * 处理启动录制指令
     * 唤醒到前台并开始持续录制（等同点击录制按钮）
     */
    private String handleStartRecordingCommand() {
        AppLog.d(TAG, "处理启动录制指令");
        
        // 如果已经在录制，返回提示
        if (isRecording) {
            return "Already recording.";
        }
        
        // 使用 WakeUpHelper 唤醒应用并启动录制
        // 这确保即使在后台也能正确打开摄像头并录制
        WakeUpHelper.launchForStartRecording(this);
        
        return "Starting. Send /status to check, /stop_rec to stop.";
    }

    /**
     * 处理结束录制指令
     * 停止录制并退到后台
     */
    private String handleStopRecordingCommand() {
        AppLog.d(TAG, "处理结束录制指令");
        
        // 如果没有在录制，返回提示
        if (!isRecording) {
            return "Not recording.";
        }
        
        // 记录录制时长用于返回信息
        String durationInfo = "";
        if (recordingStartTime > 0) {
            long elapsedMs = System.currentTimeMillis() - recordingStartTime;
            long totalSeconds = elapsedMs / 1000;
            long minutes = totalSeconds / 60;
            long seconds = totalSeconds % 60;
            durationInfo = String.format(", recorded %02d:%02d", minutes, seconds);
        }
        
        // 使用 WakeUpHelper 确保应用在前台后停止录制
        // 然后会自动退到后台
        WakeUpHelper.launchForStopRecording(this);
        
        return "Recording stopped" + durationInfo + ".";
    }

    /**
     * 处理前台指令
     * 将应用切换到前台
     */
    private String handleForegroundCommand() {
        AppLog.d(TAG, "处理前台指令");
        
        // 使用 WakeUpHelper 将应用唤醒到前台
        WakeUpHelper.launchForForeground(this);
        
        return "AutoCam never comes to the front of the car's screen by itself.";
    }

    /**
     * 处理后台指令
     * 将应用切换到后台
     */
    private String handleBackgroundCommand() {
        AppLog.d(TAG, "处理后台指令");
        
        // 在主线程中执行退到后台
        runOnUiThread(() -> {
            moveTaskToBack(true);
            AppLog.d(TAG, "应用已切换到后台");
        });
        
        return "AutoCam is behind the other apps now.";
    }

    /**
     * 处理退出指令
     */
    private String handleExitCommand(boolean confirmed) {
        AppLog.d(TAG, "处理退出指令，confirmed=" + confirmed);
        
        if (!confirmed) {
            return "Quit AutoCam? Send /confirm_exit to confirm.";
        }
        
        // 在主线程中执行退出
        runOnUiThread(() -> {
            AppLog.d(TAG, "执行退出操作...");
            exitApp();
        });
        
        return "AutoCam quits.";
    }

    /**
     * 获取当前录制状态（供外部查询）
     */
    public boolean isCurrentlyRecording() {
        return isRecording;
    }

    /**
     * 发送当前录制状态广播（供悬浮窗服务查询）
     */
    public void broadcastCurrentRecordingState() {
        FloatingWindowService.sendRecordingStateChanged(this, isRecording);
    }
    
    /**
     * 重启存储清理任务（配置更改后调用）
     */
    public void restartStorageCleanupTask() {
        if (storageCleanupManager != null) {
            storageCleanupManager.stop();
        }
        storageCleanupManager = new StorageCleanupManager(this);
        storageCleanupManager.start();
        AppLog.d(TAG, "存储清理任务已重启");
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (shell != null && !shell.isLive()) outState.putString("page", shell.current());
        
        // 保存录制状态（用于主题切换后恢复）
        // 注意：只保存非远程录制的状态，远程录制（钉钉指令）不自动恢复
        if (isRecording && !isRemoteRecording) {
            outState.putBoolean("wasRecording", true);
            outState.putLong("recordingStartTime", recordingStartTime);
            outState.putInt("segmentCount", currentSegmentCount);
            AppLog.d(TAG, "onSaveInstanceState: 保存录制状态 - startTime=" + recordingStartTime + ", segment=" + currentSegmentCount);
        } else {
            outState.putBoolean("wasRecording", false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isInBackground = true;
        if (mainScreen != null) mainScreen.setVisible(false);
        com.kooo.evcam.side.SideCameras.appInFront(false);
        AppLog.d(TAG, "onPause called, isRecording=" + isRecording);
        
        if (shell != null) shell.setVisible(false);
        if (largeView != null && largeView.isOpen()) {
            driveHandler.postDelayed(() -> {   // is it the car's 360 view that came over it?
                if (isInBackground && largeView != null && largeView.isOpen() && is360InFront()) largeEnds = true;
            }, 700);
        }
        
        // 通知悬浮窗服务：应用进入后台，显示悬浮窗
        FloatingWindowService.sendAppForegroundState(this, false);
        
        // 根据是否正在录制，决定如何处理摄像头
        if (cameraManager != null) {
            if (isRecording || isRemoteRecording) {
                // 正在录制（手动或远程）：保持摄像头连接（有前台服务保护）
                AppLog.d(TAG, "Recording in progress (manual=" + isRecording + ", remote=" + isRemoteRecording + "), keeping cameras connected");
            } else if (isAutoRecordingPending) {
                // 自动录制正在等待中：保持摄像头连接（开机自启动场景）
                AppLog.d(TAG, "Auto recording pending, keeping cameras connected for startup recording");
            } else if (isDriveWarmKept()) {
                // EVCam Car car3: in P with "Open the cameras in P": kept open, ready to record
                AppLog.d(TAG, "In P: keeping the cameras open, ready to record (warm)");
            } else if (com.kooo.evcam.side.SideCameras.showing()) {
                // 有悬浮窗（补盲/常驻/副屏）正在使用摄像头：保持连接
                // 悬浮窗关闭时会自行释放摄像头（closeCamerasIfIdle）
                AppLog.d(TAG, "Active camera windows exist, keeping cameras connected");
            } else {
                // 未录制且无悬浮窗：主动断开摄像头，释放资源
                AppLog.d(TAG, "Not recording, closing all cameras to release resources");
                cameraManager.closeAllCameras();
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // out of sight for another reason than R or the 360 view: the next time AutoCam opens as usual
        if (largeView != null && largeView.isOpen() && !largeEnds) {
            if (gearNow() == com.kooo.evcam.drive.DriveSignalSource.GEAR_REVERSE || is360InFront()) largeEnds = true;
            else closeLargeInPlace();
        }
        AppLog.d(TAG, "onStop called, isRecording=" + isRecording);
        
        // 如果正在录制但 Activity 即将被销毁，提前停止录制
        // 这给予了比 onDestroy 更充裕的时间来完成清理
        if (isRecording && cameraManager != null && isFinishing()) {
            AppLog.d(TAG, "Activity is finishing, stopping recording in onStop for safer cleanup");
            try {
                cameraManager.stopRecording();
                isRecording = false;
                com.kooo.evcam.drive.RecordingIndicator.update(this, false);
                // 停止录制相关的 UI 更新（Activity 即将销毁，不显示 Toast）
                stopBlinkAnimation();
                stopRecordingTimer();
                // AutoCam: the foreground service keeps running (it listens to the car)
            } catch (Exception e) {
                AppLog.e(TAG, "Error stopping recording in onStop", e);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean wasInBackground = isInBackground;
        isInBackground = false;
        // AutoCam 1.2.5: updated from a version without the terms: asked over this screen, which goes on (it may be recording)
        if (!hiddenPhase && !windowHidden && !Consent.accepted(this)) ConsentActivity.ask(this, null);
        if (!hiddenPhase && shell != null) shell.setVisible(true);   // AutoCam (#27): once a second, only while shown
        if (mainScreen != null) mainScreen.setVisible(!windowHidden);
        if (largeView != null && largeView.isOpen()) {
            driveHandler.removeCallbacks(largeWatch);
            driveHandler.postDelayed(largeWatch, 300);
        }
        com.kooo.evcam.side.SideCameras.appInFront(!hiddenPhase && !windowHidden);
        
        // 标记 Activity 已经完全恢复过一次（用于区分新创建和已存在的 Activity）
        // 这个标记在 onCreate 后第一次 onResume 时设为 true
        boolean wasFirstResume = !hasBeenResumedOnce;
        hasBeenResumedOnce = true;
        
        AppLog.d(TAG, "onResume called, wasInBackground=" + wasInBackground + ", isRecording=" + isRecording + ", firstResume=" + wasFirstResume);

        // EVCam Car: hidden starts go back after a few seconds at most; any other resume is the user: show the app
        if (hiddenPhase) {
            // AutoCam (#1): (re)started while this screen counts as visible, the service gets camera access that
            // lasts in the background: later starts open the cameras without any window
            CameraForegroundService.start(this, "AutoCam", isRecording ? "Recording" : "Running in the background");
            scheduleHiddenSafetyTimeout();
            if (hostOnlyStart) finishHostStartWhenReady(0);
        } else if (windowHidden) {
            restoreVisibleWindow();
        }
        if (!hiddenPhase) {
            CameraForegroundService.kickRepairLoop();
            if (mainScreen != null) mainScreen.setVisible(true);
        }
        // EVCam Car car3: cameras kept open in P after the app goes back need the foreground service's camera
        // access, which Android 11 gives a service (re)started while the app is visible
        if (!hiddenPhase && !isRecording && appConfig.isDriveRecordingEnabled() && appConfig.isDrivePreopenCamerasEnabled()) {
            CameraForegroundService.start(this, "AutoCam", "Running in the background");
        }
        
        // 通知悬浮窗服务：应用进入前台，隐藏悬浮窗
        FloatingWindowService.sendAppForegroundState(this, shell == null || !"screen".equals(shell.current()));   // on their own page the buttons show
        
        // 返回前台时，检查摄像头连接状态
        if (cameraManager != null && wasInBackground) {
            // 初始化 Handler（如果需要）
            if (reopenCameraHandler == null) {
                reopenCameraHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            }
            
            // 取消之前的延迟任务（防抖：避免 onResume 被多次调用时重复打开摄像头）
            if (reopenCameraRunnable != null) {
                reopenCameraHandler.removeCallbacks(reopenCameraRunnable);
                AppLog.d(TAG, "Cancelled previous camera reopen task (debounce)");
            }
            
            // 创建新的延迟任务
            reopenCameraRunnable = () -> {
                // 只在没有正在录制时重新打开（录制时摄像头应该保持连接）
                if (!isRecording && !livePicturesWanted() && !hiddenPhase && !isAutoRecordingPending && !pendingRemoteCommand) {
                    AppLog.d(TAG, "Back on a page without live pictures: cameras left closed");
                } else if (!isRecording) {
                    AppLog.d(TAG, "Reopening cameras after returning from background");
                    cameraManager.openAllCameras();
                    
                    // 检查是否有待处理的远程命令
                    if (pendingRemoteCommand) {
                        AppLog.d(TAG, "Has pending remote command, will execute after cameras ready");
                        // 等待摄像头准备好后执行命令（在 handleRemoteCommand 中处理）
                    }
                    
                    
                } else {
                    AppLog.d(TAG, "Recording in progress, cameras should still be connected");
                }
                
            };
            
            // 延迟100ms后执行（只有最后一次 onResume 会真正执行）
            reopenCameraHandler.postDelayed(reopenCameraRunnable, 100);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (waitingForConsent) return;
        if (mainScreen != null) { mainScreen.destroy(); mainScreen = null; }
        if (shell != null) shell.destroy();

        // 无论是 recreate 还是 finishing，都清掉 Holder 中的旧引用。
        // isFinishing()=true 时（如从最近任务划掉），release() 会清空 cameras map，
        // 但进程可能因 Service 存活而不退出，导致 Holder 持有已清空的实例被复用。
        com.kooo.evcam.camera.CameraManagerHolder.getInstance().setCameraManager(null);

        // 停止调试信息更新
        stopDebugUpdates();

        // 清除静态实例引用
        if (instance == this) {
            instance = null;
        }

        // EVCam Car
        driveHandler.removeCallbacksAndMessages(null);
        
        // 保存当前运行日志到持久化文件（用于下次启动时可上传"Previous Run Log"）
        // 放在 onDestroy 开头，确保在清理其他资源前保存完整日志
        AppLog.saveToPersistentLog(this);

        // 取消自动停止录制的任务
        if (autoStopHandler != null && autoStopRunnable != null) {
            autoStopHandler.removeCallbacks(autoStopRunnable);
        }
        
        // 重置远程录制状态
        isRemoteRecording = false;
        wasManualRecordingBeforeRemote = false;
        
        // 清理远程命令分发器
        if (remoteCommandDispatcher != null) {
            remoteCommandDispatcher.cleanup();
        }
        
        // 清理息屏录制相关资源
        if (screenStateReceiver != null) {
            try {
                unregisterReceiver(screenStateReceiver);
            } catch (Exception e) {
                AppLog.w(TAG, "注销息屏广播接收器时出错: " + e.getMessage());
            }
            screenStateReceiver = null;
        }
        
        // 清理后台切换广播接收器
        if (backgroundCommandReceiver != null) {
            try {
                unregisterReceiver(backgroundCommandReceiver);
            } catch (Exception e) {
                AppLog.w(TAG, "注销后台切换广播接收器时出错: " + e.getMessage());
            }
            backgroundCommandReceiver = null;
        }
        
        // 清理录制切换广播接收器
        if (toggleRecordingReceiver != null) {
            try {
                unregisterReceiver(toggleRecordingReceiver);
            } catch (Exception e) {
                AppLog.w(TAG, "注销录制切换广播接收器时出错: " + e.getMessage());
            }
            toggleRecordingReceiver = null;
        }

        // 清理 USB 状态广播接收器
        if (usbStateReceiver != null) {
            try {
                unregisterReceiver(usbStateReceiver);
            } catch (Exception e) {
                AppLog.w(TAG, "注销 USB 状态广播接收器时出错: " + e.getMessage());
            }
            usbStateReceiver = null;
        }
        if (screenStateHandler != null) {
            if (screenOffBackgroundRunnable != null) {
                screenStateHandler.removeCallbacks(screenOffBackgroundRunnable);
            }
        }

        // AutoCam: the foreground service keeps running after this screen is gone: it listens to the car, and its
        // camera access (given while visible) is what lets the next recording start without a window

        // 【重要】不再在 onDestroy 中停止远程服务
        // 原因：某些车机系统（如星舰7）会在后台强杀 Activity，但进程仍存活
        // 远程服务通过 RemoteServiceManager 以单例模式运行，可以继续接收命令
        // 只有用户明确调用 exitApp() 时才停止所有远程服务
        AppLog.d(TAG, "onDestroy: 远程服务由 RemoteServiceManager 管理，不在此停止");
        
        // 停止存储清理任务
        if (storageCleanupManager != null) {
            storageCleanupManager.stop();
        }
        
        // 停止文件传输服务
        FileTransferManager.getInstance(this).stop();

        // 带超时保护的摄像头资源释放
        if (cameraManager != null) {
            releaseCameraManagerWithTimeout(3000);  // 3秒超时
        }
        
    }
    
    /**
     * 带超时保护的摄像头管理器释放
     * 防止 release() 操作阻塞过久导致 ANR
     * 
     * @param timeoutMs 超时时间（毫秒）
     */
    private void releaseCameraManagerWithTimeout(long timeoutMs) {
        if (cameraManager == null) {
            return;
        }
        
        final CountDownLatch latch = new CountDownLatch(1);
        
        // 在后台线程执行 release，避免阻塞主线程
        new Thread(() -> {
            try {
                AppLog.d(TAG, "Releasing camera manager in background thread...");
                cameraManager.release();
                AppLog.d(TAG, "Camera manager released successfully");
            } catch (Exception e) {
                AppLog.e(TAG, "Error releasing camera manager", e);
            } finally {
                latch.countDown();
            }
        }, "CameraRelease").start();
        
        try {
            // 等待 release 完成，但设置超时避免 ANR
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                AppLog.w(TAG, "Camera manager release timed out after " + timeoutMs + "ms, " +
                        "resources may not be fully released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            AppLog.w(TAG, "Camera manager release interrupted");
        }
    }

    /** Cameras that lost recording in the last moment, said together in one line. */
    private final java.util.Map<String, Integer> recordingLost = new java.util.LinkedHashMap<>();
    /** When each camera was last named in such a message. */
    private final java.util.Map<String, Long> recordingLostSaid = new java.util.HashMap<>();

    /**
     * AutoCam: a file of this camera came out empty and nothing took its place. One message per event: cameras that
     * fail together are named together, and a camera that loses file after file is named every ten minutes only.
     */
    private void onRecordingLost(String position, int seconds) {
        String name = appConfig.getCameraName(position);
        AppLog.w(TAG, "Recording lost: " + name + " camera, about " + seconds + " s");
        long now = android.os.SystemClock.elapsedRealtime();
        Long said = recordingLostSaid.get(position);
        if (said != null && now - said < RECORDING_LOST_REPEAT_MS) {
            return;
        }
        recordingLostSaid.put(position, now);
        boolean first = recordingLost.isEmpty();
        recordingLost.merge(name, seconds, Integer::sum);
        if (first) {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                String text = com.kooo.evcam.camera.RecordedPieces.message(recordingLost);
                recordingLost.clear();
                say(text);
            }, 1500);
        }
    }

    @Override
    public void onBackPressed() {
        if (largeView != null && largeView.isOpen()) { closeLargeView(); return; }
        if (shell != null && shell.onBack()) return;
        moveTaskToBack(true);   // from Live cameras: behind the other apps, still running
    }
    
    // ==================== 亮度/降噪调节相关方法 ====================
    
    /**
     * 获取亮度/降噪调节管理器
     * @return ImageAdjustManager 实例
     */
    public ImageAdjustManager getImageAdjustManager() {
        return imageAdjustManager;
    }
    
    /**
     * 注册摄像头到亮度/降噪调节管理器
     */
    private void registerCamerasToImageAdjustManager() {
        if (imageAdjustManager == null || cameraManager == null) {
            return;
        }
        
        // 清空之前注册的摄像头
        imageAdjustManager.clearCameras();
        
        // 注册各位置的摄像头
        String[] positions = {"front", "back", "left", "right"};
        for (String position : positions) {
            SingleCamera camera = cameraManager.getCamera(position);
            if (camera != null) {
                imageAdjustManager.registerCamera(camera);
            }
        }
        
        // 如果启用了亮度/降噪调节，设置各摄像头的启用状态
        boolean enabled = appConfig.isImageAdjustEnabled();
        if (enabled) {
            setImageAdjustEnabled(true);
        }
        
        AppLog.d(TAG, "Registered cameras to ImageAdjustManager, adjust enabled: " + enabled);
    }
    
    // ==================== 心跳推图相关方法 ====================
    
    /**
     * 获取已连接的摄像头数量
     */
    public int getConnectedCameraCount() {
        if (cameraManager != null) {
            return cameraManager.getConnectedCameraCount();
        }
        return 0;
    }
    
    /**
     * 获取配置的摄像头总数
     */
    public int getTotalCameraCount() {
        return configuredCameraCount;
    }
    
    /**
     * 设置亮度/降噪调节启用状态
     * @param enabled true 表示启用
     */
    public void setImageAdjustEnabled(boolean enabled) {
        if (cameraManager == null) {
            return;
        }
        
        // 设置各摄像头的启用状态
        String[] positions = {"front", "back", "left", "right"};
        for (String position : positions) {
            SingleCamera camera = cameraManager.getCamera(position);
            if (camera != null) {
                camera.setImageAdjustEnabled(enabled);
            }
        }
        
        // 如果启用，立即应用当前配置的参数
        if (enabled && imageAdjustManager != null) {
            // 延迟执行，确保摄像头会话已经配置好
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                imageAdjustManager.updateAllCameras();
            }, 500);
        }
        
        AppLog.d(TAG, "Image adjust enabled: " + enabled);
    }
    
    
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (shell != null) shell.onActivityResult(requestCode, resultCode, data);
    }
    
    // ==================== 静态实例访问 ====================
    
    /**
     * 获取 MainActivity 实例
     * 用于 CameraForegroundService 检查 Activity 是否在运行
     * 
     * @return MainActivity 实例，如果 Activity 未创建或已销毁则返回 null
     */
    public static MainActivity getInstance() {
        return instance;
    }

    // ==================== EVCam Car: hidden starts and recording while driving ====================

    private final android.os.Handler driveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int savedWindowAnimations = -1;

    private static boolean isHiddenIntent(Intent intent) {
        return intent != null && (intent.getBooleanExtra(EXTRA_HIDDEN, false));
    }

    /**
     * Makes this activity invisible and see-through for touches while it starts the cameras: fully transparent
     * (window alpha 0), not touchable, not focusable, no animation, and translucent (Android 11's
     * Activity.setTranslucent) so the app underneath stays drawn. For the system it is still a visible activity,
     * which is what lets the app open the cameras and keep its foreground service's camera access.
     */
    private void applyHiddenWindow() {
        try {
            android.view.Window w = getWindow();
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            if (!windowHidden) savedWindowAnimations = lp.windowAnimations;
            lp.alpha = 0f;
            lp.windowAnimations = 0;
            w.setAttributes(lp);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setTranslucent(true);
            }
            overridePendingTransition(0, 0);
            windowHidden = true;
            AppLog.d(TAG, "Hidden start: window transparent and not touchable");
        } catch (Exception e) {
            AppLog.e(TAG, "Hidden window failed: " + e.getMessage(), e);
        }
    }

    private void restoreVisibleWindow() {
        try {
            android.view.Window w = getWindow();
            w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.alpha = 1f;
            if (savedWindowAnimations >= 0) lp.windowAnimations = savedWindowAnimations;
            w.setAttributes(lp);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setTranslucent(false);
            }
            windowHidden = false;
            com.kooo.evcam.side.SideCameras.appInFront(true);
            if (hiddenSafetyRunnable != null) driveHandler.removeCallbacks(hiddenSafetyRunnable);
            AppLog.d(TAG, "App opened: window shown");
        } catch (Exception e) {
            AppLog.e(TAG, "Showing the window failed: " + e.getMessage(), e);
        }
    }

    private void scheduleHiddenSafetyTimeout() {
        if (hiddenSafetyRunnable != null) driveHandler.removeCallbacks(hiddenSafetyRunnable);
        hiddenSafetyRunnable = () -> {
            if (!hiddenPhase) return;
            if (driveWarmPending) {
                AppLog.w(TAG, "Warm open took too long: back to the background");
                cancelDriveWarm();
                endDriveWarm(false, "cameras not ready in time");
                return;
            }
            if (driveStartPending) {
                AppLog.w(TAG, "Hidden start took too long: back to the background");
                driveStartPending = false;
                if (!isRecording) {
                    isAutoRecordingPending = false;
                    DriveRecordingManager.get(this).onAutoStartFailed("cameras not ready in time");
                }
            }
            finishHiddenPhase();
        };
        // a drive start waits for the cameras; any other hidden start (upstream's silent start) needs only the
        // window drawn once so the camera previews exist, as upstream's own move-back after focus did
        driveHandler.postDelayed(hiddenSafetyRunnable, (driveStartPending || driveWarmPending) ? HIDDEN_PHASE_MAX_MS : 4000);
    }

    /** AutoCam (#1): the host start steps back as soon as the camera manager exists (at most 4 s). */
    private void finishHostStartWhenReady(int tries) {
        driveHandler.postDelayed(() -> {
            if (!hiddenPhase || !hostOnlyStart) return;
            if (cameraManager != null || tries >= 20) {
                AppLog.d(TAG, "Host start done (" + (cameraManager != null ? "camera manager ready" : "no camera manager yet") + ", " + (tries + 1) * 200 + " ms)");
                finishHiddenPhase();
            } else {
                finishHostStartWhenReady(tries + 1);
            }
        }, 200);
    }

    /** Leaves the hidden start: the task goes behind whatever was in front. The window stays hidden until opened. */
    private void finishHiddenPhase() {
        if (hiddenSafetyRunnable != null) driveHandler.removeCallbacks(hiddenSafetyRunnable);
        if (!hiddenPhase) return;
        hiddenPhase = false;
        hostOnlyStart = false;
        AppLog.d(TAG, "Hidden start done, recording=" + isRecording + ": back to the background");
        moveTaskToBack(true);
        overridePendingTransition(0, 0);
    }

    /** Waits for the cameras (they open once the previews exist), records, then goes back. */
    private void beginDriveStart() {
        cancelDriveWarm();
        driveStartPending = true;
        isAutoRecordingPending = true;   // onPause keeps the cameras open
        CameraForegroundService.kickRepairLoop();
        if (driveStartRunnable != null) driveHandler.removeCallbacks(driveStartRunnable);
        final long began = android.os.SystemClock.uptimeMillis();
        final long[] firstUp = {0};
        final boolean[] opened = {false};
        // AutoCam (#1, #15): in the background (no window) the cameras are opened at once; on screen they come up with
        // the previews, and are asked for after 2 s if not. Recording starts as soon as every camera is up, or 1.5 s
        // after the first if one is slow (EVCam waited 2 s in any case)
        if (cameraManager != null && !cameraManager.hasConnectedCameras() && (isInBackground || windowHidden || !livePicturesWanted())) {
            opened[0] = true;
            cameraManager.openAllCameras();
        }
        driveStartRunnable = new Runnable() {
            @Override
            public void run() {
                if (!driveStartPending) return;
                if (isRecording) {
                    endDriveStart(true, null);
                    return;
                }
                if (!checkPermissions()) {
                    endDriveStart(false, "permissions missing");
                    return;
                }
                long now = android.os.SystemClock.uptimeMillis();
                if (cameraManager != null && cameraManager.hasConnectedCameras()) {
                    if (firstUp[0] == 0) firstUp[0] = now;
                    int up = cameraManager.getConnectedCameraCount();
                    if (up >= Math.max(1, configuredCameraCount) || now - firstUp[0] >= 1_500 || now - began >= 22_000) {
                        AppLog.d(TAG, "Drive start: " + up + " of " + configuredCameraCount + " cameras up after " + (now - began) + " ms, recording");
                        startRecordingQuietly();
                        endDriveStart(isRecording, isRecording ? null : "recording did not start");
                        return;
                    }
                } else if (cameraManager != null && !opened[0] && now - began >= 2_000) {
                    opened[0] = true;
                    cameraManager.openAllCameras();
                }
                if (now - began > 28_000) {
                    endDriveStart(false, "cameras did not open");
                    return;
                }
                driveHandler.postDelayed(this, 100);
            }
        };
        driveHandler.post(driveStartRunnable);
        if (hiddenPhase) scheduleHiddenSafetyTimeout();
    }

    /** AutoCam (#19): a start still waiting for the cameras is called off; a hidden window goes back at once. */
    public void driveCancelStart(String why) {
        if (!driveStartPending) return;
        AppLog.d(TAG, "Drive start called off: " + why);
        driveStartPending = false;
        if (driveStartRunnable != null) driveHandler.removeCallbacks(driveStartRunnable);
        if (!isRecording) {
            isAutoRecordingPending = false;
            DriveRecordingManager m = DriveRecordingManager.peek();
            boolean keep = m != null && m.keepCamerasOpen();
            if (!keep && (isInBackground || windowHidden) && cameraManager != null && !com.kooo.evcam.side.SideCameras.showing()) {
                cameraManager.closeAllCameras();
            }
        }
        if (hiddenPhase) finishHiddenPhase();
    }

    /** AutoCam: for DriveRecordingManager and the service. */
    public boolean isDriveStartPendingNow() { return driveStartPending; }

    public boolean isRecordingNow() { return isRecording; }

    /** 1.1.0: the cameras closed and opened again, for a new picture size. False while recording: then later. */
    public boolean reopenCameras() {
        if (isRecording || driveStartPending || cameraManager == null) return false;
        MultiCameraManager m = cameraManager;
        m.closeAllCameras();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> { if (!isInBackground && !isRecording && m == cameraManager && livePicturesWanted()) m.openAllCameras(); }, 600);
        return true;
    }

    // ==================== AutoCam 1.1.1: no cameras on pages without live pictures ====================

    /** A quick look at another page does not switch the cameras. */
    private static final long CAMERAS_REST_AFTER_MS = 5_000;
    private long camerasIdleSince = 0;

    private boolean livePicturesWanted() { return shell == null || shell.livePictures(); }

    /** Another page came in front. Live pictures: the cameras come back (on the EX5 all four within 0.3 s). */
    public void onPageShown() {
        camerasIdleSince = 0;
        if (cameraManager == null || !livePicturesWanted() || isInBackground || windowHidden || hiddenPhase) return;
        if (isRecording || isRemoteRecording || cameraManager.isRecording()) return;     // open already
        if (cameraManager.getConnectedCameraCount() < configuredCameraCount && checkPermissions()) cameraManager.openAllCameras();
    }

    /** Once a second while AutoCam is on the screen: cameras nobody looks at and nothing records with are closed. */
    public void restIdleCameras() {
        boolean idle = cameraManager != null && !livePicturesWanted() && !isInBackground && !windowHidden && !hiddenPhase
                && !isRecording && !isRemoteRecording && !isPreparingRecording && !isAutoRecordingPending && !driveStartPending
                && !pendingRemoteCommand && !cameraManager.isRecording() && !isDriveWarmKept()
                && !com.kooo.evcam.side.SideCameras.showing() && cameraManager.hasConnectedCameras();
        long now = android.os.SystemClock.elapsedRealtime();
        if (!idle) camerasIdleSince = 0;
        else if (camerasIdleSince == 0) camerasIdleSince = now;
        else if (now - camerasIdleSince >= CAMERAS_REST_AFTER_MS) {
            camerasIdleSince = 0;
            AppLog.d(TAG, "Page \"" + shell.current() + "\" shows no live pictures and nothing records: cameras closed");
            cameraManager.closeAllCameras();
        }
    }

    /** Not on screen: in the background, or still the hidden start. */
    public boolean isInBackgroundNow() { return isInBackground || windowHidden; }

    public boolean isOnScreenNow() { return !isInBackground && !windowHidden; }

    private void endDriveStart(boolean ok, String why) {
        driveStartPending = false;
        if (!ok) {
            isAutoRecordingPending = false;
            DriveRecordingManager.get(this).onAutoStartFailed(why);
        }
        AppLog.d(TAG, "Drive start " + (ok ? "recording" : "failed: " + why));
        if (hiddenPhase) driveHandler.postDelayed(this::finishHiddenPhase, ok ? 1000 : 0);
    }

    private void startRecordingQuietly() {
        quietRecordingToasts = true;
        try {
            startRecording();
        } finally {
            quietRecordingToasts = false;
        }
    }

    /** For DriveRecordingManager. */
    public boolean isDriveRecordingActive() {
        return isRecording || driveStartPending;
    }

    /**
     * For DriveRecordingManager: starts recording without a new start of the activity, if that can work now.
     * False means "start me hidden".
     */
    public boolean driveStartRecordingDirectly() {
        if (isRecording || driveStartPending) return true;
        if (driveWarmPending) {
            // car3: the warm open is still on its way (hidden): it becomes a drive start
            AppLog.d(TAG, "Drive start during the warm open: recording as soon as the cameras are up");
            beginDriveStart();
            return true;
        }
        boolean onScreen = !isInBackground && !windowHidden;
        if (cameraManager == null || !cameraManager.hasConnectedCameras()) {
            if (onScreen) {
                beginDriveStart();   // open on screen: the cameras come up here
                return true;
            }
            if (cameraManager != null && !hiddenPhase) {
                // AutoCam (#1): this screen exists behind whatever is in front: the cameras are opened from here,
                // without any window coming up (the car hides its 360/reverse view when another task comes to front)
                AppLog.d(TAG, "Drive start in the background: opening the cameras, no window");
                beginDriveStart();
                return true;
            }
            if (hiddenPhase) {
                beginDriveStart();   // the hidden start is still on its way: it records once the cameras are up
                return true;
            }
            return false;
        }
        startRecordingQuietly();
        return isRecording;
    }

    /** For DriveRecordingManager: the car has been in P for the delay. Closes the file properly. */
    public void driveStopRecording() {
        driveStartPending = false;
        if (isRemoteRecording) {
            AppLog.d(TAG, "Drive stop skipped: a remote recording is running");
            return;
        }
        boolean keepWarm = DriveRecordingManager.get(this).keepCamerasOpen();
        if (isRecording) {
            quietRecordingToasts = true;
            keepServiceOnStop = keepWarm;
            try {
                stopRecording();
            } finally {
                quietRecordingToasts = false;
                keepServiceOnStop = false;
            }
        }
        isAutoRecordingPending = false;
        if (keepWarm) {
            AppLog.d(TAG, "Drive stop: recording stopped, cameras kept open in P (warm)");
            return;
        }
        if ((isInBackground || windowHidden) && cameraManager != null && !com.kooo.evcam.side.SideCameras.showing()) {
            AppLog.d(TAG, "Drive stop: app in the background, cameras closed");
            cameraManager.closeAllCameras();
        }
    }

    // ==================== EVCam Car car3: cameras open in P, ready to record ====================

    /** For DriveRecordingManager: at least one camera is open. */
    public boolean isDriveCamerasOpen() {
        return cameraManager != null && cameraManager.hasConnectedCameras();
    }

    public boolean isDriveWarmPending() {
        return driveWarmPending;
    }

    private boolean isDriveWarmKept() {
        if (driveWarmPending) return true;
        DriveRecordingManager m = DriveRecordingManager.peek();
        return m != null && m.keepCamerasOpen();
    }

    /**
     * For DriveRecordingManager: the app is open on screen, where its cameras come up by themselves. Started here,
     * while visible, the foreground service keeps camera access once the app goes to the background (Android 11).
     * False: not on screen, start me hidden.
     */
    public boolean driveWarmCamerasOnScreen() {
        if (isInBackground || windowHidden) return false;
        if (!isRecording) CameraForegroundService.start(this, "AutoCam", "Cameras are ready");
        if (cameraManager != null && !cameraManager.hasConnectedCameras()) {
            AppLog.d(TAG, "In P, app on screen: opening the cameras");
            cameraManager.openAllCameras();
        }
        return true;
    }

    /** AutoCam: opens the cameras in P without a window, if this screen exists behind the others. */
    public boolean driveWarmInBackground() {
        if (cameraManager == null || hiddenPhase || driveStartPending || isRecording) return false;
        if (!isInBackground && !windowHidden) return false;
        AppLog.d(TAG, "In P: opening the cameras in the background, no window");
        beginDriveWarm();
        return true;
    }

    /** Opens the cameras without recording (hidden start in P), then goes back. */
    private void beginDriveWarm() {
        if (driveStartPending || isRecording) return;
        driveWarmPending = true;
        if (driveWarmRunnable != null) driveHandler.removeCallbacks(driveWarmRunnable);
        // started while this activity is visible: the service's camera access lasts after moving back
        CameraForegroundService.start(this, "AutoCam", "Cameras are ready");
        AppLog.d(TAG, "In P: opening the cameras without recording (warm)");
        final int[] attempt = {0};
        final int[] readyPolls = {0};
        driveWarmRunnable = new Runnable() {
            @Override
            public void run() {
                if (!driveWarmPending) return;
                if (isRecording || driveStartPending) {
                    driveWarmPending = false;
                    return;
                }
                if (!checkPermissions()) {
                    endDriveWarm(false, "permissions missing");
                    return;
                }
                if (cameraManager != null && cameraManager.hasConnectedCameras()) {
                    // give the other cameras a moment once the first is up
                    if (++readyPolls[0] >= 4 || attempt[0] >= 44) {
                        endDriveWarm(true, null);
                        return;
                    }
                } else if (cameraManager != null && (attempt[0] == 4 || (attempt[0] == 0 && (isInBackground || windowHidden) && !hiddenPhase))) {
                    cameraManager.openAllCameras();
                }
                if (++attempt[0] > 56) {
                    endDriveWarm(false, "cameras did not open");
                    return;
                }
                driveHandler.postDelayed(this, 500);
            }
        };
        driveHandler.post(driveWarmRunnable);
        if (hiddenPhase) scheduleHiddenSafetyTimeout();
    }

    private void endDriveWarm(boolean ok, String why) {
        driveWarmPending = false;
        int n = cameraManager != null ? cameraManager.getConnectedCameraCount() : 0;
        if (ok) {
            AppLog.d(TAG, "Cameras warm (open, not recording): " + n + " connected");
        } else {
            AppLog.w(TAG, "Warm open failed: " + why);
            if (cameraManager != null && !isRecording && !driveStartPending && (isInBackground || windowHidden)
                    && !com.kooo.evcam.side.SideCameras.showing()) {
                cameraManager.closeAllCameras();
            }
        }
        DriveRecordingManager.get(this).onWarmResult(ok, why);
        if (hiddenPhase && !driveStartPending) driveHandler.postDelayed(this::finishHiddenPhase, ok ? 1000 : 0);
    }

    private void cancelDriveWarm() {
        if (driveWarmRunnable != null) driveHandler.removeCallbacks(driveWarmRunnable);
        driveWarmPending = false;
    }

    /**
     * For DriveRecordingManager: closes cameras that were kept open in P (option or master switched off, or the
     * car left P without recording), unless something else uses them or the app is on screen. True if closed.
     */
    public boolean driveReleaseWarmCameras() {
        if (cameraManager == null) return false;
        if (isRecording || isRemoteRecording || driveStartPending || isAutoRecordingPending || isPreparingRecording
                || cameraManager.isRecording()) return false;
        if (hiddenPhase && !driveWarmPending) return false;     // upstream's own silent start
        boolean warming = driveWarmPending;
        cancelDriveWarm();
        if (warming && hiddenPhase) driveHandler.post(this::finishHiddenPhase);
        if (!isInBackground && !windowHidden) return false;     // on screen: the screen keeps its cameras
        if (com.kooo.evcam.side.SideCameras.showing()) return false;
        if (!cameraManager.hasConnectedCameras() && !warming) return false;
        AppLog.d(TAG, "Warm cameras closed: no longer wanted in P");
        cameraManager.closeAllCameras();
        return true;
    }

    /**
     * Status of a camera (camera thread). A camera kept open in P without recording that reports an error or a
     * disconnection (the car's own camera app took it, or camera access from the background was cut) is not
     * reconnected: all cameras are let go, and DriveRecordingManager decides whether to try again later. True if so
     * (no "reconnecting" toast then).
     */
    private boolean driveOnCameraStatus(String cameraId, String status) {
        if (status == null || !(status.contains("Error") || status.contains("Disconnected"))) return false;
        if (isRecording || isRemoteRecording || driveStartPending || driveWarmPending || hiddenPhase
                || isAutoRecordingPending || isPreparingRecording) return false;
        if (!isInBackground && !windowHidden) return false;
        DriveRecordingManager m = DriveRecordingManager.peek();
        if (m == null || !m.keepCamerasOpen()) return false;
        runOnUiThread(() -> {
            if (isRecording || driveStartPending || cameraManager == null || com.kooo.evcam.side.SideCameras.showing()) return;
            AppLog.w(TAG, "Warm camera " + cameraId + " lost (" + status + "): letting all cameras go, no reconnect");
            cameraManager.closeAllCameras();
            m.onWarmLost("camera " + cameraId + ": " + status);
        });
        return true;
    }

    // ==================== AutoCam: Hide, Quit ====================

    /** AutoCam (#17): the main screen's button: AutoCam goes behind the other apps and keeps running. */
    private void hideApp() {
        AppLog.d(TAG, "Hide pressed: moved to the background");
        moveTaskToBack(true);
    }

    /** AutoCam (#17): Quit from the page "App", after a confirmation. */
    public void confirmQuit() {
        shell.kit().confirm("Quit AutoCam?", false, "Quit", 2, this::exitApp,
                "Recording stops and AutoCam closes. It starts again by itself, at the latest the next time the car starts.",
                "To keep it running and only get it out of the way, use Hide on Live cameras.");
    }

}
