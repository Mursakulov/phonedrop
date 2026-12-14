package net.phonedrop.receiver;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.util.DisplayMetrics;

import java.io.File;
import java.util.List;
import java.util.Locale;

/** Builds a plain-text report a user can send to the developer. */
final class Diagnostics {
    private Diagnostics() {
    }

    static String build(Context ctx, Core core) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== Phone Drop diagnostics ===\n");
        sb.append("App: ").append(versionName(ctx)).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")");
        if (Build.VERSION.SDK_INT >= 23) {
            sb.append(", security patch ").append(Build.VERSION.SECURITY_PATCH);
        }
        sb.append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(" / ").append(Build.BRAND).append(" / ")
                .append(Build.MODEL).append(" / ").append(Build.DEVICE).append(" / ").append(Build.PRODUCT).append('\n');
        sb.append("Hardware: ").append(Build.HARDWARE).append(", build: ").append(Build.DISPLAY).append('\n');
        sb.append("ABI: ");
        String[] abis = Build.SUPPORTED_ABIS;
        for (int i = 0; i < abis.length; i++) {
            sb.append(i > 0 ? "," : "").append(abis[i]);
        }
        sb.append('\n');
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        sb.append("Screen: ").append(dm.widthPixels).append("x").append(dm.heightPixels)
                .append(" @").append(dm.densityDpi).append("dpi, locale ").append(Locale.getDefault()).append('\n');
        sb.append("Status bar height (system): ").append(TopInset.statusBarHeight(ctx)).append(" px\n");
        sb.append("Top inset applied: ").append(TopInset.last()).append('\n');

        sb.append("\n-- Network --\n");
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            sb.append("Active network: ").append(ni == null ? "none" : ni.getTypeName() + " connected=" + ni.isConnected()).append('\n');
        } catch (RuntimeException e) {
            sb.append("Active network: error ").append(e).append('\n');
        }
        List<NetUtil.Addr> addrs = NetUtil.candidates();
        if (addrs.isEmpty()) {
            sb.append("IPv4 addresses: none\n");
        }
        for (NetUtil.Addr a : addrs) {
            sb.append("IPv4: ").append(a.ip).append("  (").append(a.iface).append(", score ").append(a.score).append(")\n");
        }

        sb.append("\n-- Server --\n");
        sb.append("Running: ").append(core.isRunning()).append(", port ").append(core.port())
                .append(", start failed: ").append(core.startFailed()).append('\n');
        List<String> errs = core.errorsSnapshot();
        sb.append("Transfer errors since last look: ").append(errs.size()).append('\n');
        for (String e : errs) {
            sb.append("  ").append(e).append('\n');
        }

        sb.append("\n-- Permissions / storage --\n");
        if (Build.VERSION.SDK_INT >= 29) {
            sb.append("Storage permission: not needed (MediaStore)\n");
        } else if (Build.VERSION.SDK_INT >= 23) {
            boolean g = ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
            sb.append("WRITE_EXTERNAL_STORAGE granted: ").append(g).append('\n');
            boolean r = ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
            sb.append("READ_EXTERNAL_STORAGE granted: ").append(r).append('\n');
        } else {
            sb.append("WRITE_EXTERNAL_STORAGE: granted at install (SDK < 23)\n");
        }
        if (Build.VERSION.SDK_INT >= 26) {
            sb.append("Install unknown apps allowed: ").append(ctx.getPackageManager().canRequestPackageInstalls()).append('\n');
        } else {
            sb.append("Install unknown apps: global setting (SDK < 26)\n");
        }
        sb.append("External storage state: ").append(Environment.getExternalStorageState()).append('\n');
        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File base = new File(dl, Storage.SUBDIR);
        sb.append("Download dir: ").append(dl.getPath()).append(" exists=").append(dl.exists()).append('\n');
        sb.append("Download/").append(Storage.SUBDIR).append(": exists=").append(base.exists())
                .append(" canWrite=").append(base.canWrite()).append('\n');
        try {
            StatFs fs = new StatFs((dl.exists() ? dl : Environment.getExternalStorageDirectory()).getPath());
            sb.append("Free space: ").append(fs.getAvailableBytes() / (1024 * 1024)).append(" MB\n");
        } catch (RuntimeException e) {
            sb.append("Free space: unknown (").append(e).append(")\n");
        }
        File ext = ctx.getExternalFilesDir(null);
        sb.append("App external dir: ").append(ext == null ? "null" : ext.getPath()).append('\n');

        sb.append("\n-- File picker / volumes --\n");
        appendResolvers(sb, ctx, "ACTION_OPEN_DOCUMENT", new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE));
        appendResolvers(sb, ctx, "ACTION_GET_CONTENT", new Intent(Intent.ACTION_GET_CONTENT)
                .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE));
        File prim = Environment.getExternalStorageDirectory();
        sb.append("Primary storage: ").append(prim == null ? "null" : prim.getPath())
                .append(prim != null ? " canRead=" + prim.canRead() : "").append('\n');
        List<File> vols = BrowseActivity.externalVolumes(ctx);
        sb.append("Other volumes: ").append(vols.size()).append('\n');
        for (File v : vols) {
            sb.append("  ").append(v.getPath()).append(" canRead=").append(v.canRead()).append('\n');
        }
        File[] st = null;
        try {
            st = new File("/storage").listFiles();
        } catch (SecurityException e) {
            sb.append("/storage: ").append(e).append('\n');
        }
        sb.append("/storage entries: ");
        if (st == null) {
            sb.append("not listable");
        } else {
            for (int i = 0; i < st.length; i++) {
                sb.append(i > 0 ? ", " : "").append(st[i].getName()).append(st[i].canRead() ? "" : " (no read)");
            }
        }
        sb.append('\n');

        sb.append("\n-- Received files (").append(core.snapshot().size()).append(") --\n");
        for (FileReceiverServer.Received r : core.snapshot()) {
            sb.append(r.where).append("  ").append(r.size).append(" B\n");
        }

        List<FileReceiverServer.Outgoing> outs = core.outgoingSnapshot();
        sb.append("\n-- Prepared for sending (").append(outs.size()).append(") --\n");
        for (FileReceiverServer.Outgoing o : outs) {
            sb.append(o.name).append("  ").append(o.size).append(" B  ").append(o.mime).append('\n');
        }

        sb.append("\n-- Log --\n");
        sb.append(AppLog.dump(150));
        return sb.toString();
    }

    /** Which apps answer a "pick a file" request on this device (the head unit may have none that works). */
    private static void appendResolvers(StringBuilder sb, Context ctx, String label, Intent intent) {
        sb.append(label).append(" handlers: ");
        try {
            List<ResolveInfo> l = ctx.getPackageManager().queryIntentActivities(intent, 0);
            if (l == null || l.isEmpty()) {
                sb.append("none");
            } else {
                for (int i = 0; i < l.size(); i++) {
                    ActivityInfo ai = l.get(i).activityInfo;
                    sb.append(i > 0 ? "; " : "").append(ai.packageName).append('/').append(ai.name);
                }
            }
        } catch (RuntimeException e) {
            sb.append("error ").append(e);
        }
        sb.append('\n');
    }

    private static String versionName(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }
}
