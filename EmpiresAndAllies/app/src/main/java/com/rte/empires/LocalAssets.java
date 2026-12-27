package com.rte.empires;

import android.content.res.AssetManager;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Serves the game's static files (SWFs, XML, sounds, Ruffle) straight from disk inside the
 * WebView, so the Python server only has to handle the page and the game's server calls.
 * Mirrors the static routes of empires-server.py, including plain-file mod overrides.
 */
final class LocalAssets {
    private final File gameDir;
    private final AssetManager apk;
    private final List<String> enabledMods = new ArrayList<>(); // last one wins, like mod_engine

    private static final Map<String, String> MIME = new HashMap<>();
    static {
        MIME.put("swf", "application/x-shockwave-flash");
        MIME.put("xml", "text/xml");
        MIME.put("js", "application/javascript");
        MIME.put("mjs", "application/javascript");
        MIME.put("wasm", "application/wasm");
        MIME.put("css", "text/css");
        MIME.put("png", "image/png");
        MIME.put("jpg", "image/jpeg");
        MIME.put("jpeg", "image/jpeg");
        MIME.put("gif", "image/gif");
        MIME.put("svg", "image/svg+xml");
        MIME.put("ico", "image/x-icon");
        MIME.put("mp3", "audio/mpeg");
        MIME.put("json", "application/json");
        MIME.put("txt", "text/plain");
        MIME.put("ttf", "font/ttf");
        MIME.put("woff", "font/woff");
        MIME.put("woff2", "font/woff2");
    }

    LocalAssets(File gameDir, AssetManager apk) {
        this.gameDir = gameDir;
        this.apk = apk;
        File conf = new File(gameDir, "mods/mods.conf");
        try (BufferedReader r = new BufferedReader(new FileReader(conf))) {
            String line;
            while ((line = r.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq <= 0 || line.trim().startsWith("[")) continue;
                String name = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if (value.equals("true")) enabledMods.add(name);
            }
        } catch (IOException ignored) {
        }
    }

    /** Returns a response for static files, or null to let the request go to the Python server. */
    WebResourceResponse intercept(WebResourceRequest request) {
        if (!"GET".equalsIgnoreCase(request.getMethod())) return null;
        Uri url = request.getUrl();
        String host = url.getHost();
        if (!"127.0.0.1".equals(host) && !"localhost".equals(host)) return null;
        String path = url.getPath();
        if (path == null) return null;

        String rel = map(path);
        if (rel == null) return null;
        if (rel.isEmpty()) { // stats ping: nothing to do
            return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                    new HashMap<>(), new ByteArrayInputStream(new byte[0]));
        }
        if (rel.contains("..")) return null;

        File file = null;
        // English setting: the page sets the cookie rte_lang=en; use the game's own text, not the
        // translation mod (same rule as HttpServer).
        boolean original = rel.equals("assets/29oct2012/en_US.xml") && englishChosen(url);
        for (int i = original ? -1 : enabledMods.size() - 1; i >= 0; i--) {
            File modDir = new File(gameDir, "mods/" + enabledMods.get(i));
            // .xmldiff / .jsonpatch mods need the Python mod engine
            if (new File(modDir, rel + ".xmldiff").exists() || new File(modDir, rel + ".jsonpatch").exists())
                return null;
            File f = new File(modDir, rel);
            if (f.isFile()) {
                file = f;
                break;
            }
        }
        if (file == null) file = new File(gameDir, rel);

        String mime = mimeOf(rel);
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-cache");
        try {
            if (file.isFile()) {
                headers.put("Content-Length", String.valueOf(file.length()));
                return new WebResourceResponse(mime, mime.startsWith("text/") ? "utf-8" : null, 200, "OK",
                        headers, new BufferedInputStream(new FileInputStream(file), 64 * 1024));
            }
            // Big files are not unpacked: read them straight from the APK.
            InputStream in = apk.open("game/" + rel, AssetManager.ACCESS_STREAMING);
            return new WebResourceResponse(mime, mime.startsWith("text/") ? "utf-8" : null, 200, "OK",
                    headers, new BufferedInputStream(in, 64 * 1024));
        } catch (IOException e) {
            return null; // not found: let the server answer (404 etc.)
        }
    }

    private static boolean englishChosen(Uri url) {
        String cookies = android.webkit.CookieManager.getInstance().getCookie(url.getScheme() + "://" + url.getAuthority() + "/");
        if (cookies == null) return false;
        for (String c : cookies.split(";")) if (c.trim().equals("rte_lang=en")) return true;
        return false;
    }

    /** URL path -> file path relative to the game folder ("" = empty response, null = not static). */
    private static String map(String p) {
        if (p.startsWith("/nullassets/")) return "assets/sol_assets_octdict/assets/" + p.substring(12);
        if (p.startsWith("/assets/")) return "assets/sol_assets_octdict/assets/" + p.substring(8);
        if (p.startsWith("/js/")) return "templates/js/" + p.substring(4);
        if (p.startsWith("/img/")) return "templates/img/" + p.substring(5);
        if (p.startsWith("/css/")) return "templates/css/" + p.substring(5);
        switch (p) {
            case "/files/empire-s.assets.zgncdn.com/assets/109338/ZGame.109338.swf":
                return "assets/ZGame.109338_tracer2.swf";
            case "/gameSettings.xml":
            case "/127.0.0.1gameSettings.xml":
                return "assets/29oct2012/gameSettings_with_fixes.xml";
            case "/127.0.0.1en_US.xml":
                return "assets/29oct2012/en_US.xml";
            case "/127.0.0.1questSettings.xml":
                return "assets/29oct2012/questSettings_with_fixes.xml";
            case "/127.0.0.1record_stats.php":
                return "";
            default:
                return null;
        }
    }

    private static String mimeOf(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        String m = MIME.get(ext);
        return m != null ? m : "application/octet-stream";
    }
}
