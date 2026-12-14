package net.phonedrop.receiver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class DiagnosticsActivity extends Activity {

    private TextView report;
    private Core core;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        T.init(this);
        core = Core.get(this);
        build();
        // The report is already on screen and lists the errors; now they count as seen and the red button goes away.
        core.ackErrors();
    }

    /** The button layout depends on the screen width, so it is rebuilt when the screen is rotated. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        build();
    }

    private void build() {
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.addView(btn(T.t("Назад", "Geri", "Back"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }));
        bar.addView(btn(T.t("Обновить", "Yenilə", "Refresh"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refresh();
            }
        }));
        bar.addView(btn(T.t("Сохранить в файл и отправить", "Fayla saxla və göndər", "Save to file and send"),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        saveAndSend();
                    }
                }));
        // Narrow screens (phone): two rows, equal widths, so no button gets squeezed into a column of letters.
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (dm.widthPixels / dm.density < 700) {
            View[] bs = new View[bar.getChildCount()];
            for (int i = 0; i < bs.length; i++) {
                bs[i] = bar.getChildAt(i);
            }
            bar.removeAllViews();
            bar.setOrientation(LinearLayout.VERTICAL);
            LinearLayout r1 = new LinearLayout(this);
            LinearLayout r2 = new LinearLayout(this);
            for (int i = 0; i < bs.length; i++) {
                (i < 2 ? r1 : r2).addView(bs[i], new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            bar.addView(r1);
            bar.addView(r2);
        }
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        report = new TextView(this);
        report.setTypeface(Typeface.MONOSPACE);
        report.setTextSize(12);
        report.setTextColor(Color.BLACK);
        report.setTextIsSelectable(true);
        sv.addView(report, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        TopInset.apply(root);
        refresh();
    }

    private Button btn(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private void refresh() {
        report.setText(Diagnostics.build(this, core));
    }

    /**
     * Saves the report as a file in Download/Phone, adds it to the list of files prepared for sending and opens
     * the send screen (QR code), so the report can be downloaded on the phone and forwarded.
     */
    private void saveAndSend() {
        FileReceiverServer.Received r;
        try {
            byte[] data = Diagnostics.build(this, core).getBytes("UTF-8");
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
            FileReceiverServer.Session s = core.storage.open("phonedrop-diagnostics-" + stamp + ".txt", data.length);
            try {
                OutputStream o = s.out();
                o.write(data);
                o.flush();
                r = s.commit();
            } catch (IOException e) {
                s.abort();
                throw e;
            }
        } catch (Exception e) {
            AppLog.i("save diagnostics failed: " + e);
            Toast.makeText(this, "Error: " + e, Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, T.t("Сохранено: ", "Saxlanıldı: ", "Saved: ") + r.where, Toast.LENGTH_LONG).show();
        if (r.handle instanceof Uri) {
            core.addUri((Uri) r.handle, r.name, "text/plain");
        }
        goToSend();
    }

    private void goToSend() {
        // Opened from the send screen: just go back to it, it shows the new file in its list.
        if (core.currentUi() instanceof SendActivity) {
            finish();
            return;
        }
        // Otherwise rebuild the screen stack as Main -> Send, so the old screens (and Diagnostics) are closed and
        // Back from the send screen leads to the main menu. A closing old screen never stops the server that the
        // new send screen has taken over (see Core.ownsUi).
        Intent main = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Intent send = new Intent(this, SendActivity.class);
        startActivities(new Intent[]{main, send});
    }
}
