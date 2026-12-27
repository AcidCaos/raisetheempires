package com.rte.server.py;

import java.util.Collection;

/** Marker subclass of PyList for values that were Python tuples (only matters for repr and TaggedJson.dump). */
public class PyTuple extends PyList {
    public PyTuple() { super(); }
    public PyTuple(Collection<?> c) { super(c); }
}
