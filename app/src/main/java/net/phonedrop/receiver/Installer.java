package net.phonedrop.receiver;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/** Hands a received APK to the system package installer. */
final class Installer {
    private Installer() {
    }

    /** @return true if the installer (or the permission screen) was opened. */
    static boolean install(Activity a, FileReceiverServer.Received r) {
        if (!(r.handle instanceof Uri)) {
            AppLog.i("Установка: нет Uri для " + r.name);
            return false;
        }
        Uri uri = (Uri) r.handle;
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            AppLog.i("Нет разрешения «Установка из неизвестных источников» для этого приложения, открываю настройки");
            try {
                Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName()));
                a.startActivity(s);
                return true;
            } catch (Exception e) {
                AppLog.i("Не удалось открыть настройки разрешения: " + e + " (пробую установить напрямую)");
            }
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            AppLog.i("Открыт установщик для " + r.name);
            return true;
        } catch (Exception e) {
            AppLog.i("Не удалось открыть установщик для " + r.name + ": " + e);
            return false;
        }
    }
}
