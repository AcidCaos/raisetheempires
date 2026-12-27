package com.rte.server.amf;

import com.rte.server.py.PyDict;
import com.rte.server.py.PyList;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Decodes Flash Remoting (AMF0 envelope, AMF3 via 0x11) into the DESIGN.md value model. */
public final class AmfDecoder {
    private final byte[] buf;
    private int pos;

    // AMF0 reference table
    private final List<Object> refs0 = new ArrayList<>();
    // AMF3 tables (per body)
    private List<String> strs3 = new ArrayList<>();
    private List<Object> objs3 = new ArrayList<>();
    private List<Trait> traits3 = new ArrayList<>();

    private static final class Trait {
        String className;
        boolean externalizable;
        boolean dynamic;
        List<String> names = new ArrayList<>();
    }

    private AmfDecoder(byte[] b) { this.buf = b; }

    public static AmfMessage decode(byte[] data) {
        AmfDecoder d = new AmfDecoder(data);
        try {
            return d.readMessage();
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new AmfException("Unexpected end of AMF data at " + d.pos);
        }
    }

    /** Decode a single AMF0 value (testing helper). */
    public static Object decodeAmf0Value(byte[] data) {
        return new AmfDecoder(data).readAmf0();
    }

    // ---------------------------------------------------------------- primitives
    private int u8() {
        if (pos >= buf.length) throw new AmfException("Unexpected end of AMF data at " + pos);
        return buf[pos++] & 0xff;
    }

    private int u16() { return (u8() << 8) | u8(); }

    private int s16() { return (short) u16(); }

    private long u32() { return ((long) u16() << 16) | u16(); }

    private double dbl() {
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | u8();
        return Double.longBitsToDouble(v);
    }

    private byte[] bytes(long n) {
        if (n < 0 || pos + n > buf.length) throw new AmfException("Unexpected end of AMF data at " + pos);
        byte[] r = new byte[(int) n];
        System.arraycopy(buf, pos, r, 0, (int) n);
        pos += (int) n;
        return r;
    }

    private String utf(long n) { return new String(bytes(n), StandardCharsets.UTF_8); }

    // ---------------------------------------------------------------- envelope
    private AmfMessage readMessage() {
        AmfMessage m = new AmfMessage();
        m.version = u16();
        int hc = u16();
        for (int i = 0; i < hc; i++) {
            AmfHeader h = new AmfHeader();
            h.name = utf(u16());
            h.required = u8() != 0;
            u32(); // length
            refs0.clear();
            resetAmf3();
            h.data = readAmf0();
            m.headers.add(h);
        }
        int bc = u16();
        for (int i = 0; i < bc; i++) {
            AmfBody b = new AmfBody();
            b.target = utf(u16());
            b.response = utf(u16());
            u32(); // length
            refs0.clear();
            resetAmf3();
            if (pos < buf.length && (buf[pos] & 0xff) == 0x0a) {
                // pyamf: the top-level args array is not part of the reference table
                pos++;
                long n = u32();
                PyList l = new PyList();
                for (long k = 0; k < n; k++) l.add(readAmf0());
                b.data = l;
            } else {
                b.data = readAmf0();
            }
            m.bodies.add(b);
        }
        return m;
    }

    private void resetAmf3() {
        strs3 = new ArrayList<>();
        objs3 = new ArrayList<>();
        traits3 = new ArrayList<>();
    }

    // ---------------------------------------------------------------- AMF0
    private static Object number0(double x) {
        if (x == x && !Double.isInfinite(x) && x == Math.rint(x) && Math.abs(x) < 9.2e18
                && !(x == 0.0 && 1.0 / x < 0)) {
            return (long) x;
        }
        return x;
    }

