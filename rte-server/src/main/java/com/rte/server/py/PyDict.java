package com.rte.server.py;

import java.util.LinkedHashMap;
import java.util.Map;

/** Python dict (insertion ordered). */
public class PyDict extends LinkedHashMap<Object, Object> {
    public PyDict() { super(); }
    public PyDict(Map<?, ?> m) { super(m); }
    /** Fluent put. */
    public PyDict set(Object k, Object v) { put(k, v); return this; }
    /** d.get(key, dflt) */
    public Object get(Object key, Object dflt) { return Py.get(this, key, dflt); }
    /** Empty dict of the same runtime class (used by deepCopy); copies a String `className` field if present. */
    public PyDict copyShell() {
        if (getClass() == PyDict.class) return new PyDict();
        try {
            PyDict d = getClass().getDeclaredConstructor().newInstance();
            for (Class<?> c = getClass(); c != PyDict.class && c != null; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    f.set(d, f.get(this));
                }
            }
            return d;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return new PyDict();
        }
    }
    @Override public boolean equals(Object o) { return o instanceof Map && Py.eq(this, o); }
    @Override public int hashCode() { return super.hashCode(); }
    @Override public String toString() { return Py.repr(this); }
}
