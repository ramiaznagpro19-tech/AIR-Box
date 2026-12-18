package com.airbox.app;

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
import android.os.PowerManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/** Fait tourner la machine virtuelle en arrière-plan. */
public class VmService extends Service {
    public static final String ACTION_START = "com.airbox.app.START";
    public static final String ACTION_STOP = "com.airbox.app.STOP";
    private static final String CHANNEL = "airbox_vm";

    private static volatile Process process;
    private PowerManager.WakeLock wakeLock;

    public static boolean isRunning() {
        Process p = process;
        if (p == null) return false;
        try {
            p.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    public static void start(Context c) {
        Intent i = new Intent(c, VmService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void stop(Context c) {
        c.startService(new Intent(c, VmService.class).setAction(ACTION_STOP));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            killVm();
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground();
        if (!isRunning()) launch();
        return START_NOT_STICKY;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, AirBox.NAME, NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, DisplayActivity.class), piFlags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, VmService.class).setAction(ACTION_STOP), piFlags);
        Notification n = b.setContentTitle(AirBox.NAME)
                .setContentText("Machine virtuelle en marche")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Arrêter", stop).build())
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }

    private void launch() {
        try {
            AirBox.installFirmware(this);
            List<String> args = AirBox.buildArgs(this);
            ProcessBuilder pb = new ProcessBuilder(args);
            Map<String, String> env = pb.environment();
            env.put("LD_LIBRARY_PATH", getApplicationInfo().nativeLibraryDir);
            env.put("TMPDIR", getCacheDir().getAbsolutePath());
            env.put("HOME", getFilesDir().getAbsolutePath());
            pb.directory(AirBox.vmDir(this));
            pb.redirectErrorStream(true);
            File log = AirBox.logFile(this);
            try (OutputStream o = new FileOutputStream(log)) {
                o.write(("$ " + String.join(" ", args) + "\n\n").getBytes());
            }
            process = pb.start();
            final Process p = process;
            new Thread(() -> {
                try (InputStream in = p.getInputStream(); OutputStream o = new FileOutputStream(log, true)) {
                    AirBox.copy(in, o, null);
                } catch (Exception ignored) {
                }
                try {
                    int code = p.waitFor();
                    try (OutputStream o = new FileOutputStream(log, true)) {
                        o.write(("\n[" + AirBox.NAME + "] arrêt, code " + code + "\n").getBytes());
                    }
                } catch (Exception ignored) {
                }
                stopSelf();
            }, "airbox-log").start();

            PowerManager pm = getSystemService(PowerManager.class);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "airbox:vm");
            wakeLock.acquire();
        } catch (Exception e) {
            try (OutputStream o = new FileOutputStream(AirBox.logFile(this), true)) {
                o.write(("Erreur au démarrage : " + e + "\n").getBytes());
            } catch (Exception ignored) {
            }
            stopSelf();
        }
    }

    private void killVm() {
        Process p = process;
        if (p != null) p.destroy();
        process = null;
    }

    @Override
    public void onDestroy() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
