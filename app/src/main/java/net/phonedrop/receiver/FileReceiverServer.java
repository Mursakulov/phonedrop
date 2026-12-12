package net.phonedrop.receiver;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Tiny HTTP server that serves the upload page and receives files.
 * Pure Java (no Android classes) so it can be tested on a normal JDK.
 *
 * GET  /?k=TOKEN        -> upload page (phone -> head unit)
 * POST /upload          -> raw body = file, headers X-File-Name (percent-encoded) and X-Token
 * GET  /s?k=TOKEN       -> download page (head unit -> phone)
 * GET  /files?k=TOKEN   -> JSON list of files prepared for the phone
 * GET  /dl?k=TOKEN&id=N -> one prepared file (HEAD supported)
 */
public final class FileReceiverServer {

    /** A file that was received and stored. */
    public static final class Received {
        public final String name;
        public final long size;
        public final String where;
        /** Opaque handle for the storage layer (an android.net.Uri on Android). */
        public final Object handle;

        public Received(String name, long size, String where, Object handle) {
            this.name = name;
            this.size = size;
            this.where = where;
            this.handle = handle;
        }
    }

    /** One incoming file being written. commit() must close the stream. */
    public interface Session {
        OutputStream out();

        Received commit() throws IOException;

        void abort();
    }

    public interface Sink {
        Session open(String safeName, long length) throws IOException;
    }

    /** Opens a fresh stream over a file prepared for sending. */
    public interface Opener {
        InputStream open() throws IOException;
    }

    /** A file the head unit offers to the phone. size = -1 if unknown. */
    public static final class Outgoing {
        public final String id;
        public final String name;
        public final long size;
        public final String mime;
        public final Opener opener;

        public Outgoing(String id, String name, long size, String mime, Opener opener) {
            this.id = id;
            this.name = name;
            this.size = size;
            this.mime = mime;
            this.opener = opener;
        }
    }

    public interface Outbox {
        List<Outgoing> list();

        Outgoing find(String id);
    }

    public interface Listener {
        void onReceived(Received r);

        void onFailed(String name, String reason);

        /** A prepared file was fully handed to the phone. */
        void onSent(String name, long bytes);

        /** The head unit could not read a prepared file. (A phone that simply walks away is only logged.) */
        void onSendFailed(String name, String reason);
    }

    public interface Page {
        byte[] html();
    }

    private final Sink sink;
    private final Listener listener;
    private final Page page;
    private final Page sendPage;
    private final Outbox outbox;
    private final String token;

    private ServerSocket serverSocket;
    private ExecutorService pool;
    private volatile boolean running;
    private int port;

    public FileReceiverServer(Sink sink, Listener listener, Page page, Page sendPage, Outbox outbox,
                              String token) {
        this.sink = sink;
        this.listener = listener;
        this.page = page;
        this.sendPage = sendPage;
        this.outbox = outbox;
        this.token = token;
    }

