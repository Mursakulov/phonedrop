package net.phonedrop.receiver;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * Minimal read-only provider so the system package installer can read a received APK
 * on Android 7-9 (where file:// Uris are not allowed). Serves only files inside
 * Download/Phone or this app's own external files folder.
 */
public class FilesProvider extends ContentProvider {

    static Uri uriFor(Context c, File f) {
        return new Uri.Builder()
                .scheme("content")
                .authority(c.getPackageName() + ".files")
                .appendPath("f")
                .appendPath(f.getName())
                .appendQueryParameter("p", f.getAbsolutePath())
                .build();
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        String p = uri.getQueryParameter("p");
        if (p == null) {
            throw new FileNotFoundException("no path");
        }
        try {
            File f = new File(p);
            String canonical = f.getCanonicalPath();
            File dl = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    Storage.SUBDIR).getCanonicalFile();
            boolean ok = isInside(canonical, dl);
            if (!ok) {
                File ext = getContext().getExternalFilesDir(null);
                if (ext != null) {
                    ok = isInside(canonical, ext.getCanonicalFile());
                }
            }
            if (!ok) {
                throw new SecurityException("path not allowed");
            }
            if (!f.isFile()) {
                throw new FileNotFoundException(p);
            }
            return f;
        } catch (IOException e) {
            throw new FileNotFoundException(String.valueOf(e));
        }
    }

    private static boolean isInside(String canonicalPath, File dir) {
        String d = dir.getPath();
        return canonicalPath.equals(d) || canonicalPath.startsWith(d + File.separator);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolve(uri);
            String[] cols = projection != null ? projection
                    : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor c = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = f.getName();
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = f.length();
                }
            }
            c.addRow(row);
            return c;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        String n = uri.getLastPathSegment();
        if (n != null && n.toLowerCase(Locale.ROOT).endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        return "application/octet-stream";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
