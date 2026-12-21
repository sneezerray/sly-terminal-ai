package com.termux.app.sly;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import com.termux.R;

/** Progress, completion and APK-build notifications for SLY. */
public class SlyNotifier {
    public static final String CHANNEL_PROGRESS = "sly_progress";
    public static final String CHANNEL_ALERTS = "sly_alerts";
    private static final int ID_PROGRESS = 4101;
    private static final int ID_ALERT = 4102;
    private static final int ID_APK = 4103;

    private final Context context;
    private final NotificationManager manager;

    public SlyNotifier(Context context) {
        this.context = context.getApplicationContext();
        this.manager = (NotificationManager) this.context.getSystemService(Context.NOTIFICATION_SERVICE);
        createChannels();
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel progress = new NotificationChannel(CHANNEL_PROGRESS,
                "SLY install & update progress", NotificationManager.IMPORTANCE_LOW);
            progress.setDescription("Live OpenCode install and update progress");
            manager.createNotificationChannel(progress);
            NotificationChannel alerts = new NotificationChannel(CHANNEL_ALERTS,
                "SLY alerts", NotificationManager.IMPORTANCE_DEFAULT);
            alerts.setDescription("Completion, updates and APK build results");
            manager.createNotificationChannel(alerts);
        }
    }

    private PendingIntent openAppIntent() {
        Intent i = new Intent(context, SlyMainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 0, i, flags);
    }

    private NotificationCompat.Builder base(String channel) {
        return new NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentIntent(openAppIntent())
            .setColor(0xFF0D9488)
            .setAutoCancel(false);
    }

    public void showProgress(int percent, String title, String text) {
        if (manager == null) return;
        Notification n = base(CHANNEL_PROGRESS)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setProgress(100, Math.max(0, Math.min(100, percent)), false)
            .build();
        manager.notify(ID_PROGRESS, n);
    }

    public void progressDone(String title, String text) {
        if (manager == null) return;
        manager.cancel(ID_PROGRESS);
        Notification n = base(CHANNEL_ALERTS)
            .setContentTitle(title).setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true).build();
        manager.notify(ID_ALERT, n);
    }

    public void alert(String title, String text) {
        if (manager == null) return;
        Notification n = base(CHANNEL_ALERTS)
            .setContentTitle(title).setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true).build();
        manager.notify(ID_ALERT, n);
    }

    public void apkBuild(boolean success, String detail) {
        if (manager == null) return;
        Notification n = base(CHANNEL_ALERTS)
            .setContentTitle(success ? "APK build finished" : "APK build failed")
            .setContentText(detail == null ? "" : detail)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true).build();
        manager.notify(ID_APK, n);
    }

    public void cancelProgress() { if (manager != null) manager.cancel(ID_PROGRESS); }
}