    private Object readAmf0() {
        int t = u8();
        switch (t) {
            case 0x00: return number0(dbl());
            case 0x01: return u8() != 0;
            case 0x02: return utf(u16());
            case 0x03: {
                PyDict o = new PyDict();
                refs0.add(o);
                readAttrs0(o);
                return o;
            }
            case 0x05: return null;
            case 0x06: return null;
            case 0x07: {
                int idx = u16();
                if (idx >= refs0.size()) throw new AmfException("Unknown AMF0 reference " + idx);
                return refs0.get(idx);
            }
            case 0x08: {
                u32();
                int slot = refs0.size();
                PyDict o = new PyDict();
                refs0.add(o);
                readAttrs0Mixed(o);
                Object r = fixArray(o);
                refs0.set(slot, r);
                return r;
            }
            case 0x0a: {
                long n = u32();
                PyList l = new PyList();
                refs0.add(l);
                for (long k = 0; k < n; k++) l.add(readAmf0());
                return l;
            }
            case 0x0b: {
                double ms = dbl();
                s16();
                LocalDateTime d = fromMs(ms);
                refs0.add(d);
                return d;
            }
            case 0x0c: return utf(u32());
            case 0x0d: return null;
            case 0x0f: {
                String s = utf(u32());
                refs0.add(s);
                return s;
            }
            case 0x10: {
                String cn = utf(u16());
                AmfTypedObject o = new AmfTypedObject(cn);
                refs0.add(o);
                readAttrs0(o);
                return o;
            }
            case 0x11: {
                return readAmf3();
            }
            default:
                throw new AmfException("Unsupported AMF0 type 0x" + Integer.toHexString(t) + " at " + (pos - 1));
        }
    }

    private void readAttrs0(PyDict o) {
        while (true) {
            String k = utf(u16());
            if (k.isEmpty() && pos < buf.length && (buf[pos] & 0xff) == 0x09) {
                pos++;
                return;
            }
            o.put(k, readAmf0());
        }
    }

    private void readAttrs0Mixed(PyDict o) {
        while (true) {
            String k = utf(u16());
            if (k.isEmpty() && pos < buf.length && (buf[pos] & 0xff) == 0x09) {
                pos++;
                return;
            }
            o.put(intKey(k), readAmf0());
        }
    }

    private static Object intKey(String k) {
        int n = k.length();
        if (n == 0 || n > 18) return k;
        int i = 0;
        if (k.charAt(0) == '-' || k.charAt(0) == '+') {
            if (n == 1) return k;
            i = 1;
        }
        for (int j = i; j < n; j++) {
            char c = k.charAt(j);
            if (c < '0' || c > '9') return k;
        }
        return Long.parseLong(k);
    }

    /** py: _ruffle_fix_arrays - dict keyed exactly 0..n-1 becomes a list. */
    private static Object fixArray(PyDict o) {
        if (o.isEmpty()) return o;
        int n = o.size();
        for (int i = 0; i < n; i++) {
            if (!o.containsKey((long) i)) return o;
        }
        PyList l = new PyList();
        for (int i = 0; i < n; i++) l.add(o.get((long) i));
        return l;
    }

