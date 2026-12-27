package com.rte.server.py;

import java.util.ArrayList;
import java.util.Collection;

/** Python list (and tuple, see {@link PyTuple}). */
public class PyList extends ArrayList<Object> {
    public PyList() { super(); }
    public PyList(Collection<?> c) { super(c); }
    public static PyList of(Object... items) {
        PyList l = new PyList();
        for (Object o : items) l.add(o);
        return l;
    }
    /** Python-style indexing (negative allowed). */
    public Object at(long i) { return Py.getItem(this, i); }
    @Override public boolean equals(Object o) { return o instanceof java.util.List && Py.eq(this, o); }
    @Override public int hashCode() { return super.hashCode(); }
    @Override public String toString() { return Py.repr(this); }
}
