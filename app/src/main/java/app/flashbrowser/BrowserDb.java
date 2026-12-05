package app.flashbrowser;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Bookmarks (with a "favorite" flag for the new tab page), history and favicons.
 * All queries run on one background thread; results come back on the UI thread.
 */
final class BrowserDb extends SQLiteOpenHelper {
    private static final int VERSION = 1;
    private static BrowserDb sInstance;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BrowserDb");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private final LruCache<String, Bitmap> iconCache = new LruCache<>(128);
    /** Hosts known to have no stored icon (avoids repeated lookups). */
    private final LruCache<String, Boolean> noIcon = new LruCache<>(256);

    static final class Entry {
        long id;
        String url;
        String title;
        long time;
        boolean favorite;
        boolean bookmarked;

        Entry(String url, String title) {
            this.url = url;
            this.title = title;
        }
    }

    static synchronized BrowserDb get(Context c) {
        if (sInstance == null) sInstance = new BrowserDb(c.getApplicationContext());
        return sInstance;
    }

    private BrowserDb(Context c) {
        super(c, "browser.db", null, VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history(_id INTEGER PRIMARY KEY, url TEXT UNIQUE NOT NULL, "
                + "title TEXT, visited INTEGER NOT NULL, visits INTEGER NOT NULL DEFAULT 1)");
        db.execSQL("CREATE INDEX history_visited ON history(visited DESC)");
        db.execSQL("CREATE TABLE bookmarks(_id INTEGER PRIMARY KEY, url TEXT UNIQUE NOT NULL, "
                + "title TEXT, favorite INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE icons(host TEXT PRIMARY KEY, png BLOB)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}

    // ---------------------------------------------------------------- async helpers -----
    static <T> void query(Callable<T> work, Consumer<T> onUi) {
        IO.execute(() -> {
            T result;
            try {
                result = work.call();
            } catch (Exception e) {
                android.util.Log.w(FlashNative.TAG, "database error", e);
                result = null;
            }
            final T r = result;
            if (onUi != null) UI.post(() -> onUi.accept(r));
        });
    }

    static void write(Runnable work) {
        IO.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                android.util.Log.w(FlashNative.TAG, "database error", e);
            }
        });
    }

    // ---------------------------------------------------------------------- history -----
    void recordVisit(String url, String title) {
        if (!UrlUtil.isWeb(url)) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("visited", System.currentTimeMillis());
        if (!TextUtils.isEmpty(title)) v.put("title", title);
        int n = db.update("history", v, "url=?", new String[] {url});
        if (n == 0) {
            v.put("url", url);
            v.put("visits", 1);
            db.insert("history", null, v);
        } else {
            db.execSQL("UPDATE history SET visits=visits+1 WHERE url=?", new Object[] {url});
        }
    }

    void updateTitle(String url, String title) {
        if (!UrlUtil.isWeb(url) || TextUtils.isEmpty(title)) return;
        ContentValues v = new ContentValues();
        v.put("title", title);
        getWritableDatabase().update("history", v, "url=?", new String[] {url});
    }

