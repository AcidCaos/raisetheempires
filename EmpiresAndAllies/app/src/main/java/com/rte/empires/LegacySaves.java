package com.rte.empires;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import com.rte.server.store.LegacyImport;
import com.rte.server.store.SessionStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Moves saves from the previous (Python) version of the app into the Java server's store.
 * The old server kept them in game/instance/save.db (SQLite, table "sessions").
 * Runs once; the old database is kept, renamed to save.db.imported, as a backup.
 */
final class LegacySaves {
    private static final String TAG = "EmpiresApp";

    static void importIfNeeded(File gameDir, File dataDir) {
        File db = new File(gameDir, "instance/save.db");
        if (!db.isFile()) return;
        List<String> ids = new ArrayList<>();
        List<byte[]> blobs = new ArrayList<>();
        try (SQLiteDatabase sql = SQLiteDatabase.openDatabase(db.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor c = sql.rawQuery("SELECT session_id, data FROM sessions", null)) {
            while (c.moveToNext()) {
                byte[] blob = c.getType(1) == Cursor.FIELD_TYPE_BLOB ? c.getBlob(1)
                        : c.getString(1) == null ? null : c.getString(1).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
                if (c.getString(0) == null || blob == null) continue;
                ids.add(c.getString(0));
                blobs.add(blob);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Could not read old saves", t);
            return;   // leave the file alone; try again next launch
        }
        try {
            SessionStore store = new SessionStore(dataDir);
            int n = LegacyImport.importRows(store, ids, blobs, false);
            Log.i(TAG, "Imported " + n + " old save(s)");
            if (!db.renameTo(new File(gameDir, "instance/save.db.imported")))
                Log.w(TAG, "Could not rename old save database");
        } catch (Throwable t) {
            Log.e(TAG, "Importing old saves failed", t);
        }
    }

    private LegacySaves() {}
}
