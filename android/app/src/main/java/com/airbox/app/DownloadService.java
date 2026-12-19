package com.airbox.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Télécharge un système en arrière-plan. Continue même si l'appli est fermée,
 * et reprend là où il s'était arrêté (ex. 51 %) après une coupure.
 */
public class DownloadService extends Service {
    private static final String ACTION_START = "com.airbox.app.DL_START";
    private static final String ACTION_CANCEL = "com.airbox.app.DL_CANCEL";
    private static final String CHANNEL = "airbox_dl";
    private static final int NOTIF_ID = 2;

    // État lu par l'écran d'accueil.
    public static volatile boolean running;
    public static volatile String osName = "";
    public static volatile long done, total;
    public static volatile String error;

    private static final AtomicBoolean cancel = new AtomicBoolean(false);
    private PowerManager.WakeLock wakeLock;
    private long lastNotif;

    public static File partFile(Context c) {
        return new File(AirBox.vmDir(c), "download.part");
    }

    /** Un téléchargement est-il en attente (commencé mais pas fini) ? */
    public static boolean pending(Context c) {
        return AirBox.prefs(c).getInt("dl_index", -1) >= 0;
    }

    public static int percent() {
        return total > 0 ? (int) (done * 100 / total) : -1;
    }

    /** Lance un nouveau téléchargement (efface celui d'un autre système). */
    public static void start(Context c, int index) {
        SharedPreferences p = AirBox.prefs(c);
        if (p.getInt("dl_index", -1) != index) {
            partFile(c).delete();
            p.edit().putInt("dl_index", index).remove("dl_url").remove("dl_total").apply();
        }
        resume(c);
    }

    /** Reprend le téléchargement en attente. */
    public static void resume(Context c) {
        Intent i = new Intent(c, DownloadService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void cancel(Context c) {
        cancel.set(true);
        c.startService(new Intent(c, DownloadService.class).setAction(ACTION_CANCEL));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_CANCEL.equals(action)) {
            if (!running) {
                clear(this);
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        int index = AirBox.prefs(this).getInt("dl_index", -1);
        if (index < 0 || index >= Catalog.ALL.size()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Catalog.Os os = Catalog.ALL.get(index);
        osName = os.name;
        startForeground(notif("Téléchargement de " + os.name, "Connexion…", 0, true));
        if (!running) {
            running = true;
            error = null;
            cancel.set(false);
            PowerManager pm = getSystemService(PowerManager.class);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "airbox:dl");
            wakeLock.acquire(6 * 60 * 60 * 1000L);
            new Thread(() -> work(os), "airbox-dl").start();
        }
        return START_STICKY;    // relancé par Android s'il est tué : il reprendra
    }

    private void work(Catalog.Os os) {
        SharedPreferences p = AirBox.prefs(this);
        File part = partFile(this);
        done = part.exists() ? part.length() : 0;
        total = p.getLong("dl_total", -1);
        int tries = 0;
        while (true) {
            try {
                String url = p.getString("dl_url", null);
                if (url == null) {
                    url = Catalog.resolve(os);
                    p.edit().putString("dl_url", url).apply();
                }
                final String u = url;
                Catalog.downloadResumable(u, part, cancel, (d, t) -> {
                    done = d;
                    if (t > 0 && t != total) {
                        total = t;
                        p.edit().putLong("dl_total", t).apply();
                    }
                    progressNotif(os);
                });
                updateNotif("Préparation de " + os.name, "Presque fini…", -1);
                File iso = new File(AirBox.vmDir(this), "cdrom.iso");
                Catalog.finish(Catalog.isZip(os, u), part, iso);
                p.edit().putString("iso", iso.getAbsolutePath())
                        .putString("dl_done_name", os.name)
                        .remove("dl_index").remove("dl_url").remove("dl_total").apply();
                end(os.name + " est prêt", "Ouvre AIR Box et appuie sur Démarrer.");
                return;
            } catch (Exception e) {
                if (cancel.get()) {
                    clear(this);
                    end(null, null);
                    return;
                }
                if (++tries >= 5) {
                    error = e.getMessage();
                    end("Téléchargement en pause", osName + " : " + error
                            + ". Il reprendra à l'ouverture d'AIR Box.");
                    return;
                }
                updateNotif("Téléchargement de " + os.name, "Connexion perdue, nouvel essai…", percent());
                try {
                    Thread.sleep(3000L * tries);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    private static void clear(Context c) {
        partFile(c).delete();
        AirBox.prefs(c).edit().remove("dl_index").remove("dl_url").remove("dl_total").apply();
        done = 0;
        total = 0;
    }

    private void end(String title, String text) {
        running = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        if (title != null) {
            getSystemService(NotificationManager.class).notify(NOTIF_ID + 1, notif(title, text, -1, false));
        }
        stopSelf();
    }

    private void progressNotif(Catalog.Os os) {
        long now = System.currentTimeMillis();
        if (now - lastNotif < 1000) return;
        lastNotif = now;
        String txt = total > 0
                ? AirBox.size(done) + " / " + AirBox.size(total) + "  (" + percent() + " %)"
                : AirBox.size(done);
        updateNotif("Téléchargement de " + os.name, txt, percent());
    }

    private void updateNotif(String title, String text, int pct) {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, notif(title, text, pct, true));
    }

    private Notification notif(String title, String text, int pct, boolean ongoing) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Téléchargements", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        int f = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        b.setContentTitle(title).setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), f));
        if (ongoing) {
            b.setProgress(100, Math.max(pct, 0), pct < 0);
            b.addAction(new Notification.Action.Builder(null, "Annuler",
                    PendingIntent.getService(this, 3, new Intent(this, DownloadService.class).setAction(ACTION_CANCEL), f)).build());
        }
        return b.build();
    }

    private void startForeground(Notification n) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
