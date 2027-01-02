package app.flashbrowser;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Implements NPN_GetURL(Notify)/NPN_PostURL(Notify) for Flash: SWF files, URLLoader,
 * NetConnection (AMF) gateway calls, images, sounds... Shares cookies with the WebView.
 */
final class NetworkLoader {
    private static final String TAG = FlashNative.TAG;
    private static final int CHUNK = 64 * 1024;
    private static final long MAX_PENDING = 8L * 1024 * 1024;

    private final FlashRuntime runtime;
    private final ExecutorService pool = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "FlashNet");
        t.setDaemon(true);
        return t;
    });
    private final Set<Long> cancelled = ConcurrentHashMap.newKeySet();

    NetworkLoader(FlashRuntime runtime) {
        this.runtime = runtime;
    }

    /** Game files the app has itself (the APK / unpacked game): served without going through the game server. */
    public interface LocalFiles {
        /** The file for this URL, or null when it isn't one of the game's static files. */
        InputStream open(String url) throws IOException;
    }

    /** Set by the game activity; null = every request goes to the network. */
    public static volatile LocalFiles localFiles;

    void cancel(long token) {
        cancelled.add(token);
    }

    void start(int instanceId, long token, String url, String method, String headers,
               byte[] body) {
        String base = runtime.pageUrl(instanceId);
        pool.execute(() -> {
            try {
                run(token, resolve(base, url), method, headers, body, base);
            } catch (Throwable t) {
                Log.w(TAG, "request " + url + " failed: " + t);
                FlashNative.nativeStreamEnd(token, FlashNative.NPRES_NETWORK_ERR);
            } finally {
                cancelled.remove(token);
            }
        });
    }

    static String resolve(String base, String url) {
        try {
            if (base == null || base.isEmpty()) return url;
            return URI.create(base).resolve(url.replace(" ", "%20")).toString();
        } catch (Exception e) {
            return url;
        }
    }

    private void run(long token, String url, String method, String headers, byte[] body,
                     String referer) throws IOException {
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        switch (scheme) {
            case "http":
            case "https":
                http(token, url, method, headers, body, referer);
                break;
            case "file":
                deliver(token, url, guessMime(url), new java.io.File(uri.getPath()).length(), 0,
                        "", new FileInputStream(uri.getPath()));
                break;
            case "content": {
                Context c = runtime.flashContext();
                InputStream in = c.getContentResolver().openInputStream(uri);
                if (in == null) throw new IOException("cannot open " + url);
                String mime = c.getContentResolver().getType(uri);
                deliver(token, url, mime != null ? mime : guessMime(url), -1, 0, "", in);
                break;
            }
            case "data":
                data(token, url);
                break;
            default:
                throw new IOException("unsupported scheme: " + scheme);
        }
    }

    private void http(long token, String url, String method, String headers, byte[] body,
                      String referer) throws IOException {
        LocalFiles local = localFiles;
        if (local != null && "GET".equals(method)) {
            InputStream in = local.open(url);
            if (in != null) {
                String mime = guessMime(url);
                deliver(token, url, mime, -1, 0, "HTTP/1.1 200 OK\r\nContent-Type: " + mime + "\r\n", in);
                return;
            }
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(30000);
        c.setReadTimeout(120000);
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", runtime.userAgent());
        c.setRequestProperty("Accept", "*/*");
        if (referer != null && referer.startsWith("http")) c.setRequestProperty("Referer", referer);
        String cookie = CookieManager.getInstance().getCookie(url);
        if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        if (headers != null) {
            for (String line : headers.split("\r\n")) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    c.setRequestProperty(line.substring(0, colon).trim(),
                            line.substring(colon + 1).trim());
                }
            }
        }
        if ("POST".equals(method)) {
            byte[] b = body != null ? body : new byte[0];
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(b.length);
            if (c.getRequestProperty("Content-Type") == null) {
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            }
            try (OutputStream os = c.getOutputStream()) {
                os.write(b);
            }
        }

        int status = c.getResponseCode();
        storeCookies(url, c.getHeaderFields());
        if (status >= 400) {
            Log.w(TAG, method + " " + url + " -> HTTP " + status);
            c.disconnect();
            FlashNative.nativeStreamEnd(token, FlashNative.NPRES_NETWORK_ERR);
            return;
        }
        StringBuilder hdr = new StringBuilder("HTTP/1.1 ").append(status).append(' ')
                .append(c.getResponseMessage() == null ? "" : c.getResponseMessage()).append("\r\n");
        for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
            if (e.getKey() == null) continue;
            for (String v : e.getValue()) hdr.append(e.getKey()).append(": ").append(v).append("\r\n");
        }
        String mime = c.getContentType();
        if (mime != null && mime.contains(";")) mime = mime.substring(0, mime.indexOf(';')).trim();
        if (mime == null || mime.isEmpty()) mime = guessMime(url);
        InputStream in = c.getInputStream();
        deliver(token, c.getURL().toString(), mime, c.getContentLengthLong(), c.getLastModified(),
                hdr.toString(), in);
        c.disconnect();
    }

    private void data(long token, String url) throws IOException {
        int comma = url.indexOf(',');
        if (comma < 0) throw new IOException("bad data: URL");
        String meta = url.substring(5, comma);
        String payload = url.substring(comma + 1);
        byte[] bytes = meta.endsWith(";base64")
                ? Base64.decode(payload, Base64.DEFAULT)
                : URLDecoder.decode(payload, "UTF-8").getBytes(StandardCharsets.UTF_8);
        String mime = meta.replace(";base64", "");
        deliver(token, url, mime.isEmpty() ? "text/plain" : mime, bytes.length, 0, "",
                new ByteArrayInputStream(bytes));
    }

    private void deliver(long token, String finalUrl, String mime, long length, long lastModified,
                         String headers, InputStream in) throws IOException {
        FlashNative.nativeStreamStart(token, finalUrl, mime, length, lastModified, headers);
        byte[] buf = new byte[CHUNK];
        boolean aborted = false;
        try (InputStream is = in) {
            int n;
            while ((n = is.read(buf)) > 0) {
                if (cancelled.contains(token)) {
                    aborted = true;
                    break;
                }
                long pending = FlashNative.nativeStreamData(token, buf, n);
                // Back-pressure: don't buffer unbounded data if Flash consumes slowly.
                while (pending > MAX_PENDING && !cancelled.contains(token)) {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        aborted = true;
                        break;
                    }
                    pending = FlashNative.nativePendingBytes();
                }
                if (aborted || cancelled.contains(token)) {
                    aborted = true;
                    break;
                }
            }
        }
        FlashNative.nativeStreamEnd(token, aborted ? FlashNative.NPRES_USER_BREAK
                                                   : FlashNative.NPRES_DONE);
    }

    private static void storeCookies(String url, Map<String, List<String>> headers) {
        CookieManager cm = CookieManager.getInstance();
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie")) {
                for (String v : e.getValue()) cm.setCookie(url, v);
            }
        }
    }

    static String guessMime(String url) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(url);
        if ("swf".equalsIgnoreCase(ext)) return "application/x-shockwave-flash";
        String m = ext == null ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m != null ? m : "application/octet-stream";
    }
}
