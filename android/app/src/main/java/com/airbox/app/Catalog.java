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

    /** Télécharge l'ISO dans dest (extrait l'ISO si le fichier est un .zip). */
    public static void download(Os os, File dest, AtomicBoolean cancel, Listener l) throws IOException {
        String url = resolve(os);
        HttpURLConnection c = open(url);
        long total = c.getContentLengthLong();
        File tmp = new File(dest.getPath() + ".part");
        try (InputStream raw = c.getInputStream()) {
            CountingStream in = new CountingStream(raw, total, cancel, l);
            boolean zip = url.toLowerCase().contains(".zip") || "application/zip".equals(c.getContentType())
                    || os.url.contains("reactos");
            if (zip) {
                try (ZipInputStream z = new ZipInputStream(in)) {
                    ZipEntry e;
                    boolean found = false;
                    while ((e = z.getNextEntry()) != null) {
                        if (!e.isDirectory() && e.getName().toLowerCase().endsWith(".iso")) {
                            try (OutputStream out = new FileOutputStream(tmp)) {
                                AirBox.copy(z, out, null);
                            }
                            found = true;
                            break;
                        }
                    }
                    if (!found) throw new IOException("pas d'ISO dans l'archive");
                }
            } else {
                try (OutputStream out = new FileOutputStream(tmp)) {
                    AirBox.copy(in, out, null);
                }
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally {
            c.disconnect();
        }
        dest.delete();
        if (!tmp.renameTo(dest)) throw new IOException("renommage impossible");
    }

    /** Compte les octets lus et permet d'annuler. */
    private static final class CountingStream extends InputStream {
        private final InputStream in;
        private final long total;
        private final AtomicBoolean cancel;
        private final Listener l;
        private long done, lastReport;

        CountingStream(InputStream in, long total, AtomicBoolean cancel, Listener l) {
            this.in = in; this.total = total; this.cancel = cancel; this.l = l;
        }

        private void count(int n) throws IOException {
            if (cancel.get()) throw new IOException("annulé");
            if (n > 0) {
                done += n;
                if (done - lastReport > 4L * 1024 * 1024) {
                    lastReport = done;
                    l.progress(done, total);
                }
            }
        }

        @Override public int read() throws IOException {
            int b = in.read();
            count(b >= 0 ? 1 : 0);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            count(n);
            return n;
        }

        @Override public void close() throws IOException { in.close(); }
    }
}
