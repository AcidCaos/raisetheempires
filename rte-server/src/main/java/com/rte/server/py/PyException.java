package com.rte.server.py;

/** A Python exception (KeyError, IndexError, ValueError, TypeError, ZeroDivisionError ...). */
public class PyException extends RuntimeException {
    public final String pyType;
    public PyException(String pyType, String message) {
        super(message == null ? pyType : pyType + ": " + message);
        this.pyType = pyType;
    }
    public PyException(String pyType) { this(pyType, null); }
    public static PyException keyError(Object key) { return new PyException("KeyError", Py.repr(key)); }
    public static PyException indexError(String m) { return new PyException("IndexError", m); }
    public static PyException valueError(String m) { return new PyException("ValueError", m); }
    public static PyException typeError(String m) { return new PyException("TypeError", m); }
    public static PyException zeroDivision(String m) { return new PyException("ZeroDivisionError", m); }
}
