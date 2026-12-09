package net.phonedrop.receiver;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Process-wide state: the server, the access token and the list of received files. */
final class Core {

    interface UiListener {
        void onReceived(FileReceiverServer.Received r);

        void onChanged();
    }

    private static Core inst;

    static synchronized Core get(Context c) {
        if (inst == null) {
            inst = new Core(c.getApplicationContext());
        }
        return inst;
    }

    final Context app;
    final Storage storage;
    final String token;

    private FileReceiverServer server;
    private final List<FileReceiverServer.Received> received = new ArrayList<FileReceiverServer.Received>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile UiListener ui;
    private byte[] pageBytes;

    private Core(Context c) {
        app = c;
        storage = new Storage(c);
        token = randomToken();
        AppLog.setListener(new AppLog.Listener() {
            @Override
            public void onLine(String line) {
                Log.i("PhoneDrop", line);
            }
        });
        AppLog.i("Core created");
    }

    private static String randomToken() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    void setUi(UiListener l) {
        ui = l;
    }

    void clearUi(UiListener l) {
        if (ui == l) {
            ui = null;
        }
    }

    private synchronized byte[] page() {
        if (pageBytes == null) {
            try {
                InputStream in = app.getAssets().open("index.html");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    bo.write(b, 0, n);
                }
                in.close();
                pageBytes = bo.toString("UTF-8")
                        .replace("{{DEST}}", "Download/" + Storage.SUBDIR)
                        .replace("{{ABOUT}}", About.line(app))
                        .getBytes("UTF-8");
            } catch (IOException e) {
                AppLog.i("index.html not readable: " + e);
                pageBytes = "<h3>page missing</h3>".getBytes();
            }
        }
        return pageBytes;
    }

    synchronized boolean start() {
        if (server != null && server.isRunning()) {
            return true;
        }
        server = new FileReceiverServer(storage, new FileReceiverServer.Listener() {
            @Override
            public void onReceived(final FileReceiverServer.Received r) {
                synchronized (received) {
                    received.add(r);
                    while (received.size() > 50) {
                        received.remove(0);
                    }
                }
                AppLog.i("Получен файл: " + r.where + " (" + r.size + " байт)");
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        UiListener u = ui;
                        if (u != null) {
                            u.onReceived(r);
                        }
                    }
                });
            }

            @Override
            public void onFailed(String name, String reason) {
                AppLog.i("Ошибка приёма " + name + ": " + reason);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        UiListener u = ui;
                        if (u != null) {
                            u.onChanged();
                        }
                    }
                });
            }
        }, new FileReceiverServer.Page() {
            @Override
            public byte[] html() {
                return page();
            }
        }, token);
        try {
            int p = server.start(new int[]{8080, 8081, 8082, 8083, 8084, 8085, 0});
            AppLog.i("Сервер запущен, порт " + p);
            return true;
        } catch (IOException e) {
            AppLog.i("Не удалось запустить сервер: " + e);
            return false;
        }
    }

    synchronized void stop() {
        if (server != null && server.isRunning()) {
            server.stop();
            AppLog.i("Сервер остановлен");
        }
    }

    synchronized boolean isRunning() {
        return server != null && server.isRunning();
    }

    synchronized int port() {
        return server == null ? 0 : server.port();
    }

    List<FileReceiverServer.Received> snapshot() {
        synchronized (received) {
            return new ArrayList<FileReceiverServer.Received>(received);
        }
    }

    static boolean isApk(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }
}
