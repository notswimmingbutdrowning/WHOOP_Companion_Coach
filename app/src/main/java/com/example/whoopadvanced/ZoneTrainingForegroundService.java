package com.example.whoopadvanced;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

public class ZoneTrainingForegroundService extends Service {
    static final String ACTION_START_OR_UPDATE = "com.example.whoopadvanced.START_OR_UPDATE";
    static final String ACTION_STOP = "com.example.whoopadvanced.STOP";
    static final String EXTRA_STATUS = "status";
    static final String EXTRA_BPM = "bpm";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_TEXT = "text";
    static final String EXTRA_COLOR = "color";

    private static final String TAG = "WhoopAdvanced";
    private static final String CHANNEL_ID = "zone2_trainer_service";
    private static final int NOTIFICATION_ID = 2201;

    private String status = "Monitoring";
    private String title = "WHOOP Companion Coach";
    private String text = "Monitoring";
    private int color = 0xFF40C8FF;
    private int bpm = -1;

    @Override
    public void onCreate() {
        super.onCreate();
        setupChannel();
        Log.d(TAG, "Foreground service created for BLE/audio monitoring.");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START_OR_UPDATE : intent.getAction();
        Log.d(TAG, "Foreground service onStartCommand. action=" + action
                + ", flags=" + flags + ", startId=" + startId + ".");

        if (ACTION_STOP.equals(action)) {
            Log.d(TAG, "Foreground service stopping by request.");
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent != null) {
            status = intent.getStringExtra(EXTRA_STATUS);
            if (status == null) {
                status = "Monitoring";
            }
            bpm = intent.getIntExtra(EXTRA_BPM, bpm);
            title = intent.getStringExtra(EXTRA_TITLE);
            if (title == null) {
                title = "WHOOP Companion Coach";
            }
            text = intent.getStringExtra(EXTRA_TEXT);
            if (text == null) {
                text = status;
            }
            color = intent.getIntExtra(EXTRA_COLOR, color);
        }

        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                            | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        Log.d(TAG, "Foreground service active. status=" + status + ", bpm=" + bpm + ".");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "Foreground service destroyed.");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void setupChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Zone2Trainer service",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Keeps Zone2Trainer active for BLE and audio cues.");
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String contentText = text != null ? text : (bpm > 0 ? status + " - " + bpm + " BPM" : status);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(contentText)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(pendingIntent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(color);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            builder.setCategory(Notification.CATEGORY_STATUS);
        }
        return builder.build();
    }
}
