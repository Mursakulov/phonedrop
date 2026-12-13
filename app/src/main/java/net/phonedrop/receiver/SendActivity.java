package net.phonedrop.receiver;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Head unit -> phone. The head unit shows a QR code, the phone opens the page in its browser and downloads
 * the prepared files. Files come from the built-in picker below, from the system picker, or from another
 * head-unit app through "Share" (a file or plain text).
 */
public class SendActivity extends Activity implements Core.UiListener {

    private static final int REQ_PICK = 21;
    private static final int MAX_ITEMS = 100;

    /** One row of the folder list. */
    private static final class Item {
        String name;
        long size;
        long modified; // ms
        File file;
        Uri uri;

        String key() {
            return file != null ? "f:" + file.getAbsolutePath() : "u:" + uri;
        }
    }

    private Core core;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout selectedBox;
    private LinearLayout pickBox;
    private ImageView qrView;
    private TextView urlView;
    private TextView statusView;
    private TextView hintView;
    private TextView othersView;
    private Button toggleBtn;
    private Button diagBtn;
    private String shownUrl = "\u0000";
    private int qrPx = 400;
    /** 1 = Download, 2 = Download/Phone (received from the phone, the default). */
    private int folder = 2;
    /** True until the user picks a folder himself: an empty folder then falls through to the other one. */
    private boolean folderAuto = true;
    private Button quickPhone;
    private Button quickDl;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshUi(false);
            ui.postDelayed(this, 3000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        T.init(this);
        core = Core.get(this);
        core.setUi(this);
        askStoragePermission();
        startServerAsync();
        build();
        rebuildSelected();
        rebuildPicker();
        refreshUi(true);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        build();
        rebuildSelected();
        rebuildPicker();
        refreshUi(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(tick);
        core.clearUi(this);
        if (isFinishing()) {
            core.stop();
            core.clearOutgoing();
        }
        super.onDestroy();
    }

    private void startServerAsync() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                core.start();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshUi(true);
                    }
                });
            }
        }, "phonedrop-start").start();
    }

    private void askStoragePermission() {
        // Android 6-9: listing Download/ needs READ, saving the diagnostics file needs WRITE.
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
                && (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)) {
            AppLog.i("Запрашиваю разрешение на доступ к памяти");
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean ok = grantResults.length > 0;
        for (int g : grantResults) {
            ok &= g == PackageManager.PERMISSION_GRANTED;
        }
        AppLog.i("Разрешение на доступ к памяти: " + (ok ? "выдано" : "отказано"));
        rebuildPicker();
    }

    // ------------------------------------------------------------------ incoming "Share"

    private void handleIntent(Intent in) {
        if (in == null || in.getBooleanExtra("pd_handled", false)) {
            return;
        }
        String action = in.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return;
        }
        in.putExtra("pd_handled", true);
        String type = in.getType();
        int added = 0;
        try {
            if (Intent.ACTION_SEND.equals(action)) {
                Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) {
                    addShared(u, type);
                    added++;
                } else {
                    CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
                    if (t != null && t.length() > 0) {
                        core.addText(t.toString());
                        added++;
                    }
                }
            } else {
                ArrayList<Uri> list = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (list != null) {
                    for (Uri u : list) {
                        addShared(u, null);
                        added++;
                    }
                }
            }
        } catch (RuntimeException e) {
            AppLog.i("share intent failed: " + e);
        }
        AppLog.i("Поделиться: добавлено " + added + " (" + type + ")");
        if (added == 0) {
            Toast.makeText(this, T.t("Нечего отправить: приложение не передало файл.",
                    "Göndərmək üçün heç nə yoxdur: tətbiq heç bir fayl göndərmədi.",
                    "Nothing to send: the app did not pass a file."), Toast.LENGTH_LONG).show();
        }
    }

    private void addShared(Uri u, String type) {
        if ("file".equals(u.getScheme()) && u.getPath() != null) {
            core.addFile(new File(u.getPath()));
        } else {
            core.addUri(u, "file", type);
        }
    }

    // ------------------------------------------------------------------ UI

    private int dp(int v) {
        return Ui.dp(this, v);
    }

    private Button btn(String text, View.OnClickListener l) {
        return Ui.btn(this, text, l);
    }

    private TextView text(String s, int sp, boolean bold) {
        return Ui.text(this, s, sp, bold);
    }

    private void build() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean land = dm.widthPixels > dm.heightPixels;
        qrPx = land
                ? (int) Math.min(dm.heightPixels * 0.55, dm.widthPixels * 0.36)
                : (int) (dm.widthPixels * 0.7);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.parseColor("#f4f6f8"));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(10), dp(16), dp(16));
        scroll.addView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- top bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(text(T.t("Файлы на телефон", "Telefona fayllar", "Files to phone"), 22, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(btn(T.t("Назад", "Geri", "Back"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }));
        diagBtn = btn(T.t("Диагностика", "Diaqnostika", "Diagnostics"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SendActivity.this, DiagnosticsActivity.class));
            }
        });
        bar.addView(diagBtn);
        toggleBtn = btn("", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (core.isRunning()) {
                    core.stop();
                    refreshUi(true);
                } else {
                    startServerAsync();
                }
            }
        });
        bar.addView(toggleBtn);
        page.addView(bar);

        // ---- body
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.setPadding(0, dp(8), 0, 0);
        page.addView(body);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        qrView = new ImageView(this);
        qrView.setBackgroundColor(Color.WHITE);
        qrView.setPadding(dp(6), dp(6), dp(6), dp(6));
        left.addView(qrView, new LinearLayout.LayoutParams(qrPx, qrPx));
        urlView = text("", 14, false);
        urlView.setTextIsSelectable(true);
        urlView.setGravity(Gravity.CENTER_HORIZONTAL);
        urlView.setPadding(0, dp(8), 0, 0);
        left.addView(urlView);
        statusView = text("", 16, true);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        statusView.setPadding(0, dp(8), 0, 0);
        left.addView(statusView);
        hintView = text("", 15, true);
        hintView.setTextColor(Ui.RED);
        hintView.setGravity(Gravity.CENTER_HORIZONTAL);
        hintView.setPadding(0, dp(4), 0, 0);
        left.addView(hintView);
        othersView = text("", 12, false);
        othersView.setTextIsSelectable(true);
        left.addView(othersView);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(land ? dp(20) : 0, land ? 0 : dp(12), 0, 0);

        right.addView(text(T.t("Подсказки", "Məsləhətlər", "Tips"), 18, true));
        String[] hints = new String[]{
                T.t("1. Выберите файлы ниже или нажмите «Поделиться» в другом приложении магнитолы.",
                        "1. Aşağıdan faylları seçin və ya maqnitoladakı başqa tətbiqdə «Paylaş» düyməsini basın.",
                        "1. Pick files below, or use Share in another head-unit app."),
                T.t("2. Включите на телефоне точку доступа и подключите к ней магнитолу. Отсканируйте QR-код камерой телефона и на открывшейся странице нажмите «Скачать» у нужного файла.",
                        "2. Telefonda hotspotu aktivləşdirin və maqnitolanı ona qoşun. QR-kodu telefonun kamerası ilə skan edin və açılan səhifədə lazım olan faylın yanında «Yüklə» düyməsini basın.",
                        "2. Turn on the phone's hotspot and connect the head unit to it. Scan the QR code with the phone camera and tap Download next to the file you need on the page that opens."),
                T.t("3. Файл сохранится в папку загрузок браузера телефона.",
                        "3. Fayl telefonun brauzerindəki yükləmələr qovluğunda saxlanılacaq.",
                        "3. The file will be saved to your phone browser's Downloads folder.")
        };
        for (String h : hints) {
            TextView t = text(h, 15, false);
            t.setPadding(0, dp(6), 0, 0);
            right.addView(t);
        }

        TextView sh = text(T.t("Файлы для отправки", "Göndəriləcək fayllar", "Files to send"), 18, true);
        sh.setPadding(0, dp(12), 0, dp(4));
        right.addView(sh);
        selectedBox = new LinearLayout(this);
        selectedBox.setOrientation(LinearLayout.VERTICAL);
        right.addView(selectedBox);

        TextView ph = text(T.t("Где искать файл?", "Fayl harada axtarılsın?", "Where to look for the file?"), 18, true);
        ph.setPadding(0, dp(12), 0, dp(4));
        right.addView(ph);
        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quickPhone = btn(T.t("Принятые с телефона", "Telefondan qəbul edilənlər", "Received from phone"),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        folder = 2;
                        folderAuto = false;
                        rebuildPicker();
                    }
                });
        quick.addView(quickPhone);
        quickDl = btn(T.t("Загрузки", "Yükləmələr", "Downloads"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                folder = 1;
                folderAuto = false;
                rebuildPicker();
            }
        });
        quick.addView(quickDl);
        quick.addView(btn(T.t("Другая папка…", "Başqa qovluq…", "Other folder…"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSystemPicker();
            }
        }));
        right.addView(quick);
        pickBox = new LinearLayout(this);
        pickBox.setOrientation(LinearLayout.VERTICAL);
        right.addView(pickBox);

        if (land) {
            body.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            body.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        } else {
            body.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            body.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        TextView footer = text(About.line(this), 12, false);
        footer.setTextColor(Color.parseColor("#9aa3ab"));
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(0, dp(20), 0, dp(4));
        page.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
        TopInset.apply(page);
        shownUrl = "\u0000";
    }

    private void rebuildSelected() {
        if (selectedBox == null) {
            return;
        }
        selectedBox.removeAllViews();
        List<FileReceiverServer.Outgoing> items = core.outgoingSnapshot();
        if (items.isEmpty()) {
            selectedBox.addView(text(T.t("Пока ничего не выбрано.", "Hələ heç nə seçilməyib.",
                    "Nothing selected yet."), 14, false));
            return;
        }
        for (final FileReceiverServer.Outgoing o : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(2), 0, dp(2));
            row.addView(text(o.name + "  (" + Ui.humanSize(o.size) + ")", 14, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(btn(T.t("Убрать", "Siyahıdan sil", "Remove"), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    core.removeOutgoing(o.id);
                }
            }));
            selectedBox.addView(row);
        }
    }

    private void rebuildPicker() {
        if (pickBox == null) {
            return;
        }
        pickBox.removeAllViews();
        TextView where = text(folder == 2 ? "Download/" + Storage.SUBDIR : "Download", 13, false);
        where.setTextColor(Color.parseColor("#5b6670"));
        where.setPadding(0, dp(6), 0, dp(2));
        pickBox.addView(where);
        List<Item> items = listFolder(folder == 2);
        if (items.isEmpty() && folderAuto) {
            int other = folder == 2 ? 1 : 2;
            List<Item> alt = listFolder(other == 2);
            if (!alt.isEmpty()) {
                folder = other;
                items = alt;
                where.setText(folder == 2 ? "Download/" + Storage.SUBDIR : "Download");
            }
        }
        Ui.setActive(quickPhone, folder == 2);
        Ui.setActive(quickDl, folder == 1);
        if (items.isEmpty()) {
            pickBox.addView(text(T.t("В этой папке файлов нет (или нет доступа). Попробуйте «Другая папка…».",
                    "Bu qovluqda fayl yoxdur (və ya giriş yoxdur). «Başqa qovluq…» seçimini yoxlayın.",
                    "No files in this folder (or no access). Try Other folder…."), 14, false));
            return;
        }
        SimpleDateFormat df = new SimpleDateFormat("dd.MM HH:mm", Locale.US);
        for (final Item it : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(core.isOutgoing(it.key()));
            cb.setClickable(false);
            cb.setFocusable(false);
            row.addView(cb);
            row.addView(text(it.name + "\n" + df.format(new Date(it.modified)) + "  " + Ui.humanSize(it.size),
                    14, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (core.isOutgoing(it.key())) {
                        core.removeOutgoingByKey(it.key());
                    } else if (it.file != null) {
                        core.addFile(it.file);
                    } else {
                        core.addUri(it.uri, it.name, null);
                    }
                }
            });
            pickBox.addView(row);
        }
    }

    // ------------------------------------------------------------------ folder listing

    private List<Item> listFolder(boolean phone) {
        List<Item> out = new ArrayList<Item>();
        File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File dir = phone ? new File(root, Storage.SUBDIR) : root;
        File[] fs = null;
        try {
            fs = dir.listFiles();
        } catch (SecurityException e) {
            AppLog.i("list " + dir + ": " + e);
        }
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (f.isFile() && !n.startsWith(".") && !n.endsWith(".part")) {
                    Item it = new Item();
                    it.name = n;
                    it.size = f.length();
                    it.modified = f.lastModified();
                    it.file = f;
                    out.add(it);
                }
            }
        }
        if (out.isEmpty() && Build.VERSION.SDK_INT >= 29) {
            out.addAll(queryMediaStore(phone));
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.modified < b.modified ? 1 : a.modified > b.modified ? -1 : 0;
            }
        });
        if (out.size() > MAX_ITEMS) {
            return new ArrayList<Item>(out.subList(0, MAX_ITEMS));
        }
        return out;
    }

    /** Android 10+ fallback: files this app can see through MediaStore (its own Download/Phone files). */
    private List<Item> queryMediaStore(boolean phone) {
        List<Item> out = new ArrayList<Item>();
        if (Build.VERSION.SDK_INT < 29) {
            return out;
        }
        Cursor c = null;
        try {
            String rel = Environment.DIRECTORY_DOWNLOADS + "/" + (phone ? Storage.SUBDIR + "/" : "");
            c = getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED},
                    MediaStore.MediaColumns.RELATIVE_PATH + "=?", new String[]{rel},
                    MediaStore.MediaColumns.DATE_MODIFIED + " DESC");
            while (c != null && c.moveToNext() && out.size() < MAX_ITEMS) {
                Item it = new Item();
                it.name = c.getString(1);
                it.size = c.getLong(2);
                it.modified = c.getLong(3) * 1000L;
                it.uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0));
                if (it.name != null) {
                    out.add(it);
                }
            }
        } catch (RuntimeException e) {
            AppLog.i("MediaStore list failed: " + e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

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
        ClipData cd = data.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) {
                    core.addUri(u, "file", null);
                }
            }
        } else if (data.getData() != null) {
            core.addUri(data.getData(), "file", null);
        }
    }

    // ------------------------------------------------------------------ status

    private void refreshUi(boolean force) {
        if (urlView == null) {
            return;
        }
        List<NetUtil.Addr> addrs = NetUtil.candidates();
        String url = "";
        if (core.isRunning() && !addrs.isEmpty()) {
            url = "http://" + addrs.get(0).ip + ":" + core.port() + "/s?k=" + core.token;
        }
        if (force || !url.equals(shownUrl)) {
            shownUrl = url;
            if (url.length() == 0) {
                qrView.setImageBitmap(null);
            } else {
                Bitmap bm = QrUtil.make(url, qrPx);
                qrView.setImageBitmap(bm);
            }
            urlView.setText(url);
        }
        String s;
        if (!core.isRunning()) {
            s = T.t("Сервер остановлен.", "Server dayandırılıb.", "Server stopped.");
        } else if (addrs.isEmpty()) {
            s = T.t("Нет Wi-Fi. Подключите магнитолу к точке доступа телефона и подождите несколько секунд.",
                    "Wi-Fi yoxdur. Maqnitolanı telefonun hotspotuna qoşun və bir neçə saniyə gözləyin.",
                    "No Wi-Fi. Connect the head unit to the phone's hotspot and wait a few seconds.");
        } else if (core.outgoingSnapshot().isEmpty()) {
            s = T.t("Сначала выберите файлы ниже, затем наведите камеру телефона на QR-код.",
                    "Əvvəlcə aşağıdan faylları seçin, sonra telefonun kamerasını QR-koda yönəldin.",
                    "First pick files below, then point the phone camera at the QR code.");
        } else {
            s = T.t("Сервер работает. Наведите камеру телефона на QR-код.",
                    "Server işləyir. Telefonun kamerasını QR-koda yönəldin.",
                    "Server is running. Point the phone camera at the QR code.");
        }
        statusView.setText(s);
        boolean err = core.hasProblem(core.isRunning() && addrs.isEmpty());
        Ui.setDanger(diagBtn, err);
        hintView.setText(err ? T.t("Есть ошибка. Нажмите «Диагностика».",
                "Xəta var. «Diaqnostika» düyməsinə basın.",
                "There is an error. Tap Diagnostics.") : "");
        toggleBtn.setText(core.isRunning()
                ? T.t("Остановить", "Dayandır", "Stop")
                : T.t("Запустить", "İşə sal", "Start"));
        if (core.isRunning() && addrs.size() > 1) {
            StringBuilder sb = new StringBuilder(T.t("Другие адреса:", "Digər ünvanlar:", "Other addresses:"));
            for (int i = 1; i < addrs.size(); i++) {
                sb.append("\nhttp://").append(addrs.get(i).ip).append(':').append(core.port())
                        .append("/s?k=").append(core.token);
            }
            othersView.setText(sb.toString());
        } else {
            othersView.setText("");
        }
    }

    // ------------------------------------------------------------------ Core.UiListener

    @Override
    public void onReceived(FileReceiverServer.Received r) {
        // nothing: this screen does not receive
    }

    @Override
    public void onChanged() {
        rebuildSelected();
        rebuildPicker();
        refreshUi(false);
    }
}
