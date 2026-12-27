package com.kooo.evcam;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.Nullable;

/**
 * 悬浮窗服务
 * AutoCam: the button that opens the app from anywhere (see ui.FloatingButton); drag it, tap it. Hidden while AutoCam is in front.
 */
public class FloatingWindowService extends Service {
    private static final String TAG = "FloatingWindowService";
    
    // 服务运行状态（用于外部检查）
    private static boolean isServiceRunning = false;
    private static volatile boolean recordingNow;
    private static volatile long recordingSince;
    private static volatile boolean appInFront;

    /** The floating buttons hide while AutoCam itself is in front (not on their own page). */
    public static boolean isAppInFront() { return appInFront; }

    /** AutoCam: whether it records right now, and since when: a button that appears during a recording shows it at once. */
    public static boolean isRecordingNow() { return recordingNow; }

    public static long recordingSince() { return recordingSince; }
    
    // 广播动作
    public static final String ACTION_RECORDING_STATE_CHANGED = "com.github.autocam.RECORDING_STATE_CHANGED";
    public static final String EXTRA_IS_RECORDING = "is_recording";
    public static final String ACTION_UPDATE_FLOATING_WINDOW = "com.github.autocam.UPDATE_FLOATING_WINDOW";
    public static final String ACTION_APP_FOREGROUND_STATE = "com.github.autocam.APP_FOREGROUND_STATE";
    public static final String EXTRA_IS_FOREGROUND = "is_foreground";
    
    private WindowManager windowManager;
    private View floatingView;
    private com.kooo.evcam.ui.FloatingButton button;
    private WindowManager.LayoutParams layoutParams;
    private AppConfig appConfig;
    
    // 录制状态
    private boolean isRecording = false;
    
    // 拖动相关
    private int initialX;
    private int initialY;
    private float initialTouchX;
    private float initialTouchY;
    private boolean isDragging = false;
    private static final int CLICK_THRESHOLD = 10;  // 点击阈值（像素）
    
    // 广播接收器
    private BroadcastReceiver recordingStateReceiver;
    private BroadcastReceiver updateReceiver;
    private BroadcastReceiver foregroundStateReceiver;
    
    // 悬浮窗显示状态
    private boolean isFloatingWindowVisible = true;
    
    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.d(TAG, "FloatingWindowService onCreate");
        isServiceRunning = true;
        