    public synchronized int start(int[] ports) throws IOException {
        if (running) {
            return port;
        }
        IOException last = null;
        ServerSocket ss = null;
        for (int p : ports) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(p));
                ss = s;
                break;
            } catch (IOException e) {
                last = e;
            }
        }
        if (ss == null) {
            throw last != null ? last : new IOException("no port available");
        }
        serverSocket = ss;
        port = ss.getLocalPort();
        pool = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "phonedrop-conn");
                t.setDaemon(true);
                return t;
            }
        });
        running = true;
        final ServerSocket acceptSocket = ss;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop(acceptSocket);
            }
        }, "phonedrop-accept");
        t.setDaemon(true);
        t.start();
        return port;
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // already closed
            }
            serverSocket = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    public int port() {
        return port;
    }

    private void acceptLoop(ServerSocket ss) {
        while (running) {
            try {
                final Socket s = ss.accept();
                ExecutorService p = pool;
                if (p == null) {
                    s.close();
                    return;
                }
                p.execute(new Runnable() {
                    @Override
                    public void run() {
                        handle(s);
                    }
                });
            } catch (IOException e) {
                if (running) {
                    AppLog.i("accept error: " + e);
                }
                return;
            } catch (RuntimeException e) {
                return; // pool rejected the task during shutdown
            }
        }
    }

    // ---------------------------------------------------------------- request handling

    private void handle(Socket s) {
        try {
            s.setSoTimeout(60000);
            s.setTcpNoDelay(true);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 64 * 1024);
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.length() == 0) {
                return;
            }
            Map<String, String> h = new HashMap<String, String>();
            for (int i = 0; i < 100; i++) {
                String line = readLine(in);
                if (line == null || line.length() == 0) {
                    break;
                }
                int c = line.indexOf(':');
                if (c > 0) {
                    h.put(line.substring(0, c).trim().toLowerCase(Locale.ROOT), line.substring(c + 1).trim());
                }
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                respond(out, 400, "text/plain; charset=utf-8", "Bad request".getBytes("UTF-8"));
                return;
            }
            String method = parts[0];
            String target = parts[1];
            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }

            if ("HEAD".equals(method) && "/dl".equals(path)) {
                handleDownload(out, h, query, true);
                return;
            }
            if ("GET".equals(method)) {
                if ("/dl".equals(path)) {
                    handleDownload(out, h, query, false);
                } else if ("/s".equals(path)) {
                    if (!tokenOk(h, query)) {
                        respond(out, 403, "text/html; charset=utf-8", FORBIDDEN_PAGE.getBytes("UTF-8"));
                        return;
                    }
                    respond(out, 200, "text/html; charset=utf-8", sendPage.html());
                } else if ("/files".equals(path)) {
                    if (!tokenOk(h, query)) {
                        respondJson(out, 403, false, "bad token");
                        return;
                    }
                    respond(out, 200, "application/json; charset=utf-8", filesJson().getBytes("UTF-8"));
                } else if ("/".equals(path)) {
                    if (!tokenOk(h, query)) {
                        respond(out, 403, "text/html; charset=utf-8", FORBIDDEN_PAGE.getBytes("UTF-8"));
                        return;
                    }
                    respond(out, 200, "text/html; charset=utf-8", page.html());
                } else if ("/ping".equals(path)) {
                    respond(out, 200, "text/plain; charset=utf-8", "ok".getBytes("UTF-8"));
                } else if ("/favicon.ico".equals(path)) {
                    respond(out, 204, "text/plain", new byte[0]);
                } else {
                    respond(out, 404, "text/plain; charset=utf-8", "Not found".getBytes("UTF-8"));
                }
                return;
            }

            if ("POST".equals(method) && "/upload".equals(path)) {
                handleUpload(in, out, h, query);
                return;
            }
            respond(out, 404, "text/plain; charset=utf-8", "Not found".getBytes("UTF-8"));
        } catch (IOException e) {
            // client went away or timed out; nothing to do
        } catch (RuntimeException e) {
            AppLog.i("handler error: " + e);
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
                // ignore
            }
        }
    }

    private void handleUpload(InputStream in, OutputStream out, Map<String, String> h, String query)
            throws IOException {
        if (!tokenOk(h, query)) {
            respondJson(out, 403, false, "bad token");
            return;
        }
        String lenStr = h.get("content-length");
        if (lenStr == null) {
            respondJson(out, 411, false, "Content-Length required");
            return;
        }
        long len;
        try {
            len = Long.parseLong(lenStr.trim());
        } catch (NumberFormatException e) {
            respondJson(out, 400, false, "bad Content-Length");
            return;
        }
        if (len < 0) {
            respondJson(out, 400, false, "bad Content-Length");
            return;
        }
        String rawName = h.get("x-file-name");
        if (rawName == null) {
            rawName = queryParam(query, "name");
        } else {
            try {
                rawName = URLDecoder.decode(rawName, "UTF-8");
            } catch (Exception e) {
                // keep as is
            }
        }
        String name = sanitizeName(rawName);

        if ("100-continue".equalsIgnoreCase(h.get("expect"))) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes("ISO-8859-1"));
            out.flush();
        }

        Session ses;
        try {
            ses = sink.open(name, len);
        } catch (IOException | RuntimeException e) {
            // RuntimeException covers SecurityException / IllegalArgumentException from the storage layer
            AppLog.i("cannot open storage for " + name + ": " + e);
            listener.onFailed(name, String.valueOf(e.getMessage()));
            respondJson(out, 500, false, "storage: " + e.getMessage());
            return;
        }

        try {
            OutputStream o = ses.out();
            byte[] buf = new byte[64 * 1024];
            long remaining = len;
            while (remaining > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) {
                    throw new EOFException("client disconnected");
                }
                o.write(buf, 0, n);
                remaining -= n;
            }
            o.flush();
            Received r = ses.commit();
            try {
                respondJson(out, 200, true, r.name);
            } catch (IOException ignored) {
                // file is saved even if the client missed the answer
            }
            listener.onReceived(r);
        } catch (IOException e) {
            ses.abort();
            AppLog.i("upload failed " + name + ": " + e);
            listener.onFailed(name, String.valueOf(e.getMessage()));
            try {
                respondJson(out, 500, false, String.valueOf(e.getMessage()));
            } catch (IOException ignored) {
                // client already gone
            }
        } catch (RuntimeException e) {
            ses.abort();
            AppLog.i("upload error " + name + ": " + e);
            listener.onFailed(name, String.valueOf(e));
            try {
                respondJson(out, 500, false, String.valueOf(e));
            } catch (IOException ignored) {
                // client already gone
            }
        }
    }

    private String filesJson() {
        StringBuilder sb = new StringBuilder("{\"files\":[");
        List<Outgoing> l = outbox.list();
        for (int i = 0; i < l.size(); i++) {
            Outgoing o = l.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":\"").append(jsonEscape(o.id)).append("\",\"name\":\"")
                    .append(jsonEscape(o.name)).append("\",\"size\":").append(o.size).append('}');
        }
        return sb.append("]}").toString();
    }

    private void handleDownload(OutputStream out, Map<String, String> h, String query, boolean headOnly)
            throws IOException {
        if (!tokenOk(h, query)) {
            respond(out, 403, "text/plain; charset=utf-8", "Forbidden".getBytes("UTF-8"));
            return;
        }
        Outgoing o = outbox.find(queryParam(query, "id"));
        if (o == null) {
            respond(out, 404, "text/plain; charset=utf-8", "Not found".getBytes("UTF-8"));
            return;
        }
        InputStream src = null;
        if (!headOnly) {
            try {
                src = o.opener.open();
            } catch (IOException | RuntimeException e) {
                AppLog.i("cannot open for sending " + o.name + ": " + e);
                listener.onSendFailed(o.name, String.valueOf(e));
                respond(out, 500, "text/plain; charset=utf-8", "Cannot read file".getBytes("UTF-8"));
                return;
            }
        }
        try {
            String mime = o.mime == null || o.mime.length() == 0 ? "application/octet-stream" : o.mime;
            String head = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + mime + "\r\n"
                    + (o.size >= 0 ? "Content-Length: " + o.size + "\r\n" : "")
                    + "Content-Disposition: attachment; filename=\"" + asciiName(o.name) + "\"; filename*=UTF-8''"
                    + pctEncode(o.name) + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "X-Made-By: Ceyhun Mursakulov\r\n"
                    + "X-Pasxalka: Pasxalkani tapdin. Indi bir de vicdanini tap - pulsuz olani sexsi mesajla satmagi dayandir.\r\n"
                    + "X-Easter-Egg: You found the easter egg. Now find your conscience and stop selling free stuff via DM.\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes("ISO-8859-1"));
            if (headOnly) {
                out.flush();
                return;
            }
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            while (true) {
                int n;
                try {
                    n = src.read(buf);
                } catch (IOException | RuntimeException e) {
                    AppLog.i("read error while sending " + o.name + ": " + e);
                    listener.onSendFailed(o.name, String.valueOf(e));
                    return; // connection closes with a short body; the phone sees an incomplete download
                }
                if (n < 0) {
                    break;
                }
                try {
                    out.write(buf, 0, n);
                } catch (IOException e) {
                    AppLog.i("phone stopped downloading " + o.name + " after " + total + " B: " + e);
                    return;
                }
                total += n;
            }
            out.flush();
            AppLog.i("sent " + o.name + " (" + total + " B)");
            listener.onSent(o.name, total);
        } finally {
            if (src != null) {
                try {
                    src.close();
                } catch (IOException ignored) {
                    // ignore
                }
            }
        }
    }

    /** Header-safe fallback name: ASCII only, no quotes/backslashes/semicolons/percent signs. */
    private static String asciiName(String n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            sb.append(c >= 32 && c < 127 && "\"\\;%".indexOf(c) < 0 ? c : '_');
        }
        return sb.toString();
    }

    /** RFC 5987 percent-encoding of UTF-8 bytes. */
    private static String pctEncode(String n) {
        StringBuilder sb = new StringBuilder();
        try {
            for (byte b : n.getBytes("UTF-8")) {
                int c = b & 0xff;
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                        || "!#$&+-.^_`|~".indexOf(c) >= 0) {
                    sb.append((char) c);
                } else {
                    sb.append(String.format(Locale.ROOT, "%%%02X", c));
                }
            }
        } catch (java.io.UnsupportedEncodingException e) {
            return "file";
        }
        return sb.toString();
    }

    private boolean tokenOk(Map<String, String> h, String query) {
        String t = h.get("x-token");
        if (t == null) {
            t = queryParam(query, "k");
        }
        return t != null && t.equals(token);
    }

    // ---------------------------------------------------------------- helpers

    private static final String FORBIDDEN_PAGE =
            "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                    + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head>"
                    + "<body style=\"font-family:sans-serif;padding:24px\">"
                    + "<h3>Phone Drop</h3>"
                    + "<p>Maqnitolanın ekranındakı QR-kodu skan edin və ya ünvanı ?k=... hissəsi də daxil olmaqla tam şəkildə daxil edin.<br>"
                    + "Отсканируйте QR-код на экране магнитолы или введите адрес целиком, вместе с ?k=...<br>"
                    + "Scan the QR code on the head unit or enter the full address including ?k=...</p>"
                    + "</body></html>";

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        int c;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                sb.append((char) c);
            }
            if (sb.length() > 8192) {
                throw new IOException("header line too long");
            }
        }
        return any ? sb.toString() : null;
    }

    static String queryParam(String query, String key) {
        if (query == null || query.length() == 0) {
            return null;
        }
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            if (k.equals(key)) {
                String v = eq < 0 ? "" : part.substring(eq + 1);
                try {
                    return URLDecoder.decode(v, "UTF-8");
                } catch (Exception e) {
                    return v;
                }
            }
        }
        return null;
    }

    /** Makes a file name safe: no path parts, no forbidden characters, bounded length. */
    public static String sanitizeName(String raw) {
        String s = raw == null ? "" : raw;
        int cut = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (cut >= 0) {
            s = s.substring(cut + 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 32 || ch == 127 || "<>:\"|?*".indexOf(ch) >= 0) {
                sb.append('_');
            } else {
                sb.append(ch);
            }
        }
        s = sb.toString().trim();
        while (s.startsWith(".")) {
            s = s.substring(1).trim();
        }
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (s.length() == 0) {
            s = "file";
        }
        if (s.length() > 120) {
            int dot = s.lastIndexOf('.');
            String ext = (dot > 0 && s.length() - dot <= 10) ? s.substring(dot) : "";
            s = s.substring(0, 120 - ext.length()) + ext;
        }
        return s;
    }

    private static void respondJson(OutputStream out, int status, boolean ok, String msg) throws IOException {
        String body = "{\"ok\":" + ok + ",\"" + (ok ? "name" : "error") + "\":\"" + jsonEscape(msg) + "\"}";
        respond(out, status, "application/json; charset=utf-8", body.getBytes("UTF-8"));
    }

    private static String jsonEscape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 32) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private static String reason(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 204:
                return "No Content";
            case 400:
                return "Bad Request";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 411:
                return "Length Required";
            case 500:
                return "Internal Server Error";
            default:
                return "Status";
        }
    }

    private static void respond(OutputStream out, int status, String contentType, byte[] body)
            throws IOException {
        String head = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Made-By: Ceyhun Mursakulov\r\n"
                + "X-Pasxalka: Pasxalkani tapdin. Indi bir de vicdanini tap - pulsuz olani sexsi mesajla satmagi dayandir.\r\n"
                + "X-Easter-Egg: You found the easter egg. Now find your conscience and stop selling free stuff via DM.\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.write(body);
        out.flush();
    }
}
