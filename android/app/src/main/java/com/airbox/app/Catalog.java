package com.airbox.app;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Systèmes prêts à l'emploi : réglages conseillés + lien de téléchargement officiel. */
public final class Catalog {

    public static final class Os {
        public final String group, name, info;
        public final int ramMb, diskGb;
        public final String cpu, nic;
        /** Lien direct, ou page d'index si regex != null. null = ISO à fournir (Windows). */
        public final String url, regex;
        public final String sizeHint;

        Os(String group, String name, String info, int ramMb, int diskGb, String cpu, String nic,
           String url, String regex, String sizeHint) {
            this.group = group; this.name = name; this.info = info;
            this.ramMb = ramMb; this.diskGb = diskGb; this.cpu = cpu; this.nic = nic;
            this.url = url; this.regex = regex; this.sizeHint = sizeHint;
        }

        public boolean downloadable() { return url != null; }

        public String label() { return group + " · " + name; }
    }

    public static final List<Os> ALL = new ArrayList<>();

    static {
        // --- PC, gratuits : téléchargement automatique depuis le site officiel
        ALL.add(new Os("PC", "Alpine Linux", "Linux très léger, démarre vite. Idéal pour tester.",
                512, 4, "max", "e1000",
                "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/x86_64/",
                "alpine-virt-([0-9.]+)-x86_64\\.iso", "70 Mo"));
        ALL.add(new Os("PC", "Arch Linux", "Linux pour connaisseurs (installation en ligne de commande).",
                1024, 16, "max", "e1000",
                "https://geo.mirror.pkgbuild.com/iso/latest/archlinux-x86_64.iso", null, "1,4 Go"));
        ALL.add(new Os("PC", "Debian", "Linux stable et complet (installation guidée, Internet conseillé).",
                1024, 16, "max", "e1000",
                "https://cdimage.debian.org/debian-cd/current/amd64/iso-cd/",
                "debian-([0-9.]+)-amd64-netinst\\.iso", "760 Mo"));
        ALL.add(new Os("PC", "ReactOS", "Système libre qui ressemble à Windows XP (version alpha).",
                512, 4, "", "rtl8139",
                "https://sourceforge.net/projects/reactos/files/latest/download", null, "200 Mo"));
        ALL.add(new Os("PC", "FreeDOS", "DOS libre, pour les vieux jeux et logiciels DOS.",
                64, 1, "", "rtl8139",
                "https://www.ibiblio.org/pub/micro/pc-stuff/freedos/files/distributions/1.4/FD14-LiveCD.zip",
                null, "280 Mo"));

        // --- Mobile
        ALL.add(new Os("Mobile", "Android 13 Go (Bliss OS)", "Android 13 en édition légère (Go), le plus récent qui soit stable sur PC. Lent en émulation, sois patient.",
                3072, 12, "max", "e1000",
                "https://sourceforge.net/projects/blissos-x86/files/Official/BlissOS16/FOSS/Go/Bliss-Go-v16.9.7-x86_64-OFFICIAL-foss-20241011.iso/download",
                null, "1,9 Go"));
        ALL.add(new Os("Mobile", "Android 9 (Android-x86)", "Android complet. Lent en émulation, sois patient.",
                2048, 8, "max", "e1000",
                "https://sourceforge.net/projects/android-x86/files/Release%209.0/android-x86_64-9.0-r2.iso/download",
                null, "970 Mo"));

        // --- Windows : réglages prêts, l'ISO est à fournir (licence Microsoft)
        ALL.add(new Os("Windows", "Windows XP", "Réglages prêts. Choisis ton ISO Windows XP.",
                512, 10, "", "rtl8139", null, null, null));
        ALL.add(new Os("Windows", "Windows 7", "Réglages prêts. Choisis ton ISO Windows 7. Lent.",
                2048, 25, "max", "e1000", null, null, null));
        ALL.add(new Os("Windows", "Windows 10", "Réglages prêts. Choisis ton ISO. Très lent.",
                3072, 40, "max", "e1000", null, null, null));
        ALL.add(new Os("Windows", "Windows 11 (Tiny11)", "Réglages prêts (-cpu max inclus). Choisis ton ISO Tiny11. Très lent.",
                3072, 32, "max", "e1000", null, null, null));
    }

