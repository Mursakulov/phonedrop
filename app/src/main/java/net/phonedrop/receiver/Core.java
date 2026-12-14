package net.phonedrop.receiver;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Process-wide state: the server, the access token, the list of received files, the list of files
 * prepared for sending to the phone, and the "something went wrong" record behind the red Diagnostics button.
 */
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
    private final List<FileReceiverServer.Outgoing> outgoing = new ArrayList<FileReceiverServer.Outgoing>();
    private final List<String> outgoingKeys = new ArrayList<String>();
    private final List<String> errors = new ArrayList<String>();
    private int nextId = 1;
    private boolean startFailed;
    private boolean userStopped = true; // "not started yet" counts as stopped by choice, not as a failure
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile UiListener ui;
    private byte[] pageBytes;
    private byte[] sendPageBytes;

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

    /** True if this screen is the one currently registered for updates (the newest screen that took over). */
    boolean ownsUi(UiListener l) {
        return ui == l;
    }

    /** The screen currently registered for updates, or null. */
    UiListener currentUi() {
        return ui;
    }

    private void notifyChanged() {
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

    // ------------------------------------------------------------------ pages

    private byte[] loadAsset(String name) {
        try {
            InputStream in = app.getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                bo.write(b, 0, n);
            }
            in.close();
            return bo.toString("UTF-8")
                    .replace("{{DEST}}", "Download/" + Storage.SUBDIR)
                    .replace("{{ABOUT}}", About.line(app))
                    .getBytes("UTF-8");
        } catch (IOException e) {
            AppLog.i(name + " not readable: " + e);
            return "<h3>page missing</h3>".getBytes();
        }
    }

    private synchronized byte[] page() {
        if (pageBytes == null) {
            pageBytes = loadAsset("index.html");
        }
        return pageBytes;
    }

    private synchronized byte[] sendPage() {
        if (sendPageBytes == null) {
            sendPageBytes = loadAsset("send.html");
        }
        return sendPageBytes;
    }

    // ------------------------------------------------------------------ server

    synchronized boolean start() {
        if (server != null && server.isRunning()) {
            return true;
        }
        userStopped = false;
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
                noteError("receive " + name + ": " + reason);
                notifyChanged();
            }

            @Override
            public void onSent(String name, long bytes) {
                AppLog.i("Отдан телефону: " + name + " (" + bytes + " байт)");
                notifyChanged();
            }

            @Override
            public void onSendFailed(String name, String reason) {
                AppLog.i("Ошибка отдачи " + name + ": " + reason);
                noteError("send " + name + ": " + reason);
                notifyChanged();
            }
        }, new FileReceiverServer.Page() {
            @Override
            public byte[] html() {
                return page();
            }
        }, new FileReceiverServer.Page() {
            @Override
            public byte[] html() {
                return sendPage();
            }
        }, new FileReceiverServer.Outbox() {
            @Override
            public List<FileReceiverServer.Outgoing> list() {
                return outgoingSnapshot();
            }

            @Override
            public FileReceiverServer.Outgoing find(String id) {
                synchronized (outgoing) {
                    for (FileReceiverServer.Outgoing o : outgoing) {
                        if (o.id.equals(id)) {
                            return o;
                        }
                    }
                }
                return null;
            }
        }, token);
        try {
            int p = server.start(new int[]{8080, 8081, 8082, 8083, 8084, 8085, 0});
            startFailed = false;
            AppLog.i("Сервер запущен, порт " + p);
            return true;
        } catch (IOException e) {
            startFailed = true;
            AppLog.i("Не удалось запустить сервер: " + e);
            noteError("server start: " + e);
            return false;
        }
    }

    /** Stops the server because the user asked for it (Dayandır) or the screen was closed. */
    synchronized void stop() {
        userStopped = true;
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

    // ------------------------------------------------------------------ errors (red Diagnostics button)

    private void noteError(String s) {
        synchronized (errors) {
            errors.add(s);
            while (errors.size() > 20) {
                errors.remove(0);
            }
        }
    }

    /** Errors of past transfers since the user last opened Diagnostics. */
    boolean hasTransferErrors() {
        synchronized (errors) {
            return !errors.isEmpty();
        }
    }

    List<String> errorsSnapshot() {
        synchronized (errors) {
            return new ArrayList<String>(errors);
        }
    }

    /** Called when the user opens Diagnostics: the problem has been looked at. */
    void ackErrors() {
        synchronized (errors) {
            errors.clear();
        }
    }

    /**
     * True if the screen should show Diagnostics in red: transfer errors, the server did not start or died
     * on its own, or there is no network address to show. (Approved definition of "error", 12.12.2026.)
     */
    synchronized boolean hasProblem(boolean noAddress) {
        if (hasTransferErrors() || noAddress || startFailed) {
            return true;
        }
        return !userStopped && (server == null || !server.isRunning());
    }

    synchronized boolean startFailed() {
        return startFailed;
    }

    // ------------------------------------------------------------------ received files

    List<FileReceiverServer.Received> snapshot() {
        synchronized (received) {
            return new ArrayList<FileReceiverServer.Received>(received);
        }
    }

    static boolean isApk(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    // ------------------------------------------------------------------ files prepared for the phone

    List<FileReceiverServer.Outgoing> outgoingSnapshot() {
        synchronized (outgoing) {
            return new ArrayList<FileReceiverServer.Outgoing>(outgoing);
        }
    }

    boolean isOutgoing(String key) {
        synchronized (outgoing) {
            return outgoingKeys.contains(key);
        }
    }

    private void addOutgoing(String key, String name, long size, String mime,
                             FileReceiverServer.Opener opener) {
        synchronized (outgoing) {
            if (outgoingKeys.contains(key)) {
                return;
            }
            String id = String.valueOf(nextId++);
            outgoing.add(new FileReceiverServer.Outgoing(id, FileReceiverServer.sanitizeName(name), size,
                    mime, opener));
            outgoingKeys.add(key);
        }
        AppLog.i("К отправке: " + name + " (" + size + " байт)");
        notifyChanged();
    }

    void removeOutgoing(String id) {
        synchronized (outgoing) {
            for (int i = 0; i < outgoing.size(); i++) {
                if (outgoing.get(i).id.equals(id)) {
                    outgoing.remove(i);
                    outgoingKeys.remove(i);
                    break;
                }
            }
        }
        notifyChanged();
    }

    void removeOutgoingByKey(String key) {
        synchronized (outgoing) {
            int i = outgoingKeys.indexOf(key);
            if (i >= 0) {
                outgoing.remove(i);
                outgoingKeys.remove(i);
            }
        }
        notifyChanged();
    }

    void clearOutgoing() {
        synchronized (outgoing) {
            outgoing.clear();
            outgoingKeys.clear();
        }
        notifyChanged();
    }

    private static String mimeOfName(String name) {
        return Storage.mimeOf(name);
    }

    void addFile(final File f) {
        addOutgoing("f:" + f.getAbsolutePath(), f.getName(), f.length(), mimeOfName(f.getName()),
                new FileReceiverServer.Opener() {
                    @Override
                    public InputStream open() throws IOException {
                        return new FileInputStream(f);
                    }
                });
    }

    /** A content:// Uri (system picker, MediaStore, or a file shared from another app). */
    void addUri(final Uri uri, String fallbackName, String mimeHint) {
        String name = null;
        long size = -1;
        Cursor c = null;
        try {
            c = app.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null);
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) {
                    name = c.getString(ni);
                }
                if (si >= 0 && !c.isNull(si)) {
                    size = c.getLong(si);
                }
            }
        } catch (RuntimeException e) {
            AppLog.i("cannot query " + uri + ": " + e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        if (name == null || name.length() == 0) {
            name = uri.getLastPathSegment();
        }
        if (name == null || name.length() == 0) {
            name = fallbackName;
        }
        String mime = mimeHint;
        if (mime == null || mime.length() == 0 || "*/*".equals(mime)) {
            mime = mimeOfName(name);
        }
        addOutgoing("u:" + uri, name, size, mime, new FileReceiverServer.Opener() {
            @Override
            public InputStream open() throws IOException {
                InputStream in = app.getContentResolver().openInputStream(uri);
                if (in == null) {
                    throw new IOException("openInputStream returned null");
                }
                return in;
            }
        });
    }

    /** Shared text becomes a small .txt file. */
    void addText(String text) {
        final byte[] data;
        try {
            data = text.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return;
        }
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
        addOutgoing("t:" + System.nanoTime(), "text-" + stamp + ".txt", data.length, "text/plain; charset=utf-8",
                new FileReceiverServer.Opener() {
                    @Override
                    public InputStream open() {
                        return new ByteArrayInputStream(data);
                    }
                });
    }
}
