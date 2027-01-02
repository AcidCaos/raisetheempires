package com.rte.shell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import com.rte.server.Main;

/**
 * Keeps the game server reachable while this phone hosts a multiplayer game: a foreground service with a
 * "Hosting on 192.168.x.x:port" notification (and a Stop button), a Wi-Fi lock and a CPU wake lock, so other players
 * keep their game when this phone's screen goes off or the app is in the background.
 */
public final class HostService extends Service {
    private static final String CHANNEL = "hosting";
    private static final String ACTION_STOP = "com.rte.shell.STOP_HOSTING";
    private static final int NOTIFICATION_ID = 5005;

    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock wakeLock;
    /** Called when hosting is switched off from the notification (the app updates its screens). */
    static volatile Runnable onStoppedFromNotification;

    public static void start(Context c, String address) {
        Intent i = new Intent(c, HostService.class).putExtra("address", address);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, HostService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            new Thread(() -> {
                try {
                    if (Main.server() != null) Main.server().setHosting(false);
                } catch (Exception e) {
                    Log.w("EmpiresApp", "stop hosting", e);
                }
                Lan.stopAnnouncing(this);
                Runnable r = onStoppedFromNotification;
                if (r != null) r.run();
            }, "rte-host-stop").start();
            stopSelf();
            return START_NOT_STICKY;
        }
        String address = intent != null ? intent.getStringExtra("address") : null;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Multiplayer hosting", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shown while other players can join your game");
            nm.createNotificationChannel(ch);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                getPackageManager().getLaunchIntentForPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, HostService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(getApplicationInfo().icon)
                .setContentTitle("Hosting a multiplayer game")
                .setContentText(address != null ? "Players join at " + address : "Other players can join your game")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop hosting", stop).build());
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
        acquireLocks();
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private void acquireLocks() {
        if (wifiLock == null) {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "rte:hosting");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        }
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rte:hosting");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
    }

    @Override
    public void onDestroy() {
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
