package com.rte.server.game;

import com.rte.server.py.Py;

import com.rte.server.Ctx;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Port of the file-override part of mod_engine.py. Mods live in {@code <gameDir>/mods/<modName>/...} and are
 * switched on in {@code <gameDir>/mods/mods.conf} ({@code [mods]} section, {@code name = true|false}).
 * Plain file overrides are honoured (last enabled mod wins, like the lambda chaining in Python);
 * {@code .xmldiff} / {@code .jsonpatch} mods are NOT applied (a warning is logged once per file).
 * No desktop-only APIs are used, so this works on Android too.
 */
public final class ModFiles {
    private ModFiles() {}

    /** Set to false (tests) to ignore all mods. */
    public static volatile boolean enabled = true;

    private static String loadedFor;
    private static List<File> modDirs;      // enabled mod root dirs, in application order
    private static final Map<String, String> cache = new ConcurrentHashMap<>();
    private static final java.util.Set<String> warned = ConcurrentHashMap.newKeySet();

    /** Forget cached mods.conf / resolutions (call after changing Ctx.gameDir or mods.conf). */
    public static synchronized void reload() {
        loadedFor = null;
        modDirs = null;
        cache.clear();
    }

    private static synchronized List<File> modDirs() {
        String gd = Ctx.gameDir;
        if (modDirs != null && gd.equals(loadedFor)) return modDirs;
        cache.clear();
        loadedFor = gd;
        List<File> dirs = new ArrayList<>();
        // py: mod_folders = [install_path/mods] (+ my_games_path/mods if different) -- both are gameDir here
        File folder = new File(gd, "mods");
        File conf = new File(folder, "mods.conf");
        if (conf.isFile()) {
            Map<String, String> mods = parseModsSection(conf);   // configparser lower-cases option names
            for (Map.Entry<String, String> e : mods.entrySet()) {
                String v = e.getValue();
                if (!"true".equals(v)) continue;
                File d = new File(folder, e.getKey());
                if (d.isDirectory()) dirs.add(d);
            }
        }
        modDirs = dirs;
        return dirs;
    }

    /** Minimal configparser: returns the options of section [mods] (lower-cased keys, stripped values). */
    static Map<String, String> parseModsSection(File conf) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            String text = new String(Files.readAllBytes(conf.toPath()), StandardCharsets.UTF_8);
            boolean inMods = false;
            for (String line : text.split("\r?\n")) {
                String t = Py.strip(line);
                if (t.isEmpty() || t.startsWith("#") || t.startsWith(";")) continue;
                if (t.startsWith("[") && t.endsWith("]")) { inMods = t.substring(1, t.length() - 1).equals("mods"); continue; }
                if (!inMods) continue;
                int eq = -1;
                for (int i = 0; i < t.length(); i++) { char c = t.charAt(i); if (c == '=' || c == ':') { eq = i; break; } }
                if (eq < 0) { out.put(t.toLowerCase(), ""); continue; }
                out.put(Py.strip(t.substring(0, eq)).toLowerCase(), Py.strip(t.substring(eq + 1)));
            }
        } catch (java.io.IOException e) {
            System.err.println("ModFiles: cannot read " + conf + ": " + e);
        }
        return out;
    }

    /**
     * Path of the file {@code relPath} (posix style, relative to the game dir, e.g.
     * "assets/29oct2012/en_US.xml"), taking enabled mods that replace the file into account.
     */
    public static String resolve(String relPath) {
        String rel = relPath;
        while (rel.startsWith("./")) rel = rel.substring(2);
        String cached = cache.get(rel);
        if (cached != null) return cached;
        File found = null;
        if (enabled) {
            for (File d : modDirs()) {
                File f = new File(d, rel);
                if (f.isFile()) found = f;
                for (String ext : new String[]{".xmldiff", ".jsonpatch"}) {
                    if (new File(d, rel + ext).isFile() && warned.add(d.getName() + "/" + rel + ext))
                        System.err.println("ModFiles: warning: " + ext + " mods are not supported, ignoring " + d.getName() + "/" + rel + ext);
                }
            }
        }
        String res = found != null ? found.getPath() : new File(Ctx.gameDir, rel).getPath();
        cache.put(rel, res);
        return res;
    }
}