    private Catalog() {}

    // ------------------------------------------------------------------ téléchargement

    public interface Listener { void progress(long done, long total); }

    private static HttpURLConnection open(String url) throws IOException {
        for (int i = 0; i < 10; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            // SourceForge envoie directement le fichier aux outils de téléchargement.
            c.setRequestProperty("User-Agent", "Wget/1.21 (AIR Box)");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirection sans adresse");
                url = new URL(new URL(url), loc).toString();
                continue;
            }
            if (code != 200) throw new IOException("le serveur répond " + code);
            return c;
        }
        throw new IOException("trop de redirections");
    }

    /** Trouve l'adresse finale de l'ISO (version la plus récente si page d'index). */
    public static String resolve(Os os) throws IOException {
        if (os.regex == null) return os.url;
        HttpURLConnection c = open(os.url);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        Matcher m = Pattern.compile(os.regex).matcher(sb);
        String best = null, bestVer = null;
        while (m.find()) {
            if (best == null || compareVersions(m.group(1), bestVer) > 0) {
                best = m.group(0);
                bestVer = m.group(1);
            }
        }
        if (best == null) throw new IOException("fichier introuvable sur le site officiel");
        return os.url + best;
    }

    static int compareVersions(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    public static boolean isZip(Os os, String url) {
        return url.toLowerCase().contains(".zip") || os.url.contains("/reactos/");
    }

    /**
     * Télécharge (ou reprend) le fichier dans part. Si part existe déjà, demande
     * la suite au serveur (en-tête Range) : un téléchargement coupé à 51 % reprend à 51 %.
     */
    public static void downloadResumable(String url, File part, AtomicBoolean cancel, Listener l) throws IOException {
        long have = part.exists() ? part.length() : 0;
        HttpURLConnection c = null;
        for (int i = 0; i < 10; i++) {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "Wget/1.21 (AIR Box)");
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirection sans adresse");
                url = new URL(new URL(url), loc).toString();
                c = null;
                continue;
            }
            if (code == 416) {          // déjà complet
                c.disconnect();
                return;
            }
            if (code != 200 && code != 206) throw new IOException("le serveur répond " + code);
            break;
        }
        if (c == null) throw new IOException("trop de redirections");
        boolean append = c.getResponseCode() == 206;
        if (!append) have = 0;          // le serveur ne sait pas reprendre : on recommence
        long len = c.getContentLengthLong();
        long total = len > 0 ? have + len : -1;
        byte[] buf = new byte[1 << 16];
        long done = have, last = 0;
        try (InputStream in = c.getInputStream();
             OutputStream out = new FileOutputStream(part, append)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancel.get()) throw new IOException("annulé");
                out.write(buf, 0, n);
                done += n;
                if (done - last > 2L * 1024 * 1024) {
                    last = done;
                    l.progress(done, total);
                }
            }
        } finally {
            c.disconnect();
        }
        if (total > 0 && done < total) throw new IOException("connexion coupée");
        l.progress(done, total);
    }

    /** Transforme le fichier téléchargé en ISO (extraction si .zip). */
    public static void finish(boolean zip, File part, File dest) throws IOException {
        dest.delete();
        if (!zip) {
            if (!part.renameTo(dest)) throw new IOException("renommage impossible");
            return;
        }
        File tmp = new File(dest.getPath() + ".tmp");
        try (ZipInputStream z = new ZipInputStream(new java.io.FileInputStream(part))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (!e.isDirectory() && e.getName().toLowerCase().endsWith(".iso")) {
                    try (OutputStream out = new FileOutputStream(tmp)) {
                        AirBox.copy(z, out, null);
                    }
                    part.delete();
                    if (!tmp.renameTo(dest)) throw new IOException("renommage impossible");
                    return;
                }
            }
        }
        tmp.delete();
        throw new IOException("pas d'ISO dans l'archive");
    }
}
