package com.airbox.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Écran d'accueil AIR Box : réglages et démarrage de la machine. */
public class MainActivity extends Activity {
    private static final int REQ_ISO = 10;
    private static final int REQ_DISK = 11;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private TextView isoLabel, diskLabel, status;
    private EditText ram, cpus, extra;
    private CheckBox net, bootCd;
    private Button startBtn;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = AirBox.prefs(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        setContentView(buildUi());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    // ------------------------------------------------------------------ UI
    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.airbox_logo);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(96));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(logo, lp);

        TextView title = text(AirBox.NAME, 28, true);
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView sub = text("Machine virtuelle PC (x86_64) sur ton téléphone", 14, false);
        sub.setGravity(Gravity.CENTER);
        sub.setTextColor(getColor(R.color.air_muted));
        root.addView(sub);

        status = text("", 14, true);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);

        // Démarrer / Arrêter / Écran
        startBtn = button("Démarrer", R.color.air_green, v -> toggleVm());
        root.addView(startBtn);
        root.addView(button("Afficher l'écran", R.color.air_blue, v -> openDisplay()));

        // Systèmes prêts à l'emploi
        LinearLayout sys = card(root, "Systèmes");
        TextView sysInfo = text("Linux, Windows, Android… : réglages automatiques et téléchargement.", 13, false);
        sysInfo.setTextColor(getColor(R.color.air_muted));
        sys.addView(sysInfo);
        sys.addView(button("Choisir un système", R.color.air_blue, v -> chooseSystem()));

        // Fichiers
        LinearLayout files = card(root, "Fichiers");
        isoLabel = text("", 13, false);
        files.addView(isoLabel);
        files.addView(button("Choisir un CD (ISO)", R.color.air_blue, v -> pick(REQ_ISO)));
        files.addView(button("Retirer le CD", R.color.air_card, v -> removeFile("iso")));
        diskLabel = text("", 13, false);
        diskLabel.setPadding(0, dp(12), 0, 0);
        files.addView(diskLabel);
        files.addView(button("Choisir un disque (img / qcow2)", R.color.air_blue, v -> pick(REQ_DISK)));
        files.addView(button("Créer un disque vide", R.color.air_blue, v -> askNewDisk()));
        files.addView(button("Supprimer le disque", R.color.air_red, v -> confirmDeleteDisk()));

        // Réglages
        LinearLayout set = card(root, "Réglages");
        ram = field(set, "Mémoire (Go)", goText(prefs.getInt("ram", 1024)), false);
        ram.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        cpus = field(set, "Processeurs", String.valueOf(prefs.getInt("cpus", 2)), true);
        net = new CheckBox(this);
        net.setText("Internet dans la machine");
        net.setTextColor(getColor(R.color.air_text));
        net.setChecked(prefs.getBoolean("net", true));
        set.addView(net);
        bootCd = new CheckBox(this);
        bootCd.setText("Démarrer sur le CD en premier");
        bootCd.setTextColor(getColor(R.color.air_text));
        bootCd.setChecked(prefs.getBoolean("boot_cd", true));
        set.addView(bootCd);
        extra = field(set, "Options avancées (facultatif)", prefs.getString("extra", ""), false);

        LinearLayout more = card(root, "Aide");
        more.addView(button("Voir le journal", R.color.air_card, v -> showLog()));
        TextView about = text(AirBox.NAME + " est basé sur le moteur libre QEMU (licence GPL v2).", 12, false);
        about.setTextColor(getColor(R.color.air_muted));
        more.addView(about);
        return scroll;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(getColor(R.color.air_text));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(getColor(R.color.air_text));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(color));
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.air_card));
        bg.setCornerRadius(dp(18));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        parent.addView(c, lp);
        c.addView(text(title, 18, true));
        return c;
    }

    private EditText field(LinearLayout parent, String label, String value, boolean number) {
        TextView l = text(label, 13, false);
        l.setTextColor(getColor(R.color.air_muted));
        l.setPadding(0, dp(10), 0, 0);
        parent.addView(l);
        EditText e = new EditText(this);
        e.setText(value);
        e.setTextColor(getColor(R.color.air_text));
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT);
        parent.addView(e);
        return e;
    }

    private void refresh() {
        if (status == null) return;
        boolean on = VmService.isRunning();
        status.setText(on ? "● En marche" : "○ Arrêtée");
        status.setTextColor(getColor(on ? R.color.air_green : R.color.air_muted));
        startBtn.setText(on ? "Arrêter" : "Démarrer");
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(on ? R.color.air_red : R.color.air_green));
        bg.setCornerRadius(dp(14));
        startBtn.setBackground(bg);
        String sysName = prefs.getString("system", null);
        status.setText(status.getText() + (sysName != null ? "  ·  " + sysName : ""));
        isoLabel.setText("CD : " + describe(prefs.getString("iso", null)));
        diskLabel.setText("Disque : " + describe(prefs.getString("disk", null)));
    }

    private String describe(String path) {
        if (path == null) return "aucun";
        File f = new File(path);
        if (!f.isFile()) return "aucun";
        return f.getName() + " (" + AirBox.size(f.length()) + ")";
    }

    // ------------------------------------------------------------------ actions
    private void save() {
        SharedPreferences.Editor e = prefs.edit();
        e.putInt("ram", parseGo(ram.getText().toString(), 1024));
        e.putInt("cpus", clamp(cpus.getText().toString(), 1, 16, 2));
        e.putBoolean("net", net.isChecked());
        e.putBoolean("boot_cd", bootCd.isChecked());
        e.putString("extra", extra.getText().toString());
        e.apply();
    }

    private int clamp(String s, int min, int max, int def) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(s.trim())));
        } catch (Exception e) {
            return def;
        }
    }

    private void toggleVm() {
        if (VmService.isRunning()) {
            VmService.stop(this);
            ui.postDelayed(this::refresh, 800);
            return;
        }
        save();
        VmService.start(this);
        ui.postDelayed(() -> {
            refresh();
            if (VmService.isRunning()) openDisplay();
            else Toast.makeText(this, "Le démarrage a échoué : voir le journal", Toast.LENGTH_LONG).show();
        }, 1500);
    }

    private void openDisplay() {
        if (!VmService.isRunning()) {
            Toast.makeText(this, "La machine est arrêtée", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(this, DisplayActivity.class));
    }

    private void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, req);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = displayName(uri);
        if (req == REQ_ISO) importFile(uri, "cdrom.iso", "iso");
        else {
            String ext = name.toLowerCase().endsWith(".qcow2") ? ".qcow2" : ".img";
            importFile(uri, "disk" + ext, "disk");
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) {
        }
        return "fichier";
    }

    /** Copie le fichier choisi dans l'espace de l'appli (le moteur a besoin d'un vrai chemin). */
    private void importFile(Uri uri, String target, String key) {
        if (VmService.isRunning()) {
            Toast.makeText(this, "Arrête la machine d'abord", Toast.LENGTH_SHORT).show();
            return;
        }
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Copie en cours…")
                .setMessage("0 Mo")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            File dest = new File(AirBox.vmDir(this), target);
            File tmp = new File(dest.getPath() + ".part");
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                final long[] last = {0};
                AirBox.copy(in, out, b -> {
                    if (b - last[0] > 32L * 1024 * 1024) {
                        last[0] = b;
                        ui.post(() -> dlg.setMessage(AirBox.size(b)));
                    }
                });
                if (key.equals("disk")) {
                    for (File old : AirBox.vmDir(this).listFiles()) {
                        if (old.getName().startsWith("disk.") && !old.getName().endsWith(".part")) old.delete();
                    }
                }
                if (!tmp.renameTo(dest)) throw new Exception("renommage impossible");
                prefs.edit().putString(key, dest.getAbsolutePath()).apply();
                ui.post(() -> {
                    dlg.dismiss();
                    refresh();
                    Toast.makeText(this, "Fichier prêt", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                tmp.delete();
                ui.post(() -> {
                    dlg.dismiss();
                    Toast.makeText(this, "Erreur : " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void removeFile(String key) {
        prefs.edit().remove(key).apply();
        refresh();
    }

    private void askNewDisk() {
        if (VmService.isRunning()) {
            Toast.makeText(this, "Arrête la machine d'abord", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText size = new EditText(this);
        size.setInputType(InputType.TYPE_CLASS_NUMBER);
        size.setText("16");
        new AlertDialog.Builder(this)
                .setTitle("Taille du disque (Go)")
                .setMessage("Le disque ne prend de la place que lorsqu'il se remplit.\nL'ancien disque sera remplacé.")
                .setView(size)
                .setPositiveButton("Créer", (d, w) -> {
                    int go = clamp(size.getText().toString(), 1, 512, 16);
                    File f = new File(AirBox.vmDir(this), "disk.img");
                    try {
                        for (File old : AirBox.vmDir(this).listFiles()) {
                            if (old.getName().startsWith("disk.")) old.delete();
                        }
                        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
                            r.setLength(go * 1024L * 1024L * 1024L);
                        }
                        prefs.edit().putString("disk", f.getAbsolutePath()).apply();
                        refresh();
                    } catch (Exception e) {
                        Toast.makeText(this, "Erreur : " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void confirmDeleteDisk() {
        String path = prefs.getString("disk", null);
        if (path == null || !new File(path).isFile()) return;
        new AlertDialog.Builder(this)
                .setTitle("Supprimer le disque ?")
                .setMessage("Tout son contenu sera perdu définitivement.")
                .setPositiveButton("Supprimer", (d, w) -> {
                    new File(path).delete();
                    removeFile("disk");
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // ------------------------------------------------------------------ mémoire en Go
    private static String goText(int mb) {
        String t = String.format(Locale.FRANCE, "%.1f", mb / 1024.0);
        return t.endsWith(",0") ? t.substring(0, t.length() - 2) : t;
    }

    private static int parseGo(String s, int defMb) {
        try {
            double go = Double.parseDouble(s.trim().replace(',', '.'));
            return (int) Math.max(64, Math.min(16384, Math.round(go * 1024)));
        } catch (Exception e) {
            return defMb;
        }
    }

    private long phoneRamMb() {
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(mi);
        return mi.totalMem / (1024 * 1024);
    }

    // ------------------------------------------------------------------ catalogue
    private void chooseSystem() {
        if (VmService.isRunning()) {
            Toast.makeText(this, "Arrête la machine d'abord", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[Catalog.ALL.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = Catalog.ALL.get(i).label();
        new AlertDialog.Builder(this)
                .setTitle("Choisir un système")
                .setItems(labels, (d, i) -> showSystem(Catalog.ALL.get(i)))
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void showSystem(Catalog.Os os) {
        int ramMb = os.ramMb;
        long half = phoneRamMb() / 2;
        String warn = "";
        if (half > 0 && ramMb > half) {
            ramMb = (int) Math.max(256, half);
            warn = "\n⚠ Ton téléphone a peu de mémoire : réduite à " + AirBox.sizeMb(ramMb) + ".";
        }
        final int finalRam = ramMb;
        StringBuilder msg = new StringBuilder(os.info).append("\n\n")
                .append("Mémoire : ").append(AirBox.sizeMb(ramMb)).append('\n')
                .append("Disque : ").append(os.diskGb).append(" Go (remplace le disque actuel)\n");
        if (os.downloadable()) msg.append("Téléchargement : ").append(os.sizeHint).append(" depuis le site officiel");
        else msg.append("ISO : à choisir sur ton téléphone (non fournie : licence Microsoft)");
        msg.append(warn);
        new AlertDialog.Builder(this)
                .setTitle(os.name)
                .setMessage(msg)
                .setPositiveButton(os.downloadable() ? "Télécharger et préparer" : "Préparer et choisir l'ISO",
                        (d, w) -> applySystem(os, finalRam))
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void applySystem(Catalog.Os os, int ramMb) {
        // Réglages
        prefs.edit()
                .putInt("ram", ramMb)
                .putInt("cpus", 2)
                .putString("cpu", os.cpu)
                .putString("nic", os.nic)
                .putBoolean("boot_cd", true)
                .putBoolean("net", true)
                .putString("extra", "")
                .putString("system", os.name)
                .remove("iso")
                .apply();
        ram.setText(goText(ramMb));
        cpus.setText("2");
        extra.setText("");
        bootCd.setChecked(true);
        net.setChecked(true);
        // Nouveau disque vide
        try {
            for (File old : AirBox.vmDir(this).listFiles()) {
                String n = old.getName();
                if (n.startsWith("disk.") || n.startsWith("cdrom.")) old.delete();
            }
            File disk = new File(AirBox.vmDir(this), "disk.img");
            try (RandomAccessFile r = new RandomAccessFile(disk, "rw")) {
                r.setLength(os.diskGb * 1024L * 1024L * 1024L);
            }
            prefs.edit().putString("disk", disk.getAbsolutePath()).apply();
        } catch (Exception e) {
            Toast.makeText(this, "Erreur disque : " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        refresh();
        if (os.downloadable()) downloadSystem(os);
        else pick(REQ_ISO);
    }

    private void downloadSystem(Catalog.Os os) {
        AtomicBoolean cancel = new AtomicBoolean(false);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Téléchargement de " + os.name)
                .setMessage("Connexion au site officiel…")
                .setCancelable(false)
                .setNegativeButton("Annuler", (d, w) -> cancel.set(true))
                .show();
        new Thread(() -> {
            File dest = new File(AirBox.vmDir(this), "cdrom.iso");
            try {
                Catalog.download(os, dest, cancel, (done, total) -> ui.post(() -> dlg.setMessage(
                        total > 0
                                ? AirBox.size(done) + " / " + AirBox.size(total)
                                  + "  (" + (done * 100 / total) + " %)"
                                : AirBox.size(done))));
                prefs.edit().putString("iso", dest.getAbsolutePath()).apply();
                ui.post(() -> {
                    dlg.dismiss();
                    refresh();
                    new AlertDialog.Builder(this)
                            .setTitle(os.name + " est prêt")
                            .setMessage("Démarrer la machine maintenant ?")
                            .setPositiveButton("Démarrer", (d, w) -> toggleVm())
                            .setNegativeButton("Plus tard", null)
                            .show();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    dlg.dismiss();
                    refresh();
                    Toast.makeText(this, cancel.get() ? "Téléchargement annulé"
                            : "Échec du téléchargement : " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void showLog() {
        StringBuilder sb = new StringBuilder();
        File f = AirBox.logFile(this);
        if (f.isFile()) {
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                    if (sb.length() > 20000) sb.delete(0, sb.length() - 20000);
                }
            } catch (Exception ignored) {
            }
        }
        TextView t = text(sb.length() == 0 ? "(vide)" : sb.toString(), 11, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setTextColor(0xFF222222);
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(t);
        new AlertDialog.Builder(this).setTitle("Journal " + AirBox.NAME).setView(sv)
                .setPositiveButton("Fermer", null).show();
    }
}
