package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static com.rte.server.game.SettingsUtil.*;

/**
 * Port of save_engine.py (game-logic helpers only).
 *
 * <p>Flask / SQLAlchemy / daiquiri / editor / crash-log setup is replaced by the infra layer; the corresponding
 * functions here are simple stubs (marked STUB): save_database_uri, base_path, log_path, set_crash_log,
 * exception_handler, get_all_sessions, decode_save, get_saves, store_session. The infra layer may plug the
 * session store in through {@link #savesProvider} / {@link #saveStorer}.
 * my_games_path()/install_path() both return {@code Ctx.gameDir}.
 */
public final class SaveEngine {
    private SaveEngine() {}

    /** py global: crash_log */
    public static Object crashLog = Boolean.TRUE;
    /** py global: db (SQLAlchemy handle; unused here) */
    public static Object db = null;
    /** py global: config (configparser; here a plain dict {InstallFolders: {MyGamesPath, InstallPath}}) */
    public static Object config = new PyDict().set("InstallFolders", new PyDict().set("MyGamesPath", ".").set("InstallPath", "."));
    /** py global: logger (daiquiri logger; unused here) */
    public static Object logger = null;

    /** Hook for the infra layer: returns the list of all saved sessions (dicts with 'user_object' and 'session_id'). */
    public static volatile Supplier<Object> savesProvider = null;
    /** Hook for the infra layer: persists one save dict. */
    public static volatile java.util.function.Consumer<Object> saveStorer = null;

    // py: save_engine.py:29 lookup_object
    public static Object lookupObject(Object id) {
        return lookupIn(objectsOf(Ctx.session()), id);
    }

    // py: save_engine.py:34 lookup_object_save
    public static Object lookupObjectSave(Object save, Object id) {
        return lookupIn(objectsOf(save), id);
    }

    private static Object objectsOf(Object holder) {
        return Py.get(Py.get(Py.get(Py.get(holder, "user_object"), "userInfo"), "world"), "objects");
    }

    // [game_object] = [e for e in objects if e['id'] == id]
    private static Object lookupIn(Object objects, Object id) {
        Object found = null;
        int n = 0;
        if (id instanceof Long) {
            long lid = (Long) id;
            for (Object e : iter(objects)) {
                Object v = Py.get(e, "id");
                if (v instanceof Long ? (Long) v == lid : Py.eq(v, id)) { if (n++ == 0) found = e; }
            }
        } else {
            for (Object e : iter(objects)) if (Py.eq(Py.get(e, "id"), id)) { if (n++ == 0) found = e; }
        }
        if (n != 1) throw unpackError(n);
        return found;
    }

    // py: save_engine.py:39 lookup_objects_by_item_name
    public static Object lookupObjectsByItemName(Object id) {
        PyList r = new PyList();
        for (Object e : iter(objectsOf(Ctx.session()))) if (Py.eq(Py.get(e, "itemName"), id)) r.add(e);
        return r;
    }

    // py: save_engine.py:43 lookup_objects_save_by_position
    public static Object lookupObjectsSaveByPosition(Object save, Object x, Object y, Object r) {
        PyList res = new PyList();
        Object xr = Py.add(x, r), yr = Py.add(y, r);
        for (Object e : iter(objectsOf(save))) {
            Object px = Py.asLong(splitAt(Py.get(e, "position"), ',', 0));
            if (Py.le(x, px) && Py.le(px, xr)) {
                Object py = Py.asLong(splitAt(Py.get(e, "position"), ',', 1));
                if (Py.le(y, py) && Py.le(py, yr)) res.add(e);
            }
        }
        return res;
    }

    // py: save_engine.py:49 create_backup
    public static Object createBackup(Object message) {
        Map<Object, Object> session = Ctx.session();
        double timestamp = Clock.toTimestamp(Clock.now());
        PyDict sub = new PyDict();
        for (Map.Entry<Object, Object> e : session.entrySet()) {
            String k = e.getKey() instanceof String ? (String) e.getKey() : null;
            if (k == null) continue;
            switch (k) {
                case "user_object": case "quests": case "battle": case "fleets": case "population": case "saved":
                case "saved_on": case "save_version": case "original_save_version": case "backup":
                    sub.put(k, e.getValue());
                    break;
                default:
            }
        }
        PyDict backup = (PyDict) Py.deepCopy(sub);
        session.put("backup", backup);
        session.put("saved_on", timestamp);
        backup.put("replaced_on", timestamp);
        backup.put("message", message);
        return null;
    }