    List<Entry> history(String filter, int limit) {
        String where = null;
        String[] args = null;
        if (!TextUtils.isEmpty(filter)) {
            where = "url LIKE ? OR title LIKE ?";
            String f = "%" + filter + "%";
            args = new String[] {f, f};
        }
        List<Entry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("history",
                new String[] {"_id", "url", "title", "visited"}, where, args, null, null,
                "visited DESC", String.valueOf(limit))) {
            while (c.moveToNext()) {
                Entry e = new Entry(c.getString(1), c.getString(2));
                e.id = c.getLong(0);
                e.time = c.getLong(3);
                out.add(e);
            }
        }
        return out;
    }

    /** Most visited sites (new tab page tiles when there are no favorites). */
    List<Entry> mostVisited(int limit) {
        List<Entry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("history", new String[] {"url", "title"},
                null, null, null, null, "visits DESC, visited DESC", String.valueOf(limit))) {
            while (c.moveToNext()) out.add(new Entry(c.getString(0), c.getString(1)));
        }
        return out;
    }

    void deleteHistory(long id) {
        getWritableDatabase().delete("history", "_id=?", new String[] {String.valueOf(id)});
    }

    void clearHistory() {
        getWritableDatabase().delete("history", null, null);
    }

    // -------------------------------------------------------------------- bookmarks -----
    List<Entry> bookmarks(String filter, boolean favoritesOnly) {
        StringBuilder where = new StringBuilder("1");
        List<String> args = new ArrayList<>();
        if (favoritesOnly) where.append(" AND favorite=1");
        if (!TextUtils.isEmpty(filter)) {
            where.append(" AND (url LIKE ? OR title LIKE ?)");
            args.add("%" + filter + "%");
            args.add("%" + filter + "%");
        }
        List<Entry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("bookmarks",
                new String[] {"_id", "url", "title", "favorite", "created"}, where.toString(),
                args.toArray(new String[0]), null, null,
                favoritesOnly ? "created ASC" : "created DESC")) {
            while (c.moveToNext()) {
                Entry e = new Entry(c.getString(1), c.getString(2));
                e.id = c.getLong(0);
                e.favorite = c.getInt(3) != 0;
                e.time = c.getLong(4);
                e.bookmarked = true;
                out.add(e);
            }
        }
        return out;
    }

    Entry bookmark(String url) {
        if (TextUtils.isEmpty(url)) return null;
        try (Cursor c = getReadableDatabase().query("bookmarks",
                new String[] {"_id", "url", "title", "favorite", "created"}, "url=?",
                new String[] {url}, null, null, null)) {
            if (!c.moveToFirst()) return null;
            Entry e = new Entry(c.getString(1), c.getString(2));
            e.id = c.getLong(0);
            e.favorite = c.getInt(3) != 0;
            e.time = c.getLong(4);
            e.bookmarked = true;
            return e;
        }
    }

    /** Insert or update. {@code oldUrl} is the URL before editing (null for a new bookmark). */
    void saveBookmark(String oldUrl, String url, String title, boolean favorite) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (oldUrl != null && !oldUrl.equals(url)) {
                db.delete("bookmarks", "url=?", new String[] {url});
            }
            ContentValues v = new ContentValues();
            v.put("url", url);
            v.put("title", title);
            v.put("favorite", favorite ? 1 : 0);
            int n = db.update("bookmarks", v, "url=?", new String[] {oldUrl != null ? oldUrl : url});
            if (n == 0) {
                v.put("created", System.currentTimeMillis());
                db.insert("bookmarks", null, v);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void setFavorite(String url, boolean favorite) {
        ContentValues v = new ContentValues();
        v.put("favorite", favorite ? 1 : 0);
        getWritableDatabase().update("bookmarks", v, "url=?", new String[] {url});
    }

    void deleteBookmark(String url) {
        getWritableDatabase().delete("bookmarks", "url=?", new String[] {url});
    }

    /** Address-bar suggestions: bookmarks first, then history, no duplicates. */
    List<Entry> suggest(String text, int limit) {
        LinkedHashMap<String, Entry> out = new LinkedHashMap<>();
        String f = "%" + text + "%";
        String[] args = {f, f};
        try (Cursor c = getReadableDatabase().query("bookmarks", new String[] {"url", "title"},
                "url LIKE ? OR title LIKE ?", args, null, null, "favorite DESC, created DESC",
                String.valueOf(limit))) {
            while (c.moveToNext()) {
                Entry e = new Entry(c.getString(0), c.getString(1));
                e.bookmarked = true;
                out.put(e.url, e);
            }
        }
        try (Cursor c = getReadableDatabase().query("history", new String[] {"url", "title"},
                "url LIKE ? OR title LIKE ?", args, null, null, "visits DESC, visited DESC",
                String.valueOf(limit))) {
            while (c.moveToNext() && out.size() < limit) {
                String url = c.getString(0);
                if (!out.containsKey(url)) out.put(url, new Entry(url, c.getString(1)));
            }
        }
        return new ArrayList<>(out.values());
    }

    // ------------------------------------------------------------------------ icons -----
    void saveIcon(String host, Bitmap icon) {
        if (TextUtils.isEmpty(host) || icon == null) return;
        Bitmap small = icon.getWidth() > 64 ? Bitmap.createScaledBitmap(icon, 64, 64, true) : icon;
        iconCache.put(host, small);
        noIcon.remove(host);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        small.compress(Bitmap.CompressFormat.PNG, 100, out);
        ContentValues v = new ContentValues();
        v.put("host", host);
        v.put("png", out.toByteArray());
        getWritableDatabase().insertWithOnConflict("icons", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    Bitmap cachedIcon(String host) {
        return TextUtils.isEmpty(host) ? null : iconCache.get(host);
    }

    Bitmap icon(String host) {
        if (TextUtils.isEmpty(host)) return null;
        Bitmap b = iconCache.get(host);
        if (b != null || noIcon.get(host) != null) return b;
        try (Cursor c = getReadableDatabase().query("icons", new String[] {"png"}, "host=?",
                new String[] {host}, null, null, null)) {
            if (c.moveToFirst()) {
                byte[] png = c.getBlob(0);
                b = BitmapFactory.decodeByteArray(png, 0, png.length);
            }
        }
        if (b != null) iconCache.put(host, b);
        else noIcon.put(host, Boolean.TRUE);
        return b;
    }
}
