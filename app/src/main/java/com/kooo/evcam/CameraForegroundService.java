package com.kooo.evcam;


import com.kooo.evcam.AppLog;
import com.kooo.evcam.camera.MultiCameraManager;
// import android.app.AlarmManager;  // 已移除，使用 TIME_TICK 替代
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
// import android.os.SystemClock;  // 已移除 AlarmManager
import android.util.Log;

import androidx.core.app.NotificationCompat;

/**
 * 前台服务，用于在后台使用摄像头
 * Android 11+ 要求后台使用摄像头时必须有前台服务
 * 
 * 增强保活功能：
 * - 当无障碍服务未开启时，此服务会动态注册 TIME_TICK 广播
 * - TIME_TICK 每分钟触发一次，可以保持应用活跃
 * - onTaskRemoved: 用户滑动清除应用时自动重启
 * - onDestroy: 服务被杀时发送延迟重启广播
 * - WakeLock: 防止系统休眠（需用户开启）
 */
public class CameraForegroundService extends Service {
    private static final String TAG = "CameraForegroundService";
    private static final String CHANNEL_ID = "camera_service_channel";
    private static final int NOTIFICATION_ID = 1001;
    
    // 服务重启延迟时间
    private static final long RESTART_DELAY_MS = 1000;

    private static final long CAMERA_REPAIR_INTERVAL_MS = 10000;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable cameraRepairRunnable;

    private static volatile boolean isForegroundReady = false;
    private static final java.util.List<Runnable> pendingReadyCallbacks = new java.util.ArrayList<>();