        appConfig = new AppConfig(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        
        // 创建悬浮窗
        createFloatingWindow();
        
        // 注册录制状态广播接收器
        registerRecordingStateReceiver();
        
        // 注册更新悬浮窗广播接收器
        registerUpdateReceiver();
        
        // 注册前台状态广播接收器
        registerForegroundStateReceiver();
    }
    
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppLog.d(TAG, "FloatingWindowService onStartCommand");
        return START_STICKY;
    }
    
    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
    
    @Override
    public void onDestroy() {
        super.onDestroy();
        AppLog.d(TAG, "FloatingWindowService onDestroy");
        isServiceRunning = false;
        
        // 保存当前位置
        if (layoutParams != null) {
            appConfig.setFloatingWindowPosition(layoutParams.x, layoutParams.y);
        }
        
        
        // 移除悬浮窗
        if (floatingView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Exception e) {
                AppLog.e(TAG, "移除悬浮窗失败", e);
            }
        }
        
        // 注销广播接收器
        if (recordingStateReceiver != null) {
            try {
                unregisterReceiver(recordingStateReceiver);
            } catch (Exception e) {
                AppLog.e(TAG, "注销录制状态接收器失败", e);
            }
        }
        
        if (updateReceiver != null) {
            try {
                unregisterReceiver(updateReceiver);
            } catch (Exception e) {
                AppLog.e(TAG, "注销更新接收器失败", e);
            }
        }
        
        if (foregroundStateReceiver != null) {
            try {
                unregisterReceiver(foregroundStateReceiver);
            } catch (Exception e) {
                AppLog.e(TAG, "注销前台状态接收器失败", e);
            }
        }
    }
    
    /**
     * 创建悬浮窗
     */
    private void createFloatingWindow() {
        // 检查悬浮窗权限
        if (!WakeUpHelper.hasOverlayPermission(this)) {
            AppLog.e(TAG, "没有悬浮窗权限");
            stopSelf();
            return;
        }
        
        // 获取配置
        int sizeDp = appConfig.getFloatingWindowSize();
        int alpha = appConfig.getFloatingWindowAlpha();
        int savedX = appConfig.getFloatingWindowX();
        int savedY = appConfig.getFloatingWindowY();
        
        // 转换dp到px
        float density = getResources().getDisplayMetrics().density;
        int sizePx = (int) (sizeDp * density);
        
        // 创建自定义绘制的View
        floatingView = button = new com.kooo.evcam.ui.FloatingButton(this, false);
        isRecording = recordingNow;
        button.setRecording(isRecording);
        floatingView.setAlpha(alpha / 100f);
        
        // 设置布局参数
        int windowType;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            windowType = WindowManager.LayoutParams.TYPE_PHONE;
        }
        
        layoutParams = new WindowManager.LayoutParams(
                sizePx,
                sizePx,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        
        // 恢复保存的位置或使用默认位置
        if (savedX >= 0 && savedY >= 0) {
            layoutParams.x = savedX;
            layoutParams.y = savedY;
        } else {
            // 默认位置：右侧中间
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            layoutParams.x = metrics.widthPixels - sizePx - 20;
            layoutParams.y = metrics.heightPixels / 2 - sizePx / 2;
        }
        
        // 设置触摸事件
        floatingView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = layoutParams.x;
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        isDragging = false;
                        return true;
                        
                    case MotionEvent.ACTION_MOVE:
                        int deltaX = (int) (event.getRawX() - initialTouchX);
                        int deltaY = (int) (event.getRawY() - initialTouchY);
                        
                        // 判断是否为拖动
                        if (Math.abs(deltaX) > CLICK_THRESHOLD || Math.abs(deltaY) > CLICK_THRESHOLD) {
                            isDragging = true;
                        }
                        
                        if (isDragging) {
                            // 获取屏幕尺寸
                            DisplayMetrics metrics = getResources().getDisplayMetrics();
                            int screenWidth = metrics.widthPixels;
                            int screenHeight = metrics.heightPixels;
                            int viewSize = layoutParams.width;
                            
                            // 计算新位置
                            int newX = initialX + deltaX;
                            int newY = initialY + deltaY;
                            
                            // 边界限制：确保悬浮窗不会超出屏幕
                            newX = Math.max(0, Math.min(newX, screenWidth - viewSize));
                            newY = Math.max(0, Math.min(newY, screenHeight - viewSize));
                            
                            layoutParams.x = newX;
                            layoutParams.y = newY;
                            windowManager.updateViewLayout(floatingView, layoutParams);
                        }
                        return true;
                        
                    case MotionEvent.ACTION_UP:
                        if (!isDragging) {
                            // 点击事件：打开应用
                            openApp();
                        } else {
                            // 拖动结束：保存位置
                            appConfig.setFloatingWindowPosition(layoutParams.x, layoutParams.y);
                        }
                        return true;
                }
                return false;
            }
        });
        
        // 添加到窗口
        try {
            windowManager.addView(floatingView, layoutParams);
            isFloatingWindowVisible = true;
            if (appInFront) hideFloatingWindow();
            AppLog.d(TAG, "悬浮窗创建成功，大小: " + sizePx + "px, 透明度: " + alpha + "%");
        } catch (Exception e) {
            AppLog.e(TAG, "添加悬浮窗失败", e);
            stopSelf();
        }
    }
    
    /**
     * 注册录制状态广播接收器
     */
    private void registerRecordingStateReceiver() {
        recordingStateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (ACTION_RECORDING_STATE_CHANGED.equals(intent.getAction())) {
                    boolean recording = intent.getBooleanExtra(EXTRA_IS_RECORDING, false);
                    updateRecordingState(recording);
                }
            }
        };
        
        IntentFilter filter = new IntentFilter(ACTION_RECORDING_STATE_CHANGED);
        androidx.core.content.ContextCompat.registerReceiver(this, recordingStateReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13): internal only, also before Android 13
    }
    
    /**
     * 注册更新悬浮窗广播接收器
     */
    private void registerUpdateReceiver() {
        updateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (ACTION_UPDATE_FLOATING_WINDOW.equals(intent.getAction())) {
                    // 重新创建悬浮窗以应用新设置
                    updateFloatingWindow();
                }
            }
        };
        
        IntentFilter filter = new IntentFilter(ACTION_UPDATE_FLOATING_WINDOW);
        androidx.core.content.ContextCompat.registerReceiver(this, updateReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13): internal only, also before Android 13
    }
    
    /**
     * 注册前台状态广播接收器
     */
    private void registerForegroundStateReceiver() {
        foregroundStateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (ACTION_APP_FOREGROUND_STATE.equals(intent.getAction())) {
                    boolean isForeground = intent.getBooleanExtra(EXTRA_IS_FOREGROUND, false);
                    if (isForeground) {
                        hideFloatingWindow();
                    } else {
                        showFloatingWindow();
                    }
                }
            }
        };
        
        IntentFilter filter = new IntentFilter(ACTION_APP_FOREGROUND_STATE);
        androidx.core.content.ContextCompat.registerReceiver(this, foregroundStateReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);  // AutoCam (#13): internal only, also before Android 13
    }
    
    /**
     * 隐藏悬浮窗
     */
    private void hideFloatingWindow() {
        if (floatingView != null && isFloatingWindowVisible) {
            floatingView.setVisibility(View.GONE);
            isFloatingWindowVisible = false;
            AppLog.d(TAG, "悬浮窗已隐藏（应用在前台）");
        }
    }
    
    /**
     * 显示悬浮窗
     */
    private void showFloatingWindow() {
        if (floatingView != null && !isFloatingWindowVisible) {
            floatingView.setVisibility(View.VISIBLE);
            isFloatingWindowVisible = true;
            AppLog.d(TAG, "悬浮窗已显示（应用在后台）");
        }
    }
    
    /**
     * 更新录制状态
     */
    private void updateRecordingState(boolean recording) {
        if (isRecording == recording) {
            return;
        }
        
        isRecording = recording;
        AppLog.d(TAG, "录制状态更新: " + (recording ? "录制中" : "未录制"));
        
        
        // 刷新视图
        if (button != null) button.setRecording(recording);
    }
    
    /**
     * 更新悬浮窗（应用新设置）
     */
    private void updateFloatingWindow() {
        if (floatingView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Exception e) {
                AppLog.e(TAG, "移除旧悬浮窗失败", e);
            }
        }
        
        createFloatingWindow();
    }
    
    /**
     * 打开应用
     * 使用 startActivity 将应用带回前台
     * FLAG_ACTIVITY_REORDER_TO_FRONT 会将现有 Activity 移到栈顶
     * FLAG_ACTIVITY_SINGLE_TOP 确保不会创建新实例
     * 
     * 注意：不再使用 moveTaskToFront + startActivity 双保险模式，
     * 因为会导致 onResume 被调用两次，引发摄像头资源冲突
     */
    private void openApp() {
        AppLog.d(TAG, "点击悬浮窗，打开应用");
        
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK 
                | Intent.FLAG_ACTIVITY_SINGLE_TOP 
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(intent);
        
        AppLog.d(TAG, "已发送 startActivity");
    }
    
    
    /**
     * 启动悬浮窗服务
     */
    public static void start(Context context) {
        if (!WakeUpHelper.hasOverlayPermission(context)) {
            AppLog.w(TAG, "没有悬浮窗权限，无法启动服务");
            return;
        }
        
        Intent intent = new Intent(context, FloatingWindowService.class);
        context.startService(intent);
    }
    
    /**
     * 停止悬浮窗服务
     */
    public static void stop(Context context) {
        Intent intent = new Intent(context, FloatingWindowService.class);
        context.stopService(intent);
    }
    
    /**
     * 检查悬浮窗服务是否正在运行
     */
    public static boolean isRunning() {
        return isServiceRunning;
    }
    
    /**
     * 发送录制状态变化广播
     */
    public static void sendRecordingStateChanged(Context context, boolean isRecording) {
        if (isRecording && !recordingNow) recordingSince = System.currentTimeMillis();
        recordingNow = isRecording;
        Intent intent = new Intent(ACTION_RECORDING_STATE_CHANGED);
        intent.setPackage(context.getPackageName());
        intent.putExtra(EXTRA_IS_RECORDING, isRecording);
        context.sendBroadcast(intent);
        // EVCam Car: the red dot in the head unit's top bar follows the same state
        com.kooo.evcam.drive.RecordingIndicator.update(context, isRecording);
    }
    
    /**
     * 发送更新悬浮窗广播
     */
    public static void sendUpdateFloatingWindow(Context context) {
        Intent intent = new Intent(ACTION_UPDATE_FLOATING_WINDOW);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }
    
    /**
     * 发送应用前台状态广播
     */
    public static void sendAppForegroundState(Context context, boolean isForeground) {
        appInFront = isForeground;
        Intent intent = new Intent(ACTION_APP_FOREGROUND_STATE);
        intent.setPackage(context.getPackageName());
        intent.putExtra(EXTRA_IS_FOREGROUND, isForeground);
        context.sendBroadcast(intent);
    }
}
