package com.rte.shell;

import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Copies the game files the server opens from disk out of the APK (first launch, and changed files after an app
 * update; the save game is never touched). The big static files stay in the APK and are read from there
 * (see {@link LocalAssets}). The list comes from the build: assets/game.index ("path \t size \t crc32").
 */
public final class GameFiles {
    private GameFiles() {}

    public interface Progress { void update(String text, int percent); }

    public static void extractIfNeeded(AssetManager am, File gameDir, Progress progress) throws IOException {
        List<String> paths = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        List<String> sums = new ArrayList<>();
        String buildId;
        StringBuilder indexText = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(am.open("game.index"), StandardCharsets.UTF_8))) {
            buildId = r.readLine();
            indexText.append(buildId).append('\n');
            String line;
            while ((line = r.readLine()) != null) {
                indexText.append(line).append('\n');
                String[] parts = line.split("\t");
                if (parts.length < 2) continue;
                paths.add(parts[0]);
                sizes.add(Long.parseLong(parts[1]));
                sums.add(parts.length > 2 ? parts[2] : "");
            }
        }
        File marker = new File(gameDir, ".extracted");
        if (marker.exists() && buildId.equals(readFirstLine(marker))) return;

        // What is already on disk from a previous version (path -> size + checksum).
        Map<String, String> installed = new HashMap<>();
        File oldIndex = new File(gameDir, ".index");
        if (marker.exists() && oldIndex.exists()) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(oldIndex), StandardCharsets.UTF_8))) {
                r.readLine();
                String line;
                while ((line = r.readLine()) != null) {
                    String[] parts = line.split("\t");
                    if (parts.length >= 3) installed.put(parts[0], parts[1] + "\t" + parts[2]);
                }
            }
        }

        long total = 0;
        List<Integer> todo = new ArrayList<>();
        for (int i = 0; i < paths.size(); i++) {
            String have = installed.get(paths.get(i));
            File out = new File(gameDir, paths.get(i));
            boolean same = have != null && !sums.get(i).isEmpty() && have.equals(sizes.get(i) + "\t" + sums.get(i))
                    && out.isFile() && out.length() == sizes.get(i);
            if (!same) {
                todo.add(i);
                total += sizes.get(i);
            }
        }

        marker.delete(); // if we get interrupted, the next launch redoes the copy

        // Remove files an older version unpacked that are no longer needed on disk.
        Set<String> keep = new HashSet<>(paths);
        for (String old : installed.keySet()) if (!keep.contains(old)) new File(gameDir, old).delete();

        long done = 0;
        byte[] buf = new byte[256 * 1024];
        String msg = installed.isEmpty() ? "Preparing the game (first launch only)" : "Updating game files";
        progress.update(msg, 0);
        for (int k = 0; k < todo.size(); k++) {
            int i = todo.get(k);
            File out = new File(gameDir, paths.get(i));
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create " + parent);
            try (InputStream in = am.open("game/" + paths.get(i), AssetManager.ACCESS_STREAMING);
                 OutputStream os = new FileOutputStream(out)) {
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            done += sizes.get(i);
            if (k % 10 == 0 || k == todo.size() - 1) progress.update(msg, total > 0 ? (int) (done * 100 / total) : 100);
        }
        try (OutputStream os = new FileOutputStream(oldIndex)) {
            os.write(indexText.toString().getBytes(StandardCharsets.UTF_8));
        }
        try (OutputStream os = new FileOutputStream(marker)) {
            os.write(buildId.getBytes(StandardCharsets.UTF_8));
        }
    }

    static String readFirstLine(File f) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String l = r.readLine();
            return l == null ? "" : l;
        } catch (IOException e) {
            return "";
        }
    }
}
