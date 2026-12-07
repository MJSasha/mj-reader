package com.mjreader;

import android.Manifest;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.concurrent.Future;

/** Schedules Wi-Fi updates and announces only APKs that passed verification. */
public final class UpdateBackground {
    static final String CHANNEL = "app-updates";
    private static final int ID = 6644;
    private static final long HOUR = 60L * 60 * 1000;

    static void schedule(Context context, boolean enabled) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (!enabled) {
            scheduler.cancel(ID);
            dismissNotification(context);
        } else if (scheduler.getPendingJob(ID) == null) {
            scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, CheckJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresStorageNotLow(true).setPeriodic(HOUR).setPersisted(true).build());
        }
    }

    static void dismissNotification(Context context) {
        context.getSystemService(NotificationManager.class).cancel(ID);
    }

    static boolean notificationsAllowed(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static void verifyCompleted(Context context, long id) throws Exception {
        SharedPreferences prefs = AppUpdates.prefs(context);
        if (id < 0 || prefs.getLong("download", -1) != id
                || AppUpdates.downloadStatus(context, id) != DownloadManager.STATUS_SUCCESSFUL) return;
        AppUpdates.Release release = AppUpdates.pending(context);
        if (release == null || AppUpdates.compare(release.version(), AppUpdates.version(context)) <= 0) return;
        if (prefs.getLong("verified", -1) != id) {
            AppUpdates.verify(context, release);
            prefs.edit().putLong("verified", id).apply();
        }
        if (!prefs.getBoolean("automatic", true) || !prefs.getBoolean("backgroundTransfer", false)
                || release.version().equals(prefs.getString("notified", "")) || !notificationsAllowed(context)
                || (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED)) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                text(context, "Обновления MJReader", "MJReader updates"), NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, ID, UpdateActivity.offer(context, release),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(ID, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(text(context, "Обновление MJReader готово", "MJReader update ready"))
                .setContentText(text(context, "Версия %s скачана. Нажмите, чтобы установить.",
                        "Version %s downloaded. Tap to install.").replace("%s", release.version()))
                .setContentIntent(open).setAutoCancel(true).build());
        prefs.edit().putString("notified", release.version()).apply();
    }

    private static String text(Context context, String ru, String en) {
        return context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? ru : en;
    }

    public static final class CheckJob extends JobService {
        private Future<?> work;

        @Override public boolean onStartJob(JobParameters params) {
            work = AppUpdates.WORKER.submit(() -> {
                try {
                    SharedPreferences prefs = AppUpdates.prefs(this);
                    if (!prefs.getBoolean("automatic", true)) return;
                    AppUpdates.Release release = AppUpdates.check(this);
                    if (Thread.currentThread().isInterrupted() || !prefs.getBoolean("automatic", true)) return;
                    long id = prefs.getLong("download", -1);
                    int status = AppUpdates.downloadStatus(this, id);
                    if (status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING
                            || status == DownloadManager.STATUS_PAUSED) return;
                    if (release == null) { dismissNotification(this); return; }
                    if (release.sameAsset(AppUpdates.pending(this)) && status == DownloadManager.STATUS_SUCCESSFUL) {
                        try { verifyCompleted(this, id); return; }
                        catch (java.io.IOException invalidFile) { /* Replace the unverified APK below. */ }
                    }
                    if (System.currentTimeMillis() >= prefs.getLong("autoDownloadAfter", 0)) {
                        AppUpdates.download(this, release, true);
                    }
                } catch (Exception ignored) {
                    // The scheduled check can retry without interrupting reading.
                } finally {
                    if (!Thread.currentThread().isInterrupted()) jobFinished(params, false);
                }
            });
            return true;
        }

        @Override public boolean onStopJob(JobParameters params) {
            if (work != null) work.cancel(true);
            return true;
        }
    }

    public static final class DownloadComplete extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
            long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
            if (id < 0) return;
            PendingResult broadcast = goAsync();
            AppUpdates.WORKER.execute(() -> {
                try { verifyCompleted(context, id); }
                catch (Exception ignored) { /* Updates shows failed verification with an explicit retry. */ }
                finally { broadcast.finish(); }
            });
        }
    }
}
