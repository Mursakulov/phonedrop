package net.phonedrop.receiver;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class ReceiveActivity extends Activity implements Core.UiListener {

    static final String PASXALKA_AZ = About.NOTE_AZ;
    static final String PASXALKA_RU = About.NOTE_RU;

    private Core core;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean resumed;

    private LinearLayout listBox;
    private ImageView qrView;
    private TextView urlView;
    private TextView statusView;
    private TextView othersView;
    private Button toggleBtn;
    private Button diagBtn;
    private TextView hintView;
    private String shownUrl = "\u0000";
    private int qrPx = 400;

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
        rebuildList();
        refreshUi(true);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        build();
        rebuildList();
        refreshUi(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        resumed = false;
        ui.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(tick);
        // Only stop the server if no newer screen has taken it over meanwhile (otherwise it would be killed
        // right after the new screen started it).
        boolean owner = core.ownsUi(this);
        core.clearUi(this);
        if (isFinishing() && owner) {
            core.stop();
        }
        super.onDestroy();
    }

    /** Starts the HTTP server off the UI thread, then refreshes the screen. */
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
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            AppLog.i("Запрашиваю разрешение на запись в память");
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        AppLog.i("Разрешение на запись в память: " + (ok ? "выдано" : "отказано"));
    }

    // ------------------------------------------------------------------ UI

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Button btn(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.parseColor("#1b1f23"));
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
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
        bar.addView(text(T.t("Файлы с телефона", "Telefondan fayllar", "Files from phone"), 22, true),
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
                startActivity(new Intent(ReceiveActivity.this, DiagnosticsActivity.class));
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
                T.t("1. Полученные файлы сохраняются в папку «Загрузки» → «Phone» (Download/Phone).",
                        "1. Qəbul edilən fayllar «Yükləmələr» → «Phone» (Download/Phone) qovluğunda saxlanılır.",
                        "1. Received files are saved to Downloads → Phone (Download/Phone)."),
                T.t("2. Телефон и магнитола должны быть в одной сети: включите точку доступа на телефоне и подключите к ней магнитолу. Затем отсканируйте QR-код камерой телефона и выберите файлы на открывшейся странице.",
                        "2. Hər iki cihaz eyni şəbəkəyə qoşulmalıdır: telefonda hotspotu aktivləşdirin və maqnitolanı həmin şəbəkəyə qoşun. Sonra telefonun kamerası ilə QR-kodu skan edin və açılan səhifədə faylları seçin.",
                        "2. Phone and head unit must be on the same network: turn on the phone's hotspot and connect the head unit to it. Then scan the QR code with the phone camera and pick files on the page that opens."),
                // Hint 3 shares its Android/iPhone lines letter for letter with the WhatsApp block of assets/index.html.
                T.t("3. Файл из WhatsApp:\n"
                                + "– Android: нажмите на файл → «Поделиться» → выберите файловый менеджер и сохраните файл в любую удобную папку.\n"
                                + "– iPhone: сохраните файл через кнопку «Поделиться» в приложение «Файлы».\n"
                                + "Затем отсканируйте телефоном QR-код на этом экране, на открывшейся странице нажмите «Выбрать файлы» и найдите файл в папке, куда вы его сохранили.",
                        "3. WhatsApp-dan gələn fayl:\n"
                                + "– Android: fayla toxunun → «Paylaşın» → fayl menecerini seçin və faylı istədiyiniz qovluqda saxlayın.\n"
                                + "– iPhone: paylaşma düyməsi ilə faylı «Fayllar» tətbiqində saxlayın.\n"
                                + "Sonra telefonunuzla bu ekrandakı QR-kodu skan edin, açılan səhifədə «Faylları seç» düyməsinə basın və faylı saxladığınız qovluqdan seçin.",
                        "3. File from WhatsApp:\n"
                                + "– Android: tap the file → Share → choose a file manager and save the file to any folder you like.\n"
                                + "– iPhone: use the Share button to save the file to the Files app.\n"
                                + "Then scan the QR code on this screen with your phone, tap \"Choose files\" on the page that opens and pick the file from the folder where you saved it."),
                T.t("4. APK: после отправки APK магнитола предложит его установить. Если не предложила, нажмите «Установить» в списке ниже или откройте файл через файловый менеджер.",
                        "4. APK: fayl maqnitolaya yükləndikdən sonra maqnitola onun quraşdırılmasını təklif edəcək. Təklif etməsə, aşağıdakı siyahıda «Quraşdır» düyməsini basın və ya faylı fayl meneceri vasitəsilə açın.",
                        "4. APK: after the APK has been uploaded, the head unit will offer to install it. If it does not, tap Install in the list below or open the file with a file manager.")
        };
        for (String h : hints) {
            TextView t = text(h, 15, false);
            t.setPadding(0, dp(6), 0, 0);
            right.addView(t);
        }

        CheckBox cb = new CheckBox(this);
        cb.setText(T.t("Сразу предлагать установку APK", "APK-nı dərhal quraşdırmağı təklif et",
                "Offer to install APK right away"));
        cb.setChecked(autoInstall());
        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putBoolean("auto", checked).apply();
            }
        });
        cb.setPadding(0, dp(10), 0, dp(4));
        right.addView(cb);

        TextView rh = text(T.t("Полученные файлы", "Qəbul edilən fayllar", "Received files"), 18, true);
        rh.setPadding(0, dp(12), 0, dp(4));
        right.addView(rh);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        right.addView(listBox);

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

    private boolean autoInstall() {
        return getSharedPreferences("prefs", Context.MODE_PRIVATE).getBoolean("auto", true);
    }

    private void rebuildList() {
        if (listBox == null) {
            return;
        }
        listBox.removeAllViews();
        List<FileReceiverServer.Received> items = core.snapshot();
        if (items.isEmpty()) {
            listBox.addView(text(T.t("Пока ничего нет.", "Hələ heç nə yoxdur.", "Nothing received yet."), 14, false));
            return;
        }
        for (int i = items.size() - 1; i >= 0; i--) {
            final FileReceiverServer.Received r = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            TextView tv = text(r.name + "\n" + r.where + "  (" + humanSize(r.size) + ")", 14, false);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (Core.isApk(r.name)) {
                row.addView(btn(T.t("Установить", "Quraşdır", "Install"), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        tryInstall(r);
                    }
                }));
            }
            listBox.addView(row);
        }
    }

    private static String humanSize(long n) {
        if (n < 1024) {
            return n + " B";
        }
        if (n < 1024 * 1024) {
            return (n / 1024) + " KB";
        }
        return String.format(java.util.Locale.US, "%.1f MB", n / (1024.0 * 1024.0));
    }

    private void refreshUi(boolean force) {
        if (urlView == null) {
            return;
        }
        List<NetUtil.Addr> addrs = NetUtil.candidates();
        String url = "";
        if (core.isRunning() && !addrs.isEmpty()) {
            url = "http://" + addrs.get(0).ip + ":" + core.port() + "/?k=" + core.token;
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
                        .append("/?k=").append(core.token);
            }
            othersView.setText(sb.toString());
        } else {
            othersView.setText("");
        }
    }

    private void tryInstall(FileReceiverServer.Received r) {
        if (!Installer.install(this, r)) {
            Toast.makeText(this, T.t("Не удалось открыть установщик. Откройте файл через файловый менеджер: ",
                    "Quraşdırma pəncərəsi açılmadı. Faylı fayl meneceri vasitəsilə açın: ",
                    "Could not open the installer. Open the file with a file manager: ") + r.where,
                    Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ Core.UiListener

    @Override
    public void onReceived(FileReceiverServer.Received r) {
        rebuildList();
        if (resumed && Core.isApk(r.name) && autoInstall()) {
            tryInstall(r);
        }
    }

    @Override
    public void onChanged() {
        rebuildList();
    }
}
