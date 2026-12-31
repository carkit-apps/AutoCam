package com.kooo.evcam;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;

import com.kooo.evcam.storage.SegmentNames;
import com.kooo.evcam.storage.StorageRules;
import com.kooo.evcam.storage.TransferRules;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 文件传输管理器
 * 负责将临时目录中的视频文件异步传输到目标存储（如U盘）
 *
 * Recording with "write through the car first" writes each segment to the app's temporary folder on the car, and a
 * finished segment is copied here to its drive (the USB stick), checked, and only then deleted from the car.
 *
 * AutoCam:
 * - Event-driven: work is done when a segment is queued, when a retry is due, at the start and when a stick mounts;
 *   no polling (upstream checked the queue every 500 ms all the time).
 * - A segment is never deleted for its age (upstream deleted any temporary file older than an hour, which lost every
 *   segment recorded while the stick was out). Segments whose copy failed stay on the car and are queued again at the
 *   next start and whenever a stick mounts ({@link #onStorageMounted}).
 * - A segment still being written is not copied; the source is deleted only if the copy has its size and the source
 *   did not change meanwhile.
 * - A copy never overwrites a recording already on the drive (a "-2" name instead) and keeps the original time.
 * The rules are in {@link TransferRules} (desk-tested).
 */
public class FileTransferManager {
    private static final String TAG = "FileTransferManager";

    // 临时目录名称（在内部存储的应用缓存目录下）
    public static final String TEMP_VIDEO_DIR = "temp_video";

    private static class TransferTask {
        final File sourceFile;
        final File targetDir;
        final String name;
        final TransferCallback callback;
        int retryCount;

        TransferTask(File source, File targetDir, String name, TransferCallback callback) {
            this.sourceFile = source;
            this.targetDir = targetDir;
            this.name = name;
            this.callback = callback;
        }
    }

    public interface TransferCallback {
        void onTransferComplete(File sourceFile, File targetFile);
        void onTransferFailed(File sourceFile, File targetFile, String error);
    }

    private static FileTransferManager instance;

    private final Context context;
    private final ConcurrentLinkedQueue<TransferTask> transferQueue = new ConcurrentLinkedQueue<>();
    private final Set<String> queuedNames = java.util.Collections.synchronizedSet(new HashSet<>());
    private HandlerThread transferThread;
    private volatile Handler transferHandler;
    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private final AtomicBoolean isProcessing = new AtomicBoolean(false);

    private static final int MAX_RETRY_COUNT = 5;
    private static final long RETRY_DELAY_MS = 3000;
    private static final long STARTUP_REQUEUE_DELAY_MS = 20_000;     // after the start: earlier segments again
    private static final long MOUNT_REQUEUE_DELAY_MS = 3_000;        // a stick mounted: let it settle

    private long totalTransferred = 0;
    private long totalFailed = 0;
    private long totalBytesTransferred = 0;

    private FileTransferManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized FileTransferManager getInstance(Context context) {
        if (instance == null) {
            instance = new FileTransferManager(context);
        }
        return instance;
    }

    /** 启动传输服务 */
    public synchronized void start() {
        if (isRunning.getAndSet(true)) {
            return;
        }
        transferThread = new HandlerThread("FileTransfer");
        transferThread.start();
        transferHandler = new Handler(transferThread.getLooper());
        // segments left on the car by an earlier run (stick out, app ended): queue them again
        transferHandler.postDelayed(() -> requeuePending("start"), STARTUP_REQUEUE_DELAY_MS);
        transferHandler.post(this::processQueue);
        AppLog.d(TAG, "File transfer service started");
    }

    /** 停止传输服务 */
    public synchronized void stop() {
        if (!isRunning.getAndSet(false)) {
            return;
        }
        Handler h = transferHandler;
        transferHandler = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        if (transferThread != null) {
            transferThread.quitSafely();
            try {
                transferThread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            transferThread = null;
        }
        AppLog.d(TAG, "File transfer service stopped. Stats: transferred=" + totalTransferred
                + ", failed=" + totalFailed + ", bytes=" + formatSize(totalBytesTransferred));
    }

    /**
     * A stick was mounted: segments that could not be copied before are queued again, to the drive recordings go to
     * now. Safe to call often.
     */
    public void onStorageMounted() {
        com.kooo.evcam.storage.StorageGuard.forgetStickVerdict();
        if (!isRunning.get()) start();
        Handler h = transferHandler;
        if (h != null) h.postDelayed(() -> requeuePending("a drive was mounted"), MOUNT_REQUEUE_DELAY_MS);
    }

    /**
     * 添加传输任务
     * @param sourceFile 源文件（临时目录中）
     * @param targetFile 目标文件（最终位置）；if a file of that name is already there, the copy gets a "-2" name
     */
    public void addTransferTask(File sourceFile, File targetFile, TransferCallback callback) {
        if (sourceFile == null || !sourceFile.exists()) {
            AppLog.w(TAG, "Source file does not exist: " + (sourceFile != null ? sourceFile.getName() : "null"));
            if (callback != null) callback.onTransferFailed(sourceFile, targetFile, "Source file not found");
            return;
        }
        if (!queuedNames.add(sourceFile.getName())) {
            AppLog.d(TAG, "Already queued: " + sourceFile.getName());
            return;
        }
        transferQueue.offer(new TransferTask(sourceFile, targetFile.getParentFile(), targetFile.getName(), callback));
        AppLog.d(TAG, "Added transfer task: " + sourceFile.getName());
        if (!isRunning.get()) start();
        Handler h = transferHandler;
        if (h != null) h.post(this::processQueue);
    }

    public File getTempVideoDir() {
        File tempDir = new File(context.getCacheDir(), TEMP_VIDEO_DIR);
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            AppLog.e(TAG, "Failed to create the temporary video folder");
            return null;
        }
        return tempDir;
    }

    public int getPendingFileCount() {
        File tempDir = getTempVideoDir();
        File[] files = tempDir != null ? tempDir.listFiles() : null;
        return files != null ? files.length : 0;
    }

    public long getTempDirSize() {
        File tempDir = getTempVideoDir();
        File[] files = tempDir != null ? tempDir.listFiles() : null;
        long size = 0;
        if (files != null) for (File f : files) size += f.length();
        return size;
    }

    /** Removes only the empty leftovers; segments not yet on their drive are kept (AutoCam). */
    public void clearTempDir() {
        File tempDir = getTempVideoDir();
        File[] files = tempDir != null ? tempDir.listFiles() : null;
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File f : files) {
            if (TransferRules.mayDelete(new StorageRules.FileInfo(f.getName(), f.length(), f.lastModified()), now)) {
                f.delete();
            }
        }
    }

    public int getQueueSize() {
        return transferQueue.size();
    }

    public String getStats() {
        return String.format(java.util.Locale.ROOT, "Transferred: %d files (%s), Failed: %d, Queue: %d, Temp: %d",
                totalTransferred, formatSize(totalBytesTransferred), totalFailed, getQueueSize(), getPendingFileCount());
    }

    // ===== 私有方法 =====

    /** Queues every settled segment in the temporary folder that is not queued yet; removes empty leftovers. */
    private void requeuePending(String why) {
        File tempDir = getTempVideoDir();
        File[] files = tempDir != null ? tempDir.listFiles() : null;
        if (files == null || files.length == 0) return;
        long now = System.currentTimeMillis();
        List<StorageRules.FileInfo> infos = new ArrayList<>();
        for (File f : files) {
            // AutoCam 1.2.0: one that was cut off is rescued first (VideoRescue)
            if (com.kooo.evcam.storage.VideoJournal.isPending(f.getName())) continue;
            StorageRules.FileInfo i = new StorageRules.FileInfo(f.getName(), f.length(), f.lastModified());
            if (TransferRules.mayDelete(i, now)) {
                if (f.delete()) AppLog.d(TAG, "Removed an empty leftover: " + f.getName());
                continue;
            }
            infos.add(i);
        }
        List<StorageRules.FileInfo> again;
        synchronized (queuedNames) {
            again = TransferRules.toRequeue(infos, new HashSet<>(queuedNames), now);
        }
        if (again.isEmpty()) return;
        File targetDir = StorageHelper.getFinalVideoDir(context);
        AppLog.i(TAG, "Queuing " + again.size() + " segment(s) not yet on their drive again (" + why + ")");
        for (StorageRules.FileInfo i : again) {
            addTransferTask(new File(tempDir, i.name), new File(targetDir, i.name), null);
        }
    }

    private void processQueue() {
        if (!isRunning.get() || isProcessing.getAndSet(true)) {
            return;
        }
        try {
            TransferTask task;
            while ((task = transferQueue.poll()) != null) {
                if (!isRunning.get()) {
                    transferQueue.offer(task);
                    break;
                }
                processTask(task);
            }
        } finally {
            isProcessing.set(false);
        }
    }

    private void finish(TransferTask task) {
        queuedNames.remove(task.sourceFile.getName());
    }

    private void processTask(TransferTask task) {
        File src = task.sourceFile;
        if (!src.exists()) {
            AppLog.w(TAG, "Source file no longer exists: " + src.getName());
            finish(task);
            if (task.callback != null) task.callback.onTransferFailed(src, new File(task.targetDir, task.name), "Source file not found");
            return;
        }
        long now = System.currentTimeMillis();
        long sizeBefore = src.length();
        long modBefore = src.lastModified();
        if (!TransferRules.isSettled(modBefore, now)) {
            // still being written (a quick new recording reused the folder): later, not now
            Handler h = transferHandler;
            if (h != null) {
                h.postDelayed(() -> {
                    transferQueue.offer(task);
                    processQueue();
                }, TransferRules.SETTLE_MS);
            }
            return;
        }
        if (sizeBefore < TransferRules.EMPTY_BYTES) {
            AppLog.w(TAG, "Empty segment, removed: " + src.getName() + " (" + sizeBefore + " bytes)");
            src.delete();
            finish(task);
            if (task.callback != null) task.callback.onTransferFailed(src, new File(task.targetDir, task.name), "Source file empty");
            totalFailed++;
            return;
        }

        File targetDir = task.targetDir;
        if (targetDir != null && !targetDir.exists() && !targetDir.mkdirs()) {
            handleTransferFailure(task, "Cannot create target directory");
            return;
        }
        if (targetDir == null || !targetDir.canWrite()) {
            handleTransferFailure(task, "Target directory not writable");
            return;
        }

        File target = SegmentNames.uniqueTarget(targetDir, task.name);
        if (!target.getName().equals(task.name)) {
            AppLog.w(TAG, "A recording named " + task.name + " is already there: copying as " + target.getName());
        }
        AppLog.d(TAG, "Copying " + src.getName() + " (" + formatSize(sizeBefore) + ")");

        if (copyFile(src, target)) {
            long targetSize = target.length();
            if (TransferRules.mayDeleteSourceAfterCopy(sizeBefore, modBefore, src.length(), src.lastModified(), targetSize)) {
                target.setLastModified(modBefore);   // the recording's own time, for the playback list and the loop
                if (!src.delete()) {
                    AppLog.w(TAG, "Copied, but the car's copy could not be deleted: " + src.getName());
                }
                totalTransferred++;
                totalBytesTransferred += targetSize;
                finish(task);
                AppLog.d(TAG, "Transferred: " + src.getName() + " (" + formatSize(targetSize) + ")");
                if (task.callback != null) task.callback.onTransferComplete(src, target);
            } else {
                // the source changed while copying, or the copy is short: keep the source, drop the copy, try later
                target.delete();
                handleTransferFailure(task, "Source changed or copy incomplete");
            }
        } else {
            if (target.exists()) target.delete();
            handleTransferFailure(task, "Copy failed");
        }
    }

    private void handleTransferFailure(TransferTask task, String error) {
        task.retryCount++;
        if (task.retryCount < MAX_RETRY_COUNT) {
            AppLog.w(TAG, "Transfer failed, will retry (" + task.retryCount + "/" + MAX_RETRY_COUNT + "): "
                    + task.sourceFile.getName() + " - " + error);
            Handler h = transferHandler;
            if (h != null) {
                h.postDelayed(() -> {
                    transferQueue.offer(task);
                    processQueue();
                }, RETRY_DELAY_MS);
            }
        } else {
            // given up for now; the segment stays on the car and is queued again at the next start or stick mount
            AppLog.e(TAG, "Transfer failed after " + MAX_RETRY_COUNT + " tries, kept on the car until the next stick mount: "
                    + task.sourceFile.getName() + " - " + error);
            totalFailed++;
            finish(task);
            if (task.callback != null) task.callback.onTransferFailed(task.sourceFile, new File(task.targetDir, task.name), error);
        }
    }

    /** Copies and syncs; true only if the copy has the source's size. */
    private boolean copyFile(File source, File target) {
        long size = source.length();
        try (FileInputStream fis = new FileInputStream(source); FileOutputStream fos = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, read);
            }
            fos.flush();
            fos.getFD().sync();
        } catch (IOException e) {
            AppLog.e(TAG, "Error copying " + source.getName() + ": " + e.getMessage());
            if (target.exists()) target.delete();
            return false;
        }
        if (target.length() != size) {
            AppLog.w(TAG, "Size mismatch after copy: source=" + size + ", target=" + target.length());
            target.delete();
            return false;
        }
        return true;
    }

    private String formatSize(long bytes) {
        return StorageHelper.formatSize(bytes);
    }
}
