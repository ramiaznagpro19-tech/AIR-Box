package com.airbox.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Réglages de la machine virtuelle et préparation des fichiers. */
public final class AirBox {
    public static final String NAME = "AIR Box";
    public static final int VNC_WS_PORT = 5700;
    private static final String PREFS = "airbox";

    private AirBox() {}

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static File vmDir(Context c) {
        File d = new File(c.getFilesDir(), "vm");
        d.mkdirs();
        return d;
    }

    public static File biosDir(Context c) {
        return new File(c.getFilesDir(), "pc-bios");
    }

    public static File logFile(Context c) {
        return new File(c.getFilesDir(), "airbox.log");
    }

    public static File engine(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libairbox.so");
    }

    /** Copie les BIOS/ROM depuis l'APK (une fois par version). */
    public static void installFirmware(Context c) throws IOException {
        long version;
        try {
            version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (Exception e) {
            version = 0;
        }
        SharedPreferences p = prefs(c);
        File dir = biosDir(c);
        if (p.getLong("fw_version", -1) == version && dir.isDirectory()) return;
        copyAssetDir(c.getAssets(), "pc-bios", dir);
        new File(c.getFilesDir(), "usr/tmp").mkdirs();
        p.edit().putLong("fw_version", version).apply();
    }

    private static void copyAssetDir(AssetManager am, String path, File dest) throws IOException {
        String[] list = am.list(path);
        if (list == null || list.length == 0) {
            dest.getParentFile().mkdirs();
            try (InputStream in = am.open(path); OutputStream out = new FileOutputStream(dest)) {
                copy(in, out, null);
            }
            return;
        }
        dest.mkdirs();
        for (String n : list) copyAssetDir(am, path + "/" + n, new File(dest, n));
    }

    public interface Progress { void on(long bytes); }

    public static void copy(InputStream in, OutputStream out, Progress p) throws IOException {
        byte[] buf = new byte[1 << 20];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            total += n;
            if (p != null) p.on(total);
        }
    }

    /** Taille lisible : « 750 Mo » ou « 18,6 Go ». */
    public static String size(long bytes) {
        double mo = bytes / (1024.0 * 1024.0);
        if (mo < 1024) return Math.round(mo) + " Mo";
        return String.format(java.util.Locale.FRANCE, "%.1f Go", mo / 1024.0).replace(",0 Go", " Go");
    }

    /** Mémoire lisible depuis des Mo : 512 → « 512 Mo », 3072 → « 3 Go ». */
    public static String sizeMb(long mb) {
        return size(mb * 1024L * 1024L);
    }

    /** Ligne de commande du moteur. */
    public static List<String> buildArgs(Context c) {
        SharedPreferences p = prefs(c);
        List<String> a = new ArrayList<>();
        a.add(engine(c).getAbsolutePath());
        a.add("-name"); a.add(NAME);
        a.add("-L"); a.add(biosDir(c).getAbsolutePath());
        a.add("-machine"); a.add(p.getString("machine", "pc"));
        a.add("-accel"); a.add("tcg,thread=multi");
        String cpu = p.getString("cpu", "max");
        if (!cpu.isEmpty()) { a.add("-cpu"); a.add(cpu); }
        a.add("-m"); a.add(String.valueOf(p.getInt("ram", 1024)));
        a.add("-smp"); a.add(String.valueOf(p.getInt("cpus", 2)));
        a.add("-vga"); a.add("std");
        a.add("-vnc"); a.add("127.0.0.1:0,websocket=127.0.0.1:" + VNC_WS_PORT);
        a.add("-usb");
        a.add("-device"); a.add("usb-tablet");
        if (p.getBoolean("net", true)) {
            a.add("-netdev"); a.add("user,id=n0");
            a.add("-device"); a.add(p.getString("nic", "e1000") + ",netdev=n0");
        }
        String iso = p.getString("iso", null);
        String disk = p.getString("disk", null);
        boolean hasIso = iso != null && new File(iso).isFile();
        boolean hasDisk = disk != null && new File(disk).isFile();
        if (hasDisk) {
            String fmt = disk.toLowerCase().endsWith(".qcow2") ? "qcow2" : "raw";
            a.add("-drive"); a.add("file=" + disk.replace(",", ",,") + ",format=" + fmt + ",if=ide,index=0");
        }
        if (hasIso) {
            a.add("-drive"); a.add("file=" + iso.replace(",", ",,") + ",media=cdrom,if=ide,index=2");
        }
        a.add("-boot"); a.add(hasIso && p.getBoolean("boot_cd", true) ? "order=dc,menu=on" : "order=cd,menu=on");
        String extra = p.getString("extra", "").trim();
        if (!extra.isEmpty()) {
            for (String s : extra.split("\\s+")) a.add(s);
        }
        return a;
    }
}
