package net.phonedrop.receiver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Main menu: Receive / Send, language switch (only here), entry to Diagnostics. */
public class MainActivity extends Activity {

    static final String PASXALKA_AZ = About.NOTE_AZ;
    static final String PASXALKA_RU = About.NOTE_RU;

    private Core core;
    private Button diagBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        T.init(this);
        core = Core.get(this);
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (diagBtn != null) {
            Ui.setDanger(diagBtn, core.hasTransferErrors());
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        build();
    }

    private void build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.parseColor("#f4f6f8"));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 16));
        scroll.addView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(Ui.text(this, "Phone Drop", 22, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(Ui.btn(this, T.code(), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                T.next(MainActivity.this);
                build();
            }
        }));
        diagBtn = Ui.btn(this, T.t("Диагностика", "Diaqnostika", "Diagnostics"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, DiagnosticsActivity.class));
            }
        });
        bar.addView(diagBtn);
        page.addView(bar);
        Ui.setDanger(diagBtn, core.hasTransferErrors());

        LinearLayout buttons = new LinearLayout(this);
        boolean land = getResources().getDisplayMetrics().widthPixels
                > getResources().getDisplayMetrics().heightPixels;
        buttons.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        buttons.setGravity(Gravity.CENTER);
        int m = Ui.dp(this, 10);
        buttons.addView(big(T.t("Принять", "Qəbul et", "Receive"),
                T.t("Файлы с телефона на магнитолу", "Telefondan maqnitolaya fayllar",
                        "Files from phone to head unit"),
                ReceiveActivity.class), lp(land, m));
        buttons.addView(big(T.t("Отправить", "Göndər", "Send"),
                T.t("Файлы с магнитолы на телефон", "Maqnitoladan telefona fayllar",
                        "Files from head unit to phone"),
                SendActivity.class), lp(land, m));
        page.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView footer = Ui.text(this, About.line(this), 12, false);
        footer.setTextColor(Color.parseColor("#9aa3ab"));
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        page.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
        TopInset.apply(page);
    }

    private static LinearLayout.LayoutParams lp(boolean land, int m) {
        LinearLayout.LayoutParams p = land
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        p.setMargins(m, m, m, m);
        return p;
    }

    private Button big(String title, String sub, final Class<?> target) {
        Button b = new Button(this);
        b.setAllCaps(false);
        // Big bold title, a blank line (half height) of air, then a small caption.
        android.text.SpannableStringBuilder sb =
                new android.text.SpannableStringBuilder(title + "\n \n" + sub);
        int tl = title.length();
        sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, tl,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.RelativeSizeSpan(0.5f), tl + 1, tl + 2,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.RelativeSizeSpan(0.3f), tl + 3, sb.length(),
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setText(sb);
        b.setTextSize(56);
        b.setMinHeight(Ui.dp(this, 120));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, target));
            }
        });
        return b;
    }
}
