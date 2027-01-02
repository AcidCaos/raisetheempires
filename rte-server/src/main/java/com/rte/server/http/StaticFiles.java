package com.rte.server.http;

import java.io.*;
import java.util.*;

/**
 * Static file mapping, identical to the Android app's LocalAssets (and the Python static routes),
 * including plain-file mod overrides from mods/mods.conf.
 */
public final class StaticFiles {
    /** Game files that were not unpacked to disk (the app keeps the big ones in its APK). */
    public interface AssetSource {
        /** The file at rel (relative to the game folder), or null. */
        InputStream open(String rel) throws IOException;
        /** Its size in bytes, or -1 when unknown. */
        long length(String rel);
    }

    /** Set by the Android app; null on the PC (everything is on disk there). */
    public static volatile AssetSource apk;

    /** The game's text file (all the game's words; the translation mods replace it). */
    public static final String TEXTS = "assets/29oct2012/en_US.xml";
    /** Game languages (rte_lang cookie value -> translation mod folder); "en" is the game's own English. */
    public static final Map<String, String> LANGUAGE_MODS = new LinkedHashMap<>();
    static {
        String[][] l = {{"id", "lang-id"}, {"es", "lang-es"}, {"it", "lang-it"}, {"pt", "lang-pt"},
                {"nl", "lang-nl"}, {"de", "lang-de"}, {"fr", "lang-fr"}, {"tr", "lang-tr"}};
        for (String[] e : l) LANGUAGE_MODS.put(e[0], e[1]);
    }

    /** Where the game texts for an rte_lang cookie value are (relative to the game folder): the game's own file
     * for "en", the translation mod's file for a known language, null otherwise (= the enabled mods decide). */
    public static String textsPath(String lang) {
        if ("en".equals(lang)) return TEXTS;
        String mod = lang == null ? null : LANGUAGE_MODS.get(lang);
        return mod == null ? null : "mods/" + mod + "/" + TEXTS;
    }

    private final File gameDir;
    private final List<String> enabledMods = new ArrayList<>(); // last one wins
    private static final Set<String> warned = Collections.synchronizedSet(new HashSet<>());

    static final Map<String, String> MIME = new HashMap<>();
    static {
        String[][] m = {
            {"swf", "application/x-shockwave-flash"}, {"xml", "text/xml"}, {"js", "application/javascript"},
            {"mjs", "application/javascript"}, {"wasm", "application/wasm"}, {"css", "text/css"},
            {"png", "image/png"}, {"jpg", "image/jpeg"}, {"jpeg", "image/jpeg"}, {"gif", "image/gif"},
            {"svg", "image/svg+xml"}, {"ico", "image/x-icon"}, {"mp3", "audio/mpeg"}, {"ogg", "audio/ogg"},
            {"wav", "audio/wav"}, {"json", "application/json"}, {"txt", "text/plain"}, {"html", "text/html"},
            {"webmanifest", "application/manifest+json"}, {"ttf", "font/ttf"}, {"woff", "font/woff"},
            {"woff2", "font/woff2"}, {"map", "application/json"},
        };
        for (String[] e : m) MIME.put(e[0], e[1]);
    }

    StaticFiles(File gameDir) {
        this.gameDir = gameDir;
        File conf = new File(gameDir, "mods/mods.conf");
        try (BufferedReader r = new BufferedReader(new FileReader(conf))) {
            String line;
            while ((line = r.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq <= 0 || line.trim().startsWith("[")) continue;
                if (line.substring(eq + 1).trim().equals("true")) enabledMods.add(line.substring(0, eq).trim());
            }
        } catch (IOException ignored) { }
    }

    /** URL path -> path relative to the game folder ("" = empty 204 response, null = not static). */
    static String map(String p) {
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
            case "/changelog.txt":
                return "templates/changelog.txt";
            case "/127.0.0.1record_stats.php":
            case "/record_stats.php":
                return "";
            default:
                return null;
        }
    }

    /** Resolves a relative path to a file (mod overrides first); null when absent or unsafe. */
    File resolve(String rel) {
        if (rel.contains("..") || rel.contains("\\") || rel.indexOf('\0') >= 0 || rel.startsWith("/")) return null;
        for (int i = enabledMods.size() - 1; i >= 0; i--) {
            File modDir = new File(gameDir, "mods/" + enabledMods.get(i));
            for (String ext : new String[]{".xmldiff", ".jsonpatch"}) {
                if (new File(modDir, rel + ext).exists() && warned.add(rel + ext))
                    System.err.println("warning: mod " + enabledMods.get(i) + " has " + rel + ext + " (diff mods are not applied)");
            }
            File f = new File(modDir, rel);
            if (f.isFile()) return f;
        }
        File f = new File(gameDir, rel);
        return f.isFile() ? f : null;
    }

    /** The game's own file, ignoring mods (rel must come from map()). */
    File base(String rel) {
        File f = new File(gameDir, rel);
        return f.isFile() ? f : null;
    }

    static String mimeOf(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        String m = MIME.get(ext);
        return m != null ? m : "application/octet-stream";
    }
}
