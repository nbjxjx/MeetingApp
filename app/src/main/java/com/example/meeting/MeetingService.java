package com.example.meeting;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** 前台服务：切到其他应用时仍能继续语音通话。 */
public class MeetingService extends Service {
    private static Runnable whenReady;

    /** screen 为 true 时声明屏幕投射类型；必须在系统授权之后调用。 */
    static void start(Context context, boolean screen, Runnable then) {
        whenReady = then;
        context.startForegroundService(
                new Intent(context, MeetingService.class).putExtra("screen", screen));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("meeting", "会议进行中", NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this, "meeting");
        } else {
            builder = new Notification.Builder(this);
        }
        Notification notification = builder
                .setSmallIcon(R.drawable.ic_app)
                .setContentTitle("会议进行中")
                .setOngoing(true)
                .build();
        boolean screen = intent != null && intent.getBooleanExtra("screen", false);
        int type = 0;
        if (Build.VERSION.SDK_INT >= 30) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (screen && Build.VERSION.SDK_INT >= 29) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification, type);
        } else {
            startForeground(1, notification);
        }
        Runnable then = whenReady;
        whenReady = null;
        if (then != null) new Handler(Looper.getMainLooper()).post(then);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
