package com.seoulhome.rental;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class MonitorService extends JobService {
    private static final int JOB = 7811;
    private JobParameters active;

    static void schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(JOB) != null) return;
        jobs.schedule(new JobInfo.Builder(JOB, new ComponentName(context, MonitorService.class))
            .setPeriodic(30 * 60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true).build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        active = params;
        CompletableFuture.allOf(Store.refresh(this), Updates.background(this))
            .whenComplete((ignored, error) -> new android.os.Handler(getMainLooper()).post(() -> {
                if (active == params) {
                    active = null;
                    jobFinished(params, error != null);
                }
            }));
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (active == params) active = null;
        return true;
    }

    static void notice(Context context, List<Notice> notices) {
        Notice first = notices.get(0);
        notify(context, "new-notices", "새 공고", 41, "서울집 · 새 공고 " + notices.size() + "건", first.title,
            new Intent(context, MainActivity.class).putExtra("openNotice", first.id));
    }

    static void update(Context context, String version) {
        notify(context, "app-updates", "앱 업데이트", 42, "서울집 " + version + " 업데이트",
            "변경사항을 보고 새 버전을 설치할 수 있습니다.", new Intent(context, MainActivity.class).putExtra("openUpdates", true));
    }

    private static void notify(Context context, String channel, String label, int id, String title, String body, Intent intent) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(channel, label, NotificationManager.IMPORTANCE_DEFAULT));
        if (!manager.areNotificationsEnabled()) return;
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification item = new Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(title).setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body))
            .setContentIntent(open).setAutoCancel(true).build();
        manager.notify(id, item);
    }
}
