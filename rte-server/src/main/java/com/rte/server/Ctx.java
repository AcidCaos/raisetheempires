package com.rte.server;

import com.rte.server.py.PyDict;

/**
 * Per-request context, replacing Flask's {@code session} and {@code request} globals.
 * The gateway sets it before handling a call and clears it afterwards (one thread per call).
 */
public final class Ctx {
    private static final ThreadLocal<Ctx> CURRENT = new ThreadLocal<>();

    /** Folder holding the game files (Python: install_path() / my_games_path()). */
    public static volatile String gameDir = ".";

    public final PyDict session;     // flask.session contents (mutable)
    public final String sid;         // flask session.sid (cookie value)
    public final java.util.Map<String, String> args;   // request.args (query string)
    public final PyDict g = new PyDict();              // flask.g: per-request scratch values

    public Ctx(PyDict session, String sid, java.util.Map<String, String> args) {
        this.session = session;
        this.sid = sid;
        this.args = args == null ? java.util.Collections.emptyMap() : args;
    }

    public static void set(Ctx c) { CURRENT.set(c); }
    public static void clear() { CURRENT.remove(); }
    public static Ctx get() {
        Ctx c = CURRENT.get();
        if (c == null) throw new IllegalStateException("no request context");
        return c;
    }
    /** Python: session */
    public static PyDict session() { return get().session; }
    /** Python: session.sid */
    public static String sid() { return get().sid; }
    /** Python: flask.g */
    public static PyDict g() { return get().g; }
}
