package net.phonedrop.receiver;

import android.annotation.TargetApi;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Saves received files into Download/Phone.
 * Android 10+ : MediaStore (no storage permission needed).
 * Android 5-9 : plain files (needs WRITE_EXTERNAL_STORAGE); if that is missing, falls back to
 *               the app's own external folder so the file is never lost.
 */
final class Storage implements FileReceiverServer.Sink {

    static final String SUBDIR = "Phone";

    private final Context ctx;

    Storage(Context c) {
        ctx = c.getApplicationContext();
    }

    @Override
    public FileReceiverServer.Session open(String name, long length) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            return openMediaStore(name);
        }
        return openLegacy(name);
    }

    private static final class Counting extends FilterOutputStream {
        long count;

        Counting(OutputStream o) {
            super(o);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }
    }

    // ------------------------------------------------------------ Android 10+

    @TargetApi(29)
    private FileReceiverServer.Session openMediaStore(final String name) throws IOException {
        final ContentResolver cr = ctx.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name));
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + SUBDIR);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        final Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) {
            throw new IOException("MediaStore insert returned null");
        }
        OutputStream raw;
        try {
            raw = cr.openOutputStream(uri);
        } catch (IOException | RuntimeException e) {
            cr.delete(uri, null, null);
            throw e;
        }
        if (raw == null) {
            cr.delete(uri, null, null);
            throw new IOException("cannot open output stream");
        }
        final Counting os = new Counting(raw);
        return new FileReceiverServer.Session() {
            @Override
            public OutputStream out() {
                return os;
            }

            @Override
            public FileReceiverServer.Received commit() throws IOException {
                os.close();
                ContentValues d = new ContentValues();
                d.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(uri, d, null, null);
                String shown = displayName(cr, uri, name);
                return new FileReceiverServer.Received(shown, os.count,
                        "Download/" + SUBDIR + "/" + shown, uri);
            }

            @Override
            public void abort() {
                try {
                    os.close();
                } catch (IOException ignored) {
                    // ignore
                }
                try {
                    cr.delete(uri, null, null);
                } catch (RuntimeException ignored) {
                    // ignore
                }
            }
        };
    }

    private static String displayName(ContentResolver cr, Uri uri, String fallback) {
        Cursor c = null;
        try {
            c = cr.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String s = c.getString(0);
                if (s != null && s.length() > 0) {
                    return s;
                }
            }
        } catch (RuntimeException ignored) {
            // use fallback
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return fallback;
    }

    // ------------------------------------------------------------ Android 5-9

    private FileReceiverServer.Session openLegacy(String name) throws IOException {
        File dir = null;
        String label = "Download/" + SUBDIR;
        if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            File base = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUBDIR);
            if ((base.isDirectory() || base.mkdirs()) && base.canWrite()) {
                dir = base;
            }
        }
        if (dir == null) {
            File ext = ctx.getExternalFilesDir(null);
            if (ext == null) {
                throw new IOException("no writable storage (storage permission missing?)");
            }
            File d = new File(ext, SUBDIR);
            if (!d.isDirectory() && !d.mkdirs()) {
                throw new IOException("cannot create " + d);
            }
            dir = d;
            label = d.getAbsolutePath();
            AppLog.i("Нет доступа к Download/Phone, сохраняю в " + label);
        }
        final File target = uniqueFile(dir, name);
        final File part = new File(dir, target.getName() + ".part");
        final Counting os = new Counting(new FileOutputStream(part));
        final String shownLabel = label;
        return new FileReceiverServer.Session() {
            @Override
            public OutputStream out() {
                return os;
            }

            @Override
            public FileReceiverServer.Received commit() throws IOException {
                os.close();
                if (!part.renameTo(target)) {
                    part.delete();
                    throw new IOException("rename failed");
                }
                MediaScannerConnection.scanFile(ctx, new String[]{target.getAbsolutePath()}, null, null);
                Uri handle = Build.VERSION.SDK_INT >= 24
                        ? FilesProvider.uriFor(ctx, target)
                        : Uri.fromFile(target);
                return new FileReceiverServer.Received(target.getName(), os.count,
                        shownLabel + "/" + target.getName(), handle);
            }

            @Override
            public void abort() {
                try {
                    os.close();
                } catch (IOException ignored) {
                    // ignore
                }
                part.delete();
            }
        };
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) {
            return f;
        }
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        for (int i = 1; i < 1000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) {
                return f;
            }
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    static String mimeOf(String name) {
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        if ("apk".equals(ext)) {
            return "application/vnd.android.package-archive";
        }
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m != null ? m : "application/octet-stream";
    }
}
