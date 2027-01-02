package com.rte.shell;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rte.server.py.Py;
import com.rte.server.py.PyDict;
import com.rte.server.store.LegacyImport;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Imports a save game from a Raise The Empires save.db (the PC server's SQLite file, e.g. Documents\My Games\
 * RaiseTheEmpires\save.db): pick the file, pick one of the saves in it, and it replaces this device's save
 * (which is backed up first).
 */
final class ImportPanel extends GamePanel {
    static final int PICK_FILE = 7301;
    private static WeakReference<ImportPanel> open = new WeakReference<>(null);

    private final FrameLayout page;
    private final TextView fileInfo;
    private final List<PyDict> saves = new ArrayList<>();

    ImportPanel(GameActivity a) {
        super(a, "Import Save", 0.84f, 0.9f, false);
        LinearLayout top = GameUi.card(c, false);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout text = GameUi.column(c);
        text.addView(GameUi.label(c, "Raise The Empires save file (save.db)"));
        fileInfo = GameUi.text(c, "On the PC it is in Documents\\My Games\\RaiseTheEmpires. Copy it to the phone first.", 12, GameUi.TEXT_DIM, false);
        text.addView(fileInfo);
        top.addView(text, GameUi.lp(0, -2, 1));
        TextView browse = GameUi.button(c, "\uD83D\uDCC2  Browse files", GameUi.Kind.ORANGE, v -> browse());
        browse.setMinHeight(GameUi.dp(c, 54));
        top.addView(browse, GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 10), 0, 0, 0));
        content.addView(top);
        page = new FrameLayout(c);
        content.addView(page, GameUi.margins(GameUi.lp(-1, 0, 1), 0, GameUi.dp(c, 8), 0, 0));
        showText("Pick a save.db file to see the saves in it.");
        open = new WeakReference<>(this);
        setOnClosed(() -> open = new WeakReference<>(null));
    }

    private void showText(String s) {
        page.removeAllViews();
        TextView t = GameUi.body(c, s);
        t.setGravity(Gravity.CENTER);
        page.addView(t, new FrameLayout.LayoutParams(-1, -1));
    }

    private void browse() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/octet-stream", "application/x-sqlite3",
                "application/vnd.sqlite3", "application/x-sqlite", "*/*"});
        try {
            activity.startActivityForResult(i, PICK_FILE);
        } catch (Exception e) {
            GamePanel.message(activity, "Import save", "This phone has no file picker: " + e.getMessage());
        }
    }

    static void onActivityResult(GameActivity a, int requestCode, int resultCode, Intent data) {
        if (requestCode != PICK_FILE) return;
        ImportPanel p = open.get();
        if (p == null || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        p.read(data.getData());
    }

    private void read(Uri uri) {
        String name = "save.db";
        long size = -1;
        try (Cursor cur = activity.getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int n = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME), s = cur.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0) name = cur.getString(n);
                if (s >= 0 && !cur.isNull(s)) size = cur.getLong(s);
            }
        } catch (Exception ignored) {
        }
        fileInfo.setText(name + (size >= 0 ? "  \u2022  " + NumberFormat.getIntegerInstance(Locale.US).format(Math.max(1, size / 1024)) + " KB" : ""));
        showText("Reading " + name + "\u2026");
        final String fileName = name;
        new Thread(() -> {
            File tmp = new File(activity.getCacheDir(), "import-save.db");
            List<PyDict> found = new ArrayList<>();
            String error = null;
            try {
                try (InputStream in = activity.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new IllegalStateException("cannot open the file");
                    byte[] buf = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                try (SQLiteDatabase sql = SQLiteDatabase.openDatabase(tmp.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                     Cursor c = sql.rawQuery("SELECT session_id, data FROM sessions", null)) {
                    while (c.moveToNext()) {
                        byte[] blob = c.getType(1) == Cursor.FIELD_TYPE_BLOB ? c.getBlob(1)
                                : c.getString(1) == null ? null : c.getString(1).getBytes(StandardCharsets.ISO_8859_1);
                        if (blob == null) continue;
                        try {
                            PyDict s = LegacyImport.decodeSession(blob);
                            if (s != null && s.containsKey("user_object")) found.add(s);
                        } catch (RuntimeException ignored) {
                            // a session this app can't read: skip it
                        }
                    }
                }
                if (found.isEmpty()) error = fileName + " has no save games in it.";
            } catch (Exception e) {
                error = fileName + " is not a Raise The Empires save.db (" + e.getMessage() + ").";
            } finally {
                tmp.delete();
            }
            final String err = error;
            activity.ui.post(() -> {
                if (err != null) {
                    showText("Pick a save.db file to see the saves in it.");
                    GamePanel.message(activity, "Import save", err);
                    return;
                }
                saves.clear();
                saves.addAll(found);
                showSaves();
            });
        }, "rte-import").start();
    }

    private static Object path(Object o, String... keys) {
        for (String k : keys) {
            if (!(o instanceof Map)) return null;
            o = ((Map<?, ?>) o).get(k);
        }
        return o;
    }

    private void showSaves() {
        page.removeAllViews();
        LinearLayout list = GameUi.column(c);
        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.US);
        SimpleDateFormat df = new SimpleDateFormat("d MMM yyyy HH:mm", Locale.ENGLISH);
        for (PyDict s : saves) {
            LinearLayout card = GameUi.card(c, false);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(GameUi.icon(c, "templates/img/xp.png", 40));
            LinearLayout info = GameUi.column(c);
            Object world = path(s, "user_object", "userInfo", "worldName");
            info.addView(GameUi.text(c, world != null ? Py.str(world) : "Unnamed empire", 16, GameUi.GOLD_LIGHT, true));
            Object level = path(s, "user_object", "userInfo", "player", "level");
            Object xp = path(s, "user_object", "userInfo", "player", "xp");
            Object coins = path(s, "user_object", "userInfo", "world", "resources", "coins");
            String line = "Level " + (level != null ? Py.str(level) : "?") + "   XP " + fmt(nf, xp) + "   Coins " + fmt(nf, coins);
            info.addView(GameUi.text(c, line, 13, GameUi.TEXT, false));
            Object saved = s.get("saved_on");
            if (saved instanceof Number) {
                info.addView(GameUi.text(c, "Last saved " + df.format(new Date((long) (((Number) saved).doubleValue() * 1000))), 12, GameUi.TEXT_DIM, false));
            }
            card.addView(info, GameUi.margins(GameUi.lp(0, -2, 1), GameUi.dp(c, 10), 0, 0, 0));
            card.addView(GameUi.button(c, "Import", GameUi.Kind.GREEN, v -> GamePanel.confirm(activity, "Import save",
                    "Play " + (world != null ? Py.str(world) : "this empire") + " on this phone?\nYour current save is backed up first.",
                    "Import", () -> doImport(s))));
            list.addView(card, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 3), 0, GameUi.dp(c, 3)));
        }
        ScrollView sv = new ScrollView(c);
        sv.addView(list, new ViewGroup.LayoutParams(-1, -2));
        page.addView(sv, new FrameLayout.LayoutParams(-1, -1));
    }

    private static String fmt(NumberFormat nf, Object n) {
        if (!(n instanceof Number)) return "?";
        return nf.format(Math.round(((Number) n).doubleValue()));
    }

    private void doImport(PyDict save) {
        new Thread(() -> {
            try {
                PyDict copy = new PyDict();
                for (Map.Entry<Object, Object> e : save.entrySet()) {
                    // the per-request battle state is rebuilt by the game; keep the save itself
                    copy.put(e.getKey(), e.getValue());
                }
                String sid = activity.server().importSession(activity.localSid(), copy);
                activity.ui.post(() -> {
                    activity.setLocalSid(sid);
                    GameUi.success();
                    close();
                    activity.reloadGame();
                });
            } catch (Exception e) {
                activity.ui.post(() -> GamePanel.message(activity, "Import save", "The save could not be imported: " + e.getMessage()));
            }
        }, "rte-import").start();
    }
}