    /**
     * 前台服务就绪后执行回调。
     * 如果服务已经运行，立即在主线程执行；否则排队等待 startForeground 完成后执行。
     */
    public static void whenReady(Context context, Runnable callback) {
        if (isForegroundReady) {
            callback.run();
        } else {
            synchronized (pendingReadyCallbacks) {
                pendingReadyCallbacks.add(callback);
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        AppLog.d(TAG, "Service created");
        com.kooo.evcam.ui.Upgrade.run(this, new AppConfig(this));
        createNotificationChannel();
        com.kooo.evcam.camera.VideoRescue.later(this);     // videos cut off by a power cut are made playable
        
        // 如果无障碍服务未运行，则在此注册 TIME_TICK 广播
        registerTimeTickIfNeeded();
        
        // 获取 WakeLock 防止系统休眠（车机必须）
        acquireWakeLock();
        
        // 启动远程服务（钉钉/Telegram）
        // 这样远程服务不依赖 MainActivity，即使 Activity 被杀也能继续运行
        startRemoteServicesIfNeeded();

        startCameraRepairLoop();

        // EVCam Car: recording while driving listens to the car from here, without any screen of the app
        com.kooo.evcam.drive.DriveRecordingManager.get(this).ensureRunning();
        // and a recording dot left in the top bar by a process that died is removed
        com.kooo.evcam.drive.RecordingIndicator.sync(this);
    }
    
    /**
     * 启动远程服务（如果配置了自动启动）
     * EVCam Car: each of these has its own switch; upstream also needed "Auto-Start on Boot" (removed) and started the
     * main screen here for its "Auto-Start Recording" (removed: recording by itself follows the gear only).
     */
    private void startRemoteServicesIfNeeded() {
        try {
            AppConfig appConfig = new AppConfig(this);
            RemoteServiceManager.getInstance().startRemoteServicesFromService(this);

            // 启动悬浮窗（如果已启用）
            if (appConfig.isFloatingWindowEnabled()) {
                AppLog.d(TAG, "悬浮窗已启用，从 Service 启动悬浮窗...");
                FloatingWindowService.start(this);
            }
        } catch (Exception e) {
            AppLog.e(TAG, "启动远程服务失败: " + e.getMessage(), e);
        }
    }
    
    
    /**
     * 获取 WakeLock 防止系统休眠（PARTIAL：只保持 CPU，不亮屏）
     * EVCam Car: always while the service runs (upstream: only with "Auto-Start on Boot", on by default, removed).
     * It does not touch the screen and cannot keep the car's screen system powered: the car switches it off.
     */
    private void acquireWakeLock() {
        // AutoCam (#11): no wake lock for as long as the service runs; DriveRecordingManager holds one only while
        // recording or while the car is kept awake (WakeUpHelper.setPersistentWakeLockWanted)
    }
    
    /**
     * 如果无障碍服务未运行，则注册 TIME_TICK 广播
     * 作为备份保活方案（每分钟触发，比 AlarmManager 更频繁更可靠）
     */
    private void registerTimeTickIfNeeded() {
        if (!KeepAliveAccessibilityService.isRunning() && !KeepAliveReceiver.isTimeTickRegistered()) {
            AppLog.d(TAG, "无障碍服务未运行，在前台服务中注册 TIME_TICK");
            KeepAliveReceiver.registerTimeTick(this);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppLog.d(TAG, "Service started");
        
        // 每次启动时检查并注册 TIME_TICK
        registerTimeTickIfNeeded();
        
        // 确保 WakeLock 已获取
        acquireWakeLock();
        
        // 确保远程服务和悬浮窗已启动（处理 START_STICKY 自动重启的情况）
        // onCreate 可能不会被调用（服务自动恢复时），所以这里也要检查
        ensureRemoteServicesStarted();
        startCameraRepairLoop();
        com.kooo.evcam.drive.DriveRecordingManager.get(this).ensureRunning();

        // 从Intent获取通知内容，如果没有则使用默认内容
        String title = intent != null ? intent.getStringExtra("title") : null;
        String content = intent != null ? intent.getStringExtra("content") : null;

        if (title == null) {
            title = "AutoCam";
        }
        if (content == null) {
            content = "Running in the background";
        }

        // 创建通知
        Notification notification = createNotification(title, content);

        // 启动前台服务
        // EVCam Car car5: the types given explicitly: camera as before, and location when the location permission is
        // given, so EVCam may read the Wi-Fi name and one position in the background when the car goes to P (sentry,
        // "Also at home" off). The service gets that only when started from a visible moment, as the camera.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                types |= android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
            }
            try {
                startForeground(NOTIFICATION_ID, notification, types);
            } catch (SecurityException e) {
                // AutoCam 1.2.3: Android 14 and later (never the EX5's Android 11) gives these types only with the
                // camera allowed and from a visible moment. Until then the service runs without them, instead of the
                // app ending here; the next start from the app's screen gets them.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) throw e;
                AppLog.w(TAG, "No camera in the background yet: " + e.getMessage());
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            }
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        // 标记就绪，执行所有等待的回调
        isForegroundReady = true;
        synchronized (pendingReadyCallbacks) {
            for (Runnable cb : pendingReadyCallbacks) {
                mainHandler.post(cb);
            }
            pendingReadyCallbacks.clear();
        }

        return START_STICKY;
    }
    
    /**
     * 确保远程服务和悬浮窗已启动
     * 用于处理 START_STICKY 自动重启的情况（此时 onCreate 不会被调用）
     */
    private void ensureRemoteServicesStarted() {
        try {
            AppConfig appConfig = new AppConfig(this);

            // 检查并启动悬浮窗
            if (appConfig.isFloatingWindowEnabled() && !FloatingWindowService.isRunning()) {
                AppLog.d(TAG, "悬浮窗未运行，重新启动...");
                FloatingWindowService.start(this);
            }
            
            // 检查并启动远程服务（如果未运行）
            RemoteServiceManager serviceManager = RemoteServiceManager.getInstance();
            if (!serviceManager.hasAnyServiceRunning()) {
                AppLog.d(TAG, "远程服务未运行，重新启动...");
                serviceManager.startRemoteServicesFromService(this);
            }
        } catch (Exception e) {
            AppLog.e(TAG, "确保服务启动失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void onDestroy() {
        AppLog.d(TAG, "Service destroyed - 尝试重启...");
        isForegroundReady = false;
        if (running == this) running = null;
        stopCameraRepairLoop();

        // 服务被杀时，发送延迟重启广播
        scheduleServiceRestart();

        super.onDestroy();
    }

    private void startCameraRepairLoop() {
        stopCameraRepairLoop();
        cameraRepairRunnable = new Runnable() {
            @Override
            public void run() {
                try {
                    com.kooo.evcam.camera.MultiCameraManager cameraManager = com.kooo.evcam.camera.CameraManagerHolder.getInstance().getCameraManager();
                    // AutoCam (#11): only while the cameras are wanted open (recording, the app on screen, the cameras
                    // kept open in P, a camera window); otherwise nothing is repaired and the loop stops until kicked
                    if (!camerasWanted()) {
                        cameraRepairRunnable = null;
                        return;
                    }
                    if (cameraManager != null) {
                        int repaired = cameraManager.checkAndRepairCameras();
                        if (repaired > 0) {
                            AppLog.w(TAG, "Camera repair triggered for " + repaired + " cameras");
                        }
                    }
                } catch (Exception e) {
                    AppLog.e(TAG, "Camera repair loop error: " + e.getMessage(), e);
                }
                mainHandler.postDelayed(this, CAMERA_REPAIR_INTERVAL_MS);
            }
        };
        mainHandler.postDelayed(cameraRepairRunnable, CAMERA_REPAIR_INTERVAL_MS);
    }

    private static boolean camerasWanted() {
        MainActivity a = MainActivity.getInstance();
        if (a != null && (a.isRecordingNow() || a.isDriveStartPendingNow() || !a.isInBackgroundNow())) return true;
        com.kooo.evcam.drive.DriveRecordingManager m = com.kooo.evcam.drive.DriveRecordingManager.peek();
        if (m != null && m.keepCamerasOpen()) return true;
        return com.kooo.evcam.side.SideCameras.showing() || com.kooo.evcam.drive.ScreenlessRecorder.active();
    }

    private static CameraForegroundService running;

    /** AutoCam: the cameras are wanted again (recording, the app shown): the repair loop runs again if it stopped. */
    public static void kickRepairLoop() {
        CameraForegroundService s = running;
        if (s != null) s.mainHandler.post(() -> { if (s.cameraRepairRunnable == null) s.startCameraRepairLoop(); });
    }

    private void stopCameraRepairLoop() {
        if (cameraRepairRunnable != null) {
            mainHandler.removeCallbacks(cameraRepairRunnable);
            cameraRepairRunnable = null;
        }
    }
    
    /**
     * 当用户从最近任务中滑动清除应用时调用
     * 这是保活的关键：在被清除时重新启动服务
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        AppLog.d(TAG, "onTaskRemoved - 应用被从最近任务清除，尝试重启服务...");
        
        // 立即重启服务
        scheduleServiceRestart();
        
        super.onTaskRemoved(rootIntent);
    }
    
    /**
     * 调度服务重启
     * 使用 Handler 延迟重启，避免立即重启被系统拦截
     */
    private void scheduleServiceRestart() {
        try {
            // 方案1：使用 Handler 延迟重启
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    AppLog.d(TAG, "执行延迟重启...");
                    start(getApplicationContext(), "AutoCam", "Running in the background");
                } catch (Exception e) {
                    AppLog.e(TAG, "延迟重启失败: " + e.getMessage(), e);
                }
            }, RESTART_DELAY_MS);
            
            // 方案2：发送保活广播（备份）
            KeepAliveReceiver.sendKeepAliveCheck(getApplicationContext());
            
        } catch (Exception e) {
            AppLog.e(TAG, "调度重启失败: " + e.getMessage(), e);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /**
     * 创建通知渠道（Android 8.0+）
     */
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "AutoCam is running",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Shown while AutoCam works in the background");
            channel.setShowBadge(false);

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    /**
     * 创建通知
     */
    private Notification createNotification(String title, String content) {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                notificationIntent,
                PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(content)
                .setSmallIcon(R.drawable.kit_live)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    /**
     * 更新通知内容
     */
    public void updateNotification(String title, String content) {
        Notification notification = createNotification(title, content);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, notification);
        }
    }

    /**
     * 静态方法：启动前台服务
     * @param context 上下文
     * @param title 通知标题
     * @param content 通知内容
     */
    public static void start(Context context, String title, String content) {
        if (!Consent.mayRun(context)) return;     // AutoCam 1.2.5: the terms first
        Intent intent = new Intent(context, CameraForegroundService.class);
        intent.putExtra("title", title);
        intent.putExtra("content", content);
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Android 13+ 对前台服务启动有限制，但录制时需要强制启动
            // 使用 startForegroundService 启动，服务必须在 5 秒内调用 startForeground
            try {
                context.startForegroundService(intent);
                AppLog.d(TAG, "Starting foreground service: " + title);
            } catch (Exception e) {
                AppLog.e(TAG, "启动前台服务失败: " + e.getMessage(), e);
                // 如果失败，尝试普通启动
                try {
                    context.startService(intent);
                    AppLog.d(TAG, "尝试普通服务启动");
                } catch (Exception e2) {
                    AppLog.e(TAG, "普通启动也失败: " + e2.getMessage(), e2);
                }
            }
        } else {
            context.startService(intent);
            AppLog.d(TAG, "Starting service: " + title);
        }
    }
    
    /**
     * 检查应用是否在前台
     */
    private static boolean isAppInForeground(Context context) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                java.util.List<android.app.ActivityManager.RunningAppProcessInfo> processes = am.getRunningAppProcesses();
                if (processes != null) {
                    for (android.app.ActivityManager.RunningAppProcessInfo process : processes) {
                        if (process.processName.equals(context.getPackageName())) {
                            // 优先检查 IMPORTANCE_FOREGROUND 或 IMPORTANCE_VISIBLE
                            return process.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                                    || process.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
                        }
                    }
                }
            }
        } catch (Exception e) {
            AppLog.e(TAG, "检查应用前台状态失败: " + e.getMessage(), e);
        }
        return false;
    }

    /**
     * 静态方法：停止前台服务
     * @param context 上下文
     */
    public static void stop(Context context) {
        isForegroundReady = false;
        Intent intent = new Intent(context, CameraForegroundService.class);
        context.stopService(intent);
        AppLog.d(TAG, "Stopping foreground service");
    }
}