    private static LocalDateTime fromMs(double ms) {
        double secs = Math.floor(ms / 1000.0);
        double rem = ms - secs * 1000.0;
        long nanos = Math.round(rem * 1_000_000.0);
        return LocalDateTime.ofInstant(Instant.ofEpochSecond((long) secs, nanos), ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- AMF3
    private int u29() {
        int r = 0;
        for (int i = 0; i < 3; i++) {
            int b = u8();
            r = (r << 7) | (b & 0x7f);
            if ((b & 0x80) == 0) return r;
        }
        int b = u8();
        return (r << 8) | b;
    }

    private String str3() {
        int u = u29();
        if ((u & 1) == 0) {
            int idx = u >> 1;
            if (idx >= strs3.size()) throw new AmfException("Unknown AMF3 string ref " + idx);
            return strs3.get(idx);
        }
        int len = u >> 1;
        if (len == 0) return "";
        String s = utf(len);
        strs3.add(s);
        return s;
    }

    private Object readAmf3() {
        int t = u8();
        switch (t) {
            case 0x00: return null;
            case 0x01: return null;
            case 0x02: return Boolean.FALSE;
            case 0x03: return Boolean.TRUE;
            case 0x04: {
                int v = u29();
                if (v > 0x0fffffff) v -= 0x20000000;
                return (long) v;
            }
            case 0x05: return dbl();
            case 0x06: return str3();
            case 0x07:
            case 0x0b: {
                int u = u29();
                if ((u & 1) == 0) return ref3(u >> 1);
                String s = utf(u >> 1);
                objs3.add(s);
                return s;
            }
            case 0x08: {
                int u = u29();
                if ((u & 1) == 0) return ref3(u >> 1);
                LocalDateTime d = fromMs(dbl());
                objs3.add(d);
                return d;
            }
            case 0x09: return readArray3();
            case 0x0a: return readObject3();
            case 0x0c: {
                int u = u29();
                if ((u & 1) == 0) return ref3(u >> 1);
                byte[] b = bytes(u >> 1);
                objs3.add(b);
                return b;
            }
            case 0x0d:
            case 0x0e:
            case 0x0f:
            case 0x10: return readVector3(t);
            case 0x11: return readDict3();
            default:
                throw new AmfException("Unsupported AMF3 type 0x" + Integer.toHexString(t) + " at " + (pos - 1));
        }
    }

    private Object ref3(int idx) {
        if (idx >= objs3.size()) throw new AmfException("Unknown AMF3 object ref " + idx);
        return objs3.get(idx);
    }

    private Object readArray3() {
        int u = u29();
        if ((u & 1) == 0) return ref3(u >> 1);
        int n = u >> 1;
        int slot = objs3.size();
        String k = str3();
        if (k.isEmpty()) {
            PyList l = new PyList();
            objs3.add(l);
            for (int i = 0; i < n; i++) l.add(readAmf3());
            return l;
        }
        PyDict d = new PyDict();
        objs3.add(d);
        while (!k.isEmpty()) {
            d.put(intKey(k), readAmf3());
            k = str3();
        }
        for (int i = 0; i < n; i++) d.put((long) i, readAmf3());
        Object r = fixArray(d);
        objs3.set(slot, r);
        return r;
    }

    private Object readObject3() {
        int u = u29();
        if ((u & 1) == 0) return ref3(u >> 1);
        Trait tr;
        if ((u & 2) == 0) {
            int idx = u >> 2;
            if (idx >= traits3.size()) throw new AmfException("Unknown AMF3 trait ref " + idx);
            tr = traits3.get(idx);
        } else {
            tr = new Trait();
            tr.externalizable = (u & 4) != 0;
            tr.dynamic = (u & 8) != 0;
            int n = u >> 4;
            tr.className = str3();
            traits3.add(tr);
            for (int i = 0; i < n; i++) tr.names.add(str3());
        }
        int slot = objs3.size();
        if (tr.externalizable) {
            objs3.add(null);
            String cn = tr.className;
            Object v;
            if ("flex.messaging.io.ArrayCollection".equals(cn) || "flex.messaging.io.ObjectProxy".equals(cn)
                    || "flex.messaging.io.ArrayList".equals(cn)) {
                v = readAmf3();
            } else {
                throw new AmfException("Unsupported externalizable class " + cn);
            }
            objs3.set(slot, v);
            return v;
        }
        PyDict o = tr.className.isEmpty() ? new PyDict() : new AmfTypedObject(tr.className);
        objs3.add(o);
        for (String name : tr.names) o.put(name, readAmf3());
        if (tr.dynamic) {
            String k = str3();
            while (!k.isEmpty()) {
                o.put(k, readAmf3());
                k = str3();
            }
        }
        return o;
    }

    private Object readVector3(int t) {
        int u = u29();
        if ((u & 1) == 0) return ref3(u >> 1);
        int n = u >> 1;
        u8(); // fixed flag
        PyList l = new PyList();
        objs3.add(l);
        if (t == 0x10) str3(); // element type name
        for (int i = 0; i < n; i++) {
            switch (t) {
                case 0x0d: l.add((long) (int) u32()); break;
                case 0x0e: l.add(u32()); break;
                case 0x0f: l.add(dbl()); break;
                default: l.add(readAmf3());
            }
        }
        return l;
    }

    private Object readDict3() {
        int u = u29();
        if ((u & 1) == 0) return ref3(u >> 1);
        int n = u >> 1;
        u8(); // weak keys
        PyDict d = new PyDict();
        objs3.add(d);
        for (int i = 0; i < n; i++) {
            Object k = readAmf3();
            d.put(k, readAmf3());
        }
        return d;
    }
}
