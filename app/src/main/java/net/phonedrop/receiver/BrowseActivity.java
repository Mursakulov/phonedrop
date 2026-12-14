package net.phonedrop.receiver;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * A small built-in folder browser ("Other folder..." on the send screen). The Uni-Z head unit has no stock
 * file manager and its shell throws the user back to the home screen when the system file picker is started,
 * so this screen lists folders and files itself. Tapping a file adds it to (or removes it from) the list of
 * files prepared for sending. It only chooses files: no copy, delete, rename or preview.
 */
public class BrowseActivity extends Activity {
    private static final int REQ_PERM = 31;
    private static final int REQ_PICK = 32;
    private static final int MAX_ROWS = 500;

    private Core core;
    private File current;
    private boolean permDenied;

    private LinearLayout listBox;
    private TextView pathView;
    private Button upBtn;
    private final List<Button> shortcutBtns = new ArrayList<Button>();
    private final List<File> shortcutRoots = new ArrayList<File>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        T.init(this);
        core = Core.get(this);
        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File prim = Environment.getExternalStorageDirectory();
        if (dl != null && dl.isDirectory()) {
            current = dl;
        } else if (prim != null) {
            current = prim;
        } else {
            current = new File("/");
        }
        if (needsPermission()) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERM);
        }
        build();
        render();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        build();
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    // ------------------------------------------------------------------ helpers

    private int dp(int v) {
        return Ui.dp(this, v);
    }

    /** Android 6-9 need READ_EXTERNAL_STORAGE granted at run time; 10+ has nothing to ask for. */
    private boolean needsPermission() {
        return Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERM) {
            return;
        }
        boolean ok = grantResults.length > 0;
        for (int g : grantResults) {
            ok &= g == PackageManager.PERMISSION_GRANTED;
        }
        permDenied = !ok;
        AppLog.i("browse: storage permission " + (ok ? "granted" : "denied"));
        render();
    }

    /**
     * Removable volumes (USB flash drive, SD card) visible to the app, excluding the primary storage.
     * Also used by the diagnostics report.
     */
    static List<File> externalVolumes(Context c) {
        List<File> out = new ArrayList<File>();
        File primary = Environment.getExternalStorageDirectory();
        String pp = canon(primary);
        try {
            File[] dirs = c.getExternalFilesDirs(null);
            if (dirs != null) {
                for (File d : dirs) {
                    if (d == null) {
                        continue;
                    }
                    String p = d.getAbsolutePath();
                    int k = p.indexOf("/Android/data");
                    if (k > 0) {
                        addVolume(out, new File(p.substring(0, k)), pp);
                    }
                }
            }
        } catch (RuntimeException e) {
            AppLog.i("external dirs: " + e);
        }
        File[] st = null;
        try {
            st = new File("/storage").listFiles();
        } catch (SecurityException e) {
            AppLog.i("list /storage: " + e);
        }
        if (st != null) {
            for (File f : st) {
                String n = f.getName();
                if ("self".equals(n) || "emulated".equals(n)) {
                    continue;
                }
                if (f.isDirectory() && f.canRead()) {
                    addVolume(out, f, pp);
                }
            }
        }
        return out;
    }

    private static void addVolume(List<File> out, File root, String primaryCanon) {
        String p = canon(root);
        if (p.length() == 0 || p.equals(primaryCanon)) {
            return;
        }
        for (File e : out) {
            if (canon(e).equals(p)) {
                return;
            }
        }
        out.add(root);
    }

    private static String canon(File f) {
        if (f == null) {
            return "";
        }
        try {
            return f.getCanonicalPath();
        } catch (IOException e) {
            return f.getAbsolutePath();
        }
    }

    private static boolean isUnder(File f, File root) {
        String a = canon(f);
        String r = canon(root);
        return a.equals(r) || a.startsWith(r.endsWith("/") ? r : r + "/");
    }

    // ------------------------------------------------------------------ UI

    private Button btn(String text, View.OnClickListener l) {
        return Ui.btn(this, text, l);
    }

    private TextView text(String s, int sp, boolean bold) {
        return Ui.text(this, s, sp, bold);
    }

    private void build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.parseColor("#f4f6f8"));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(10), dp(16), dp(16));
        scroll.addView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        page.addView(text(T.t("Другая папка", "Başqa qovluq", "Other folder"), 22, true));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(btn(T.t("Назад", "Geri", "Back"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }));
        upBtn = btn(T.t("Вверх", "Yuxarı", "Up"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File p = current.getParentFile();
                if (p != null) {
                    current = p;
                    render();
                }
            }
        });
        bar.addView(upBtn);
        bar.addView(btn(T.t("Готово", "Hazır", "Done"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }));
        page.addView(bar);

        // quick jumps
        shortcutBtns.clear();
        shortcutRoots.clear();
        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        addShortcut(quick, T.t("Память устройства", "Cihaz yaddaşı", "Device storage"),
                Environment.getExternalStorageDirectory());
        addShortcut(quick, T.t("Загрузки", "Yükləmələr", "Downloads"),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
        List<File> vols = externalVolumes(this);
        String extLabel = T.t("Внешний накопитель", "Xarici yaddaş", "External storage");
        for (File v : vols) {
            addShortcut(quick, vols.size() > 1 ? extLabel + " (" + v.getName() + ")" : extLabel, v);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            quick.addView(btn(T.t("Системный выбор…", "Sistem fayl seçicisi…", "System picker…"),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openSystemPicker();
                        }
                    }));
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(quick);
        page.addView(hs);

        TextView hint = text(T.t("Нажмите на файл, он добавится в список для отправки.",
                "Faylın üzərinə toxunun, o, göndəriləcək fayllar siyahısına əlavə olunacaq.",
                "Tap a file to add it to the send list."), 14, false);
        hint.setPadding(0, dp(8), 0, dp(2));
        page.addView(hint);
        pathView = text("", 13, false);
        pathView.setTextColor(Color.parseColor("#5b6670"));
        pathView.setPadding(0, dp(2), 0, dp(6));
        page.addView(pathView);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        page.addView(listBox);

        TextView footer = text(About.line(this), 12, false);
        footer.setTextColor(Color.parseColor("#9aa3ab"));
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(0, dp(20), 0, dp(4));
        page.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
        TopInset.apply(page);
    }

    private void addShortcut(LinearLayout row, String label, final File root) {
        if (root == null) {
            return;
        }
        Button b = btn(label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                current = root;
                render();
            }
        });
        shortcutBtns.add(b);
        shortcutRoots.add(root);
        row.addView(b);
    }

    private void render() {
        if (listBox == null || current == null) {
            return;
        }
        listBox.removeAllViews();
        pathView.setText(current.getAbsolutePath());
        upBtn.setEnabled(current.getParentFile() != null);

        // highlight the quick jump that contains the current folder (the deepest one wins)
        int best = -1;
        int bestLen = -1;
        for (int i = 0; i < shortcutRoots.size(); i++) {
            File r = shortcutRoots.get(i);
            if (isUnder(current, r) && canon(r).length() > bestLen) {
                best = i;
                bestLen = canon(r).length();
            }
        }
        for (int i = 0; i < shortcutBtns.size(); i++) {
            Ui.setActive(shortcutBtns.get(i), i == best);
        }

        if (needsPermission()) {
            listBox.addView(text(permDenied
                    ? T.t("Разрешение не выдано. Файлы показать нельзя.",
                    "İcazə verilməyib. Fayllar göstərilə bilməz.",
                    "Permission denied. Files cannot be shown.")
                    : T.t("Для просмотра файлов нужно разрешение.",
                    "Fayllara baxmaq üçün icazə lazımdır.",
                    "Permission required to browse files."), 15, false));
            if (!permDenied) {
                listBox.addView(btn(T.t("Разрешить", "İcazə ver", "Allow"), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERM);
                    }
                }));
            }
            return;
        }

        File[] fs = null;
        try {
            fs = current.listFiles();
        } catch (SecurityException e) {
            AppLog.i("browse " + current + ": " + e);
        }
        if (fs == null) {
            AppLog.i("browse: cannot read " + current);
            listBox.addView(text(T.t("Не удаётся прочитать эту папку.", "Bu qovluğu oxumaq mümkün deyil.",
                    "This folder cannot be read."), 15, false));
            return;
        }
        List<File> dirs = new ArrayList<File>();
        List<File> files = new ArrayList<File>();
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) {
                continue;
            }
            if (f.isDirectory()) {
                dirs.add(f);
            } else if (f.isFile() && !n.endsWith(".part")) {
                files.add(f);
            }
        }
        if (dirs.isEmpty() && files.isEmpty()) {
            listBox.addView(text(T.t("Папка пуста.", "Bu qovluq boşdur.", "This folder is empty."), 15, false));
            return;
        }
        Collections.sort(dirs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        Collections.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                long x = a.lastModified();
                long y = b.lastModified();
                return x < y ? 1 : x > y ? -1 : 0;
            }
        });
        int rows = 0;
        for (final File d : dirs) {
            if (rows++ >= MAX_ROWS) {
                return;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(48));
            row.setPadding(0, dp(4), 0, dp(4));
            TextView name = text(d.getName() + "/", 16, true);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(name);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    current = d;
                    render();
                }
            });
            listBox.addView(row);
        }
        final SimpleDateFormat df = new SimpleDateFormat("dd.MM HH:mm", Locale.US);
        final String addedLabel = T.t("Добавлен", "Əlavə edilib", "Added");
        for (final File f : files) {
            if (rows++ >= MAX_ROWS) {
                return;
            }
            final String key = "f:" + f.getAbsolutePath();
            final String base = f.getName() + "\n" + df.format(new Date(f.lastModified())) + "  "
                    + Ui.humanSize(f.length());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(48));
            row.setPadding(0, dp(4), 0, dp(4));
            final CheckBox cb = new CheckBox(this);
            cb.setClickable(false);
            cb.setFocusable(false);
            row.addView(cb);
            final TextView info = text(base, 14, false);
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            boolean on = core.isOutgoing(key);
            cb.setChecked(on);
            if (on) {
                info.setText(base + "  |  " + addedLabel);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (core.isOutgoing(key)) {
                        core.removeOutgoingByKey(key);
                    } else {
                        core.addFile(f);
                    }
                    boolean now = core.isOutgoing(key);
                    cb.setChecked(now);
                    info.setText(now ? base + "  |  " + addedLabel : base);
                }
            });
            listBox.addView(row);
        }
    }

    // ------------------------------------------------------------------ system picker (Android 10+ only)

    private void openSystemPicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK);
        } catch (ActivityNotFoundException e) {
            AppLog.i("no system file picker: " + e);
            Toast.makeText(this, T.t("На этом устройстве нет системного средства выбора файлов.",
                    "Bu cihazda sistem fayl seçicisi yoxdur.",
                    "This device has no system file picker."), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) {
            return;
        }
        boolean added = false;
        ClipData cd = data.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) {
                    core.addUri(u, "file", null);
                    added = true;
                }
            }
        } else if (data.getData() != null) {
            core.addUri(data.getData(), "file", null);
            added = true;
        }
        if (added) {
            finish();
        }
    }
}
