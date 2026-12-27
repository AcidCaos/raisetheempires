package com.rte.server.store;

import com.rte.server.py.Json;
import com.rte.server.py.PyDict;
import com.rte.server.py.TaggedJson;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Persistent player sessions (replacement for flask-session). One TaggedJson file per session:
 * {@code <dataDir>/sessions/<sid>.json}, written atomically, with an in-memory cache and a
 * per-session lock (Python served requests one at a time).
 */
public final class SessionStore {
    private final File dir;
    private final ConcurrentHashMap<String, PyDict> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> lastWritten = new ConcurrentHashMap<>();
    private final SecureRandom rnd = new SecureRandom();

    public SessionStore(File dataDir) {
        this.dir = new File(dataDir, "sessions");
        this.dir.mkdirs();
    }

    public File dir() { return dir; }

    /** True if the string is a safe session id (cookie values come from the client). */
    public static boolean validSid(String sid) {
        if (sid == null || sid.isEmpty() || sid.length() > 128) return false;
        for (int i = 0; i < sid.length(); i++) {
            char c = sid.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_')) return false;
        }
        return true;
    }

    /** secrets.token_urlsafe(32): 32 random bytes, urlsafe base64 without padding. */
    public String newSid() {
        byte[] b = new byte[32];
        rnd.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public ReentrantLock lockFor(String sid) {
        return locks.computeIfAbsent(sid, k -> new ReentrantLock());
    }

    private File file(String sid) { return new File(dir, sid + ".json"); }

    public boolean exists(String sid) {
        return validSid(sid) && (cache.containsKey(sid) || file(sid).isFile());
    }

    /** A fresh, empty session as flask-session creates it (only _permanent). */
    public static PyDict blankSession() {
        PyDict d = new PyDict();
        d.put("_permanent", Boolean.TRUE);
        return d;
    }

    /** flask-session's truthiness: non-empty and not just {"_permanent"}. */
    public static boolean isNonEmpty(PyDict s) {
        if (s.isEmpty()) return false;
        return !(s.size() == 1 && s.containsKey("_permanent"));
    }

    /** Loads (cached) the stored session or returns null when none exists. Caller should hold lockFor(sid). */
    public PyDict load(String sid) {
        if (!validSid(sid)) return null;
        PyDict c = cache.get(sid);
        if (c != null) return c;
        File f = file(sid);
        if (!f.isFile()) return null;
        try {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            Object v = TaggedJson.load(Json.parse(text));
            if (!(v instanceof PyDict)) return null;
            PyDict d = (PyDict) v;
            decodeObjects(d);
            lastWritten.put(sid, text.hashCode());
            cache.put(sid, d);
            return d;
        } catch (IOException | RuntimeException e) {
            System.err.println("SessionStore: skipping corrupt session " + sid + ": " + e);
            return null;
        }
    }

    /** Opens the session for a cookie value: existing one, or a brand-new sid with a blank session. */
    public Opened open(String cookieSid) {
        if (validSid(cookieSid)) {
            PyDict d = load(cookieSid);
            if (d != null) return new Opened(cookieSid, d, false);
        }
        return new Opened(newSid(), blankSession(), true);
    }

    public static final class Opened {
        public final String sid;
        public final PyDict session;
        public final boolean isNew;
        Opened(String sid, PyDict session, boolean isNew) { this.sid = sid; this.session = session; this.isNew = isNew; }
    }

    // ---- Deferred writes -------------------------------------------------------------
    // Turning a big save (~1 MB) into JSON takes tens of milliseconds, too slow to do on every
    // game call on a phone. The live session stays in memory (cache) and is written to disk by
    // a background thread shortly after the last change; flushAll() writes everything now
    // (the app calls it when it goes to the background).
    public static volatile long writeDelayMs = 1500;
    private final java.util.Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ScheduledExecutorService writer =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "rte-session-writer");
                t.setDaemon(true);
                return t;
            });
    private final java.util.concurrent.atomic.AtomicBoolean flushScheduled = new java.util.concurrent.atomic.AtomicBoolean();

    /** Writes every changed session to disk now (blocking). */
    public void flushAll() {
        for (String sid : new java.util.ArrayList<>(dirty)) {
            ReentrantLock l = lockFor(sid);
            String text;
            l.lock();
            try {
                if (!dirty.remove(sid)) continue;
                PyDict session = cache.get(sid);
                if (session == null || !isNonEmpty(session)) continue;
                text = Json.dump(TaggedJson.dump(session), true);
            } finally {
                l.unlock();
            }
            try {
                writeText(sid, text);
            } catch (IOException e) {
                dirty.add(sid);
                System.err.println("session write failed: " + e);
            }
        }
    }

    private void scheduleFlush() {
        if (writeDelayMs <= 0) { flushAll(); return; }
        if (flushScheduled.compareAndSet(false, true)) {
            writer.schedule(() -> {
                flushScheduled.set(false);
                flushAll();
            }, writeDelayMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
    }

    /** Stores the session; empty sessions are not written (and an existing one is removed), like flask-session.
     *  The disk write happens shortly afterwards in the background (see flushAll()). */
    public void save(String sid, PyDict session) throws IOException {
        if (!validSid(sid)) throw new IOException("bad sid");
        if (!isNonEmpty(session)) {
            dirty.remove(sid);
            cache.remove(sid);
            lastWritten.remove(sid);
            file(sid).delete();
            return;
        }
        cache.put(sid, session);
        dirty.add(sid);
        scheduleFlush();
    }

    /** Stores the session and writes it to disk immediately. */
    public void saveNow(String sid, PyDict session) throws IOException {
        if (!validSid(sid)) throw new IOException("bad sid");
        if (!isNonEmpty(session)) { save(sid, session); return; }
        cache.put(sid, session);
        dirty.remove(sid);
        writeText(sid, Json.dump(TaggedJson.dump(session), true));
    }

    /** Atomic write (temp file + rename); skipped when the text is unchanged. */
    private synchronized void writeText(String sid, String text) throws IOException {
        if (!cache.containsKey(sid)) return;   // erased while this write was waiting
        Integer prev = lastWritten.get(sid);
        if (prev != null && prev == text.hashCode() && file(sid).isFile()) return;
        File f = file(sid);
        File tmp = new File(dir, sid + ".json.tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        lastWritten.put(sid, text.hashCode());
    }

    /** Imports a session (e.g. from LegacyImport) and persists it. */
    public void put(String sid, PyDict session) throws IOException {
        lockFor(sid).lock();
        try {
            cache.remove(sid);
            lastWritten.remove(sid);
            decodeObjects(session);
            saveNow(sid, session);
        } finally {
            lockFor(sid).unlock();
        }
    }

    public void delete(String sid) {
        if (!validSid(sid)) return;
        cache.remove(sid);
        lastWritten.remove(sid);
        file(sid).delete();
    }

    // ---- Trash: erased saves stay in <dataDir>/trash/<sid>.<time erased>.json for a week -----------
    public static final long TRASH_MS = 7L * 24 * 3600 * 1000;

    private File trashDir() { return new File(dir.getParentFile(), "trash"); }

    public long lastModified(String sid) { return file(sid).lastModified(); }

    /** Moves a save to the trash. */
    public void trash(String sid) throws IOException {
        ReentrantLock l = lockFor(sid);
        l.lock();
        try {
            PyDict d = load(sid);
            if (d == null) throw new IOException("no such save");
            saveNow(sid, d);
            synchronized (this) {
                trashDir().mkdirs();
                Files.move(file(sid).toPath(), new File(trashDir(), sid + "." + System.currentTimeMillis() + ".json").toPath());
                cache.remove(sid);
                dirty.remove(sid);
                lastWritten.remove(sid);
            }
        } finally {
            l.unlock();
        }
    }

    /** Brings a save back from the trash. */
    public void restore(String sid) throws IOException {
        File f = trashed().get(sid);
        if (f == null) throw new IOException("not in the trash");
        if (exists(sid)) throw new IOException("save exists");
        Files.move(f.toPath(), file(sid).toPath());
    }

    /** Saves in the trash (sid, file); deletes the ones older than a week. */
    public java.util.Map<String, File> trashed() {
        java.util.Map<String, File> out = new java.util.TreeMap<>();
        File[] files = trashDir().listFiles();
        if (files != null) for (File f : files) {
            String[] p = f.getName().split("\\.");
            if (p.length != 3 || !validSid(p[0]) || !p[1].matches("\\d{1,18}")) continue;
            if (System.currentTimeMillis() - Long.parseLong(p[1]) > TRASH_MS) f.delete();
            else out.put(p[0], f);
        }
        return out;
    }

    /** Reads a save's text (session file, trash or import); throws when it is damaged. */
    public static PyDict parse(String text) {
        PyDict d = (PyDict) TaggedJson.load(Json.parse(text));
        decodeObjects(d);
        return d;
    }

    /** The save as text, to export it. */
    public String text(String sid) throws IOException {
        ReentrantLock l = lockFor(sid);
        l.lock();
        try {
            PyDict d = load(sid);
            if (d == null) throw new IOException("no such save");
            return Json.dump(TaggedJson.dump(d), true);
        } finally {
            l.unlock();
        }
    }

    public List<String> listSids() {
        List<String> out = new ArrayList<>();
        String[] names = dir.list();
        if (names != null) for (String n : names) if (n.endsWith(".json")) {
            String sid = n.substring(0, n.length() - 5);
            if (validSid(sid)) out.add(sid);
        }
        java.util.Collections.sort(out);
        return out;
    }

    /** get_all_sessions(): every stored session (sid, data). Sessions are loaded into the cache. */
    public List<Object[]> all() {
        List<Object[]> out = new ArrayList<>();
        for (String sid : listSids()) {
            ReentrantLock l = lockFor(sid);
            l.lock();
            try {
                PyDict d = load(sid);
                if (d != null) out.add(new Object[]{sid, d});
            } finally {
                l.unlock();
            }
        }
        return out;
    }

    /** Calls Server.decodeSessionObjects(session) if the game package provides it. */
    private static void decodeObjects(PyDict session) {
        try {
            Class<?> c = Class.forName("com.rte.server.game.Server");
            for (java.lang.reflect.Method m : c.getMethods()) {
                if (m.getName().equals("decodeSessionObjects") && m.getParameterCount() == 1
                        && java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    Object r = m.invoke(null, session);
                    if (r instanceof java.util.Map && r != session) {
                        // returned a replacement: copy back
                        PyDict repl = new PyDict((java.util.Map<?, ?>) r);
                        session.clear();
                        session.putAll(repl);
                    }
                    return;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // not available (yet) or failed: keep the session as loaded
        }
    }
}
