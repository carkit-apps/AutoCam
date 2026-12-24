package com.kooo.evcam;

import android.content.Context;

import com.kooo.evcam.telegram.TelegramApiClient;
import com.kooo.evcam.telegram.TelegramBotManager;
import com.kooo.evcam.telegram.TelegramConfig;

import java.io.File;
import java.lang.ref.WeakReference;

/** Holds the Telegram connection for as long as the process lives, whether or not AutoCam's screen exists. */
public class RemoteServiceManager {
    private static final String TAG = "RemoteServiceManager";
    private static RemoteServiceManager instance;

    /** The screen's fuller answer to /status, while there is a screen. */
    public interface StatusInfoProvider { String getFullStatusInfo(); }

    private TelegramBotManager botManager;
    private TelegramApiClient apiClient;
    private volatile boolean starting;
    private final Object lock = new Object();
    private WeakReference<StatusInfoProvider> statusProvider;

    private RemoteServiceManager() { }

    public static synchronized RemoteServiceManager getInstance() {
        if (instance == null) instance = new RemoteServiceManager();
        return instance;
    }

    public void setStatusInfoProvider(StatusInfoProvider provider) { statusProvider = new WeakReference<>(provider); }

    public void clearStatusInfoProvider() { statusProvider = null; }

    public void setTelegramService(TelegramBotManager manager, TelegramApiClient client) {
        botManager = manager;
        apiClient = client;
    }

    public TelegramBotManager getTelegramBotManager() { return botManager; }

    public TelegramApiClient getTelegramApiClient() { return apiClient; }

    public boolean isTelegramRunning() { return botManager != null && botManager.isRunning(); }

    public boolean isTelegramStartingOrRunning() {
        synchronized (lock) { return isTelegramRunning() || starting; }
    }

    public void clearTelegramService() {
        if (botManager != null) botManager.stop();
        botManager = null;
        apiClient = null;
    }

    public boolean hasAnyServiceRunning() { return isTelegramRunning(); }

    public void stopAllServices() { clearTelegramService(); }

    public void startRemoteServicesFromService(Context context) {
        Context app = context.getApplicationContext();
        TelegramConfig config = new TelegramConfig(app);
        if (!config.isConfigured() || !config.isAutoStart()) return;
        synchronized (lock) {
            if (isTelegramRunning() || starting) return;
            starting = true;
        }
        try {
            TelegramApiClient client = new TelegramApiClient(config);
            TelegramBotManager manager = new TelegramBotManager(app, config, client, new TelegramBotManager.ConnectionCallback() {
                @Override public void onConnected() { AppLog.d(TAG, "Telegram: connected (started by the service)"); }
                @Override public void onDisconnected() { AppLog.d(TAG, "Telegram: disconnected (started by the service)"); }
                @Override public void onError(String error) { AppLog.e(TAG, "Telegram: " + error); }
            });
            manager.start(new ServiceCommands(app));
            setTelegramService(manager, client);
        } catch (Exception e) {
            AppLog.e(TAG, "Telegram could not be started from the service", e);
        } finally {
            synchronized (lock) { starting = false; }
        }
    }

    /** The commands while AutoCam has no screen: they start it, hidden. */
    private final class ServiceCommands implements TelegramBotManager.CommandCallback {
        private final Context app;

        ServiceCommands(Context app) { this.app = app; }

        @Override public void onRecordCommand(long chatId, int seconds) { WakeUpHelper.launchForRecordingTelegram(app, chatId, seconds); }
        @Override public void onPhotoCommand(long chatId) { WakeUpHelper.launchForPhotoTelegram(app, chatId); }
        @Override public String getStatusInfo() { return status(app); }
        @Override public String onStartRecordingCommand() {
            WakeUpHelper.launchForStartRecording(app);
            return "Starting. Send /status to check, /stop_rec to stop.";
        }
        @Override public String onStopRecordingCommand() {
            WakeUpHelper.launchForStopRecording(app);
            return "Stopping the recording.";
        }
        @Override public String onExitCommand(boolean confirmed) {
            if (!confirmed) return "Quit AutoCam? Send /confirm_exit to confirm.";
            stopAllServices();
            return "AutoCam stops listening to Telegram until the car starts again.";
        }
        @Override public String onForegroundCommand() {
            WakeUpHelper.launchForForeground(app);
            return "AutoCam never comes to the front of the car’s screen by itself.";
        }
        @Override public String onBackgroundCommand() {
            WakeUpHelper.sendBackgroundBroadcast(app);
            return "AutoCam is behind the other apps now.";
        }
    }

    private String status(Context context) {
        StatusInfoProvider p = statusProvider == null ? null : statusProvider.get();
        try {
            String full = p == null ? null : p.getFullStatusInfo();
            if (full != null) return full;
        } catch (Exception e) {
            AppLog.e(TAG, "The full status failed", e);
        }
        StringBuilder sb = new StringBuilder("AutoCam\nNot recording\n");
        boolean stick = new AppConfig(context).isUsingExternalSdCard();
        File dir = stick ? StorageHelper.getExternalSdCardRoot(context) : android.os.Environment.getExternalStorageDirectory();
        if (dir != null && dir.exists()) sb.append(stick ? "USB stick: " : "Car storage: ").append(com.kooo.evcam.ui.Words.size(StorageHelper.getAvailableSpace(dir))).append(" free");
        else if (stick) sb.append("USB stick: not there");
        return sb.toString();
    }
}
