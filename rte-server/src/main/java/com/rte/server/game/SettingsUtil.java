package com.rte.server.game;

import com.rte.server.py.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Small Python-semantics helpers shared by the settings/state-machine ports (package private). */
final class SettingsUtil {
    private SettingsUtil() {}

    /** Python `for x in obj`: list -> items, dict -> keys, str -> characters; anything else TypeError. */
    static List<Object> iter(Object o) {
        if (o instanceof List) return (List<Object>) o;
        if (o instanceof Map) return new ArrayList<>(((Map<Object, Object>) o).keySet());
        if (o instanceof String) {
            List<Object> r = new ArrayList<>();
            ((String) o).codePoints().forEach(cp -> r.add(new String(Character.toChars(cp))));
            return r;
        }
        throw PyException.typeError("'" + Py.typeName(o) + "' object is not iterable");
    }

    /** simple_list() of game_settings.py / quest_settings.py. */
    static PyList simpleList(Object raw) {
        if (raw instanceof String && ((String) raw).isEmpty()) return new PyList();
        if (raw instanceof PyList) return (PyList) raw;
        if (raw instanceof List) return new PyList((List<?>) raw);
        PyList r = new PyList();
        r.add(raw);
        return r;
    }

    /** Python min(a, b) (returns a unless b < a). */
    static Object min(Object a, Object b) { return Py.lt(b, a) ? b : a; }
    /** Python max(a, b) (returns a unless b > a). */
    static Object max(Object a, Object b) { return Py.gt(b, a) ? b : a; }

    /** d[k] += delta (KeyError if missing). */
    static void inc(Object d, Object k, Object delta) { Py.setItem(d, k, Py.add(Py.get(d, k), delta)); }
    static void dec(Object d, Object k, Object delta) { Py.setItem(d, k, Py.sub(Py.get(d, k), delta)); }

    /** int(d.get(key, dflt)) */
    static long intGet(Object d, String key, Object dflt) { return Py.asLong(Py.get(d, key, dflt)); }

    /** int(d.get(key, '0').split('|')[0]) */
    static long pipeInt(Object d, String key) {
        Object v = Py.get(d, key, "0");
        if (!(v instanceof String)) throw new PyException("AttributeError", "'" + Py.typeName(v) + "' object has no attribute 'split'");
        String s = (String) v;
        int i = s.indexOf('|');
        return Py.asLong(i < 0 ? s : s.substring(0, i));
    }

    /** s.split(sep)[idx] for a single-char separator. */
    static String splitAt(Object o, char sep, int idx) {
        if (!(o instanceof String)) throw new PyException("AttributeError", "'" + Py.typeName(o) + "' object has no attribute 'split'");
        String s = (String) o;
        int start = 0;
        for (int n = 0; ; n++) {
            int e = s.indexOf(sep, start);
            if (n == idx) return e < 0 ? s.substring(start) : s.substring(start, e);
            if (e < 0) throw PyException.indexError("list index out of range");
            start = e + 1;
        }
    }

    static PyDict emptyDict() { return new PyDict(); }

    static PyException unpackError(int got) {
        return got == 0 ? PyException.valueError("not enough values to unpack (expected 1, got 0)")
                        : PyException.valueError("too many values to unpack (expected 1)");
    }
}