    // STUB: py: save_engine.py:58 save_database_uri -- no sqlite/instance-folder migration here; just returns the URI.
    public static Object saveDatabaseUri(Object rootPath, Object instancePath) {
        return "sqlite:///" + new File(Ctx.gameDir, "save.db").getPath();
    }

    // py: save_engine.py:83 my_games_path
    public static Object myGamesPath() { return Ctx.gameDir; }
    // py: save_engine.py:87 install_path
    public static Object installPath() { return Ctx.gameDir; }
    // STUB: py: save_engine.py:91 base_path
    public static Object basePath() { return Ctx.gameDir; }
    // py: save_engine.py:95 log_path
    public static Object logPath() { return new File(Ctx.gameDir).exists() ? Ctx.gameDir : "."; }
    // py: save_engine.py:103 set_crash_log
    public static Object setCrashLog(Object toggle) { crashLog = toggle; return null; }
    // STUB (no-op): py: save_engine.py:109 exception_handler -- logging/editor popup is infra's job.
    public static Object exceptionHandler(Object excType, Object excValue, Object excTraceback) { return null; }

    // STUB: py: save_engine.py:135 get_all_sessions -- returns savesProvider's list (or empty).
    public static Object getAllSessions() {
        Supplier<Object> p = savesProvider;
        return p == null ? new PyList() : p.get();
    }
    // STUB: py: save_engine.py:143 decode_save -- serializer lives in the infra layer; returns None.
    public static Object decodeSave(Object serializedSave) { return null; }
    // STUB: py: save_engine.py:153 get_saves -- saves (dicts with 'user_object') from savesProvider.
    public static Object getSaves() {
        PyList r = new PyList();
        for (Object s : iter(getAllSessions()))
            if (s != null && Py.contains(s, "user_object")) r.add(s);
        return r;
    }

    // py: save_engine.py:157 enrich_save  (record_ may be a record dict with 'session_id', or the id itself)
    public static Object enrichSave(Object save, Object record_) {
        Object sid = record_ instanceof Map ? Py.get(record_, "session_id") : record_;
        Py.setItem(save, "session_id", sid);
        return save;
    }
    // STUB: py: save_engine.py:162 store_session -- delegates to saveStorer if set.
    public static Object storeSession(Object save) {
        java.util.function.Consumer<Object> c = saveStorer;
        if (c != null) c.accept(save);
        return null;
    }

    // py: save_engine.py:172 validate_save
    public static Object validateSave(Object save) { return validateSave(save, Boolean.FALSE); }

    private static boolean isInt(Object o) { return Py.isInt(o); }
    private static boolean isNum(Object o) { return Py.isInt(o) || o instanceof Double || o instanceof Float; }

    // py: save_engine.py:172 validate_save
    public static Object validateSave(Object save, Object blankAllowed) {
        Object player = getDict(save, "user_object", "userInfo", "player");
        PyDict empty = new PyDict();
        boolean ok = isInt(Py.get(player, "level", null))
                && isInt(Py.get(player, "uid", empty))
                && getDict(save, "user_object", "userInfo") != null && Py.get(getDict(save, "user_object", "userInfo"), "worldName", null) instanceof String
                && isNum(Py.get(player, "xp", empty))
                && isInt(Py.get(player, "playerResourceType", empty))
                && isNum(Py.get(getDict(save, "user_object", "userInfo", "world", "resources"), "coins", null))
                && isNum(Py.get(player, "socialXpGood", empty))
                && isInt(Py.get(player, "socialLevelGood", empty))
                && isNum(Py.get(player, "socialXpBad", empty))
                && isInt(Py.get(player, "socialLevelBad", empty));
        if (ok) return Boolean.TRUE;
        return Py.truthy(blankAllowed) && !Py.contains(save, "user_object");
    }

    // py: save_engine.py:187 get_dict
    public static Object getDict(Object... args) {
        Object acc = args[0];
        for (int i = 1; i < args.length; i++) {
            Object v = Py.get(acc, args[i], new PyDict());
            acc = v instanceof Map ? v : new PyDict();
        }
        return acc;
    }

    /** py class InvalidSaveException(Exception) */
    public static class InvalidSaveException extends PyException { public InvalidSaveException(String msg) { super("InvalidSaveException", msg); } }
}
