package com.rte.server.py;

import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Corpus tag format (tools/record_server.py tag()). */
public final class TaggedJson {
    private TaggedJson() {}

    /** Rebuild Python-model values from parsed tagged JSON (output of Json.parse). */
    public static Object load(Object o) {
        if (o instanceof List) {
            PyList l = new PyList();
            for (Object x : (List<?>) o) l.add(load(x));
            return l;
        }
        if (o instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) o;
            Object t = m.get("$t");
            if (t instanceof String) return loadTagged((String) t, m);
            PyDict d = new PyDict();
            for (Map.Entry<?, ?> e : m.entrySet()) d.put(e.getKey(), load(e.getValue()));
            return d;
        }
        return o;
    }

    private static Object loadTagged(String t, Map<?, ?> m) {
        switch (t) {
            case "float": return parseFloat((String) m.get("v"));
            case "dict": {
                PyDict d = new PyDict();
                for (Object it : (List<?>) m.get("items")) {
                    List<?> kv = (List<?>) it;
                    d.put(load(kv.get(0)), load(kv.get(1)));
                }
                return d;
            }
            case "tuple": {
                PyTuple l = new PyTuple();
                for (Object x : (List<?>) m.get("v")) l.add(load(x));
                return l;
            }
            case "datetime": return LocalDateTime.parse((String) m.get("v"));
            case "bytes": return Base64.getDecoder().decode((String) m.get("v"));
            case "struct": {
                PyDict d = new PyDict();
                d.put("type", m.get("cls"));
                for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("fields")).entrySet()) d.put(e.getKey(), load(e.getValue()));
                return d;
            }
            case "repr": {
                PyDict d = new PyDict();
                d.put("$repr", m.get("cls"));
                d.put("v", m.get("v"));
                return d;
            }
            default: throw PyException.valueError("unknown tag " + t);
        }
    }

    private static double parseFloat(String v) {
        switch (v) {
            case "inf": return Double.POSITIVE_INFINITY;
            case "-inf": return Double.NEGATIVE_INFINITY;
            case "nan": return Double.NaN;
            default: return Double.parseDouble(v);
        }
    }

    /** Inverse of load: produce tagged-JSON structure (feed to Json.dump). */
    public static Object dump(Object v) {
        if (v == null || v instanceof Boolean || v instanceof String) return v;
        if (v instanceof Long) return v;
        if (v instanceof Integer) return ((Integer) v).longValue();
        if (v instanceof Double || v instanceof Float) return Py.dict("$t", "float", "v", Py.reprFloat(((Number) v).doubleValue()));
        if (v instanceof PyTuple) {
            PyList l = new PyList();
            for (Object x : (List<?>) v) l.add(dump(x));
            return Py.dict("$t", "tuple", "v", l);
        }
        if (v instanceof List) {
            PyList l = new PyList();
            for (Object x : (List<?>) v) l.add(dump(x));
            return l;
        }
        if (v instanceof LocalDateTime) return Py.dict("$t", "datetime", "v", Py.dtString((LocalDateTime) v, 'T'));
        if (v instanceof byte[]) return Py.dict("$t", "bytes", "v", Base64.getEncoder().encodeToString((byte[]) v));
        if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            if (m.size() == 2 && m.containsKey("$repr") && m.containsKey("v"))
                return Py.dict("$t", "repr", "cls", m.get("$repr"), "v", m.get("v"));
            if ("BattleContext".equals(m.get("type"))) {
                PyDict f = new PyDict();
                for (Map.Entry<?, ?> e : m.entrySet()) if (!"type".equals(e.getKey())) f.put(e.getKey(), dump(e.getValue()));
                return Py.dict("$t", "struct", "cls", "BattleContext", "fields", f);
            }
            boolean allStr = true;
            for (Object k : m.keySet()) if (!(k instanceof String)) { allStr = false; break; }
            if (allStr && !m.containsKey("$t")) {
                PyDict d = new PyDict();
                for (Map.Entry<?, ?> e : m.entrySet()) d.put(e.getKey(), dump(e.getValue()));
                return d;
            }
            PyList items = new PyList();
            for (Map.Entry<?, ?> e : m.entrySet()) items.add(Py.list(dump(e.getKey()), dump(e.getValue())));
            return Py.dict("$t", "dict", "items", items);
        }
        throw PyException.typeError("cannot tag " + v.getClass());
    }
}
