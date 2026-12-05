package app.flashbrowser;

import android.content.Context;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Patterns;

import java.util.Locale;

/** Address-bar helpers: turn typed text into a URL and URLs into short display text. */
final class UrlUtil {
    private UrlUtil() {}

    /** Typed text -> URL to load. Text that does not look like an address becomes a search. */
    static String fixup(Context c, String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty()) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("about:") || lower.startsWith("data:") || lower.startsWith("javascript:")
                || lower.startsWith("file:") || lower.startsWith("content:")) {
            return s;
        }
        if (lower.matches("^[a-z][a-z0-9+.-]*://.*")) return s;
        if (s.contains(" ")) return BrowserPrefs.searchUrl(c, s);
        String hostPart = lower.split("[/?#]", 2)[0];
        String host = hostPart.replaceFirst(":\\d+$", "");
        boolean local = host.equals("localhost") || host.startsWith("127.") || host.startsWith("10.")
                || host.startsWith("192.168.") || host.matches("^172\\.(1[6-9]|2\\d|3[01])\\..*");
        if (local) return "http://" + s;
        if (Patterns.IP_ADDRESS.matcher(host).matches()) return "http://" + s;
        if (host.contains(".") && !host.endsWith(".") && host.matches("^[a-z0-9.-]+$")
                && Patterns.WEB_URL.matcher(s).matches()) {
            return "https://" + s;
        }
        return BrowserPrefs.searchUrl(c, s);
    }

    /** Short form for the address bar: no scheme, no "www.", no trailing slash. */
    static String display(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String s = url;
        if (s.startsWith("https://")) s = s.substring(8);
        else if (s.startsWith("http://")) s = s.substring(7);
        if (s.startsWith("www.")) s = s.substring(4);
        if (s.endsWith("/") && s.indexOf('/') == s.length() - 1) s = s.substring(0, s.length() - 1);
        return s;
    }

    static String host(String url) {
        if (TextUtils.isEmpty(url)) return "";
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h;
        } catch (RuntimeException e) {
            return "";
        }
    }

    static boolean isSecure(String url) {
        return url != null && url.startsWith("https://");
    }

    static boolean isWeb(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    /** First letter for a site tile: "example.com" -> "E". */
    static String letter(String title, String url) {
        String h = host(url);
        if (h.startsWith("www.")) h = h.substring(4);
        boolean numeric = h.isEmpty() || h.equals("localhost") || Patterns.IP_ADDRESS.matcher(h).matches();
        String t = title != null ? title.trim() : "";
        String src = numeric && !t.isEmpty() ? t : !h.isEmpty() ? h : t;
        if (src.isEmpty()) return "?";
        return src.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    static String titleOr(String title, String url) {
        return TextUtils.isEmpty(title) ? display(url) : title;
    }
}
