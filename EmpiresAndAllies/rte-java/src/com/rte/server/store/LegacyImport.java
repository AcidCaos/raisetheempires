package com.rte.server.store;

import com.rte.server.py.PyDict;
import com.rte.server.py.PyList;
import com.rte.server.py.PyTuple;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads sessions written by the Python server (flask-session SQLAlchemy table rows).
 * Handles three formats: msgpack, magic-prefixed pickle ({@code \xc1RTEPKL1} + pickle protocol 5)
 * and raw pickle (protocol 2-5, older flask-session). Values map to the Java value model.
 */
public final class LegacyImport {
    private LegacyImport() {}

    private static final byte[] MAGIC = {(byte) 0xc1, 'R', 'T', 'E', 'P', 'K', 'L', '1'};

    /** Converts a DB column value ("session:<sid>") to the plain sid. */
    public static String sidOf(String sessionId) {
        return sessionId.startsWith("session:") ? sessionId.substring(8) : sessionId;
    }

    /** Decodes a session blob into a PyDict (null if the value is not a dict). */
    public static PyDict decodeSession(byte[] blob) {
        Object v = decode(blob);
        return v instanceof PyDict ? (PyDict) v : null;
    }

    public static Object decode(byte[] blob) {
        if (startsWith(blob, MAGIC)) {
            byte[] rest = java.util.Arrays.copyOfRange(blob, MAGIC.length, blob.length);
            return new Pickle(rest).load();
        }
        if (blob.length > 1 && (blob[0] & 0xff) == 0x80 && blob[1] >= 2 && blob[1] <= 5) {
            return new Pickle(blob).load();
        }
        return new MsgPack(blob).decodeAll();
    }

    /**
     * Imports (sessionIdColumn, data) pairs into the store. Rows that cannot be decoded or that are
     * not dicts are skipped. Returns the number of sessions imported. Existing sessions with the same
     * id are overwritten only when overwrite is true.
     */
    public static int importRows(SessionStore store, List<String> sessionIds, List<byte[]> blobs, boolean overwrite) {
        int n = 0;
        for (int i = 0; i < sessionIds.size(); i++) {
            String sid = sidOf(sessionIds.get(i));
            if (!SessionStore.validSid(sid)) continue;
            if (!overwrite && store.exists(sid)) continue;
            try {
                PyDict d = decodeSession(blobs.get(i));
                if (d == null) continue;
                store.put(sid, d);
                n++;
            } catch (Exception e) {
                System.err.println("LegacyImport: skipping " + sid + ": " + e);
            }
        }
        return n;
    }

    private static boolean startsWith(byte[] b, byte[] p) {
        if (b.length < p.length) return false;
        for (int i = 0; i < p.length; i++) if (b[i] != p[i]) return false;
        return true;
    }

    // =================================================================== msgpack
    static final class MsgPack {
        final byte[] b; int i = 0;
        MsgPack(byte[] b) { this.b = b; }

        Object decodeAll() {
            Object v = value();
            if (i != b.length) throw new IllegalStateException("msgpack: trailing data");
            return v;
        }

        long uN(int n) {
            long v = 0;
            for (int k = 0; k < n; k++) v = (v << 8) | (b[i++] & 0xffL);
            return v;
        }

        String str(int n) { String s = new String(b, i, n, StandardCharsets.UTF_8); i += n; return s; }
        byte[] bin(int n) { byte[] r = java.util.Arrays.copyOfRange(b, i, i + n); i += n; return r; }

        Object arr(int n) {
            PyList l = new PyList();
            for (int k = 0; k < n; k++) l.add(value());
            return l;
        }

        Object map(int n) {
            PyDict d = new PyDict();
            for (int k = 0; k < n; k++) { Object key = value(); d.put(key, value()); }
            return d;
        }

        Object ext(int n) {
            int type = b[i++];
            byte[] data = bin(n);
            if (type == -1) { // Timestamp -> naive UTC datetime (msgpack timestamp=3 gives aware datetime)
                long sec; int nano = 0;
                if (n == 4) sec = ((data[0] & 0xffL) << 24) | ((data[1] & 0xff) << 16) | ((data[2] & 0xff) << 8) | (data[3] & 0xff);
                else if (n == 8) {
                    long v = 0; for (byte x : data) v = (v << 8) | (x & 0xffL);
                    nano = (int) (v >>> 34); sec = v & 0x3ffffffffL;
                } else {
                    long ns = 0; for (int k = 0; k < 4; k++) ns = (ns << 8) | (data[k] & 0xffL);
                    long s = 0; for (int k = 4; k < 12; k++) s = (s << 8) | (data[k] & 0xffL);
                    nano = (int) ns; sec = s;
                }
                return LocalDateTime.ofEpochSecond(sec, nano, java.time.ZoneOffset.UTC);
            }
            return data;
        }

        Object value() {
            int t = b[i++] & 0xff;
            if (t <= 0x7f) return (long) t;
            if (t >= 0xe0) return (long) (byte) t;
            if (t >= 0xa0 && t <= 0xbf) return str(t & 0x1f);
            if (t >= 0x90 && t <= 0x9f) return arr(t & 0x0f);
            if (t >= 0x80 && t <= 0x8f) return map(t & 0x0f);
            switch (t) {
                case 0xc0: return null;
                case 0xc2: return Boolean.FALSE;
                case 0xc3: return Boolean.TRUE;
                case 0xc4: return bin((int) uN(1));
                case 0xc5: return bin((int) uN(2));
                case 0xc6: return bin((int) uN(4));
                case 0xc7: return ext((int) uN(1));
                case 0xc8: return ext((int) uN(2));
                case 0xc9: return ext((int) uN(4));
                case 0xca: return (double) Float.intBitsToFloat((int) uN(4));
                case 0xcb: return Double.longBitsToDouble(uN(8));
                case 0xcc: return uN(1);
                case 0xcd: return uN(2);
                case 0xce: return uN(4);
                case 0xcf: return uN(8); // uint64 above 2^63 would wrap; not produced by the game
                case 0xd0: return (long) (byte) uN(1);
                case 0xd1: return (long) (short) uN(2);
                case 0xd2: return (long) (int) uN(4);
                case 0xd3: return uN(8);
                case 0xd4: return ext(1);
                case 0xd5: return ext(2);
                case 0xd6: return ext(4);
                case 0xd7: return ext(8);
                case 0xd8: return ext(16);
                case 0xd9: return str((int) uN(1));
                case 0xda: return str((int) uN(2));
                case 0xdb: return str((int) uN(4));
                case 0xdc: return arr((int) uN(2));
                case 0xdd: return arr((int) uN(4));
                case 0xde: return map((int) uN(2));
                case 0xdf: return map((int) uN(4));
                default: throw new IllegalStateException("msgpack: bad type byte 0x" + Integer.toHexString(t));
            }
        }
    }

    // =================================================================== pickle
    /** Marker for a not-yet-built global (class / function). */
    static final class Global {
        final String module, name;
        Global(String m, String n) { module = m; name = n; }
        @Override public String toString() { return module + "." + name; }
    }

    /** Instance of an unknown class: kept as a dict with its state merged in. */
    static final class Mark { }
    private static final Mark MARK = new Mark();

    static final class Pickle {
        final byte[] b; int i = 0;
        final List<Object> stack = new ArrayList<>();
        final List<Integer> marks = new ArrayList<>();
        final Map<Integer, Object> memo = new HashMap<>();
        int memoCounter = 0;

        Pickle(byte[] b) { this.b = b; }

        Object pop() { return stack.remove(stack.size() - 1); }
        Object top() { return stack.get(stack.size() - 1); }
        void push(Object o) { stack.add(o); }

        List<Object> popMark() {
            int m = marks.remove(marks.size() - 1);
            List<Object> items = new ArrayList<>(stack.subList(m, stack.size()));
            while (stack.size() > m) stack.remove(stack.size() - 1);
            return items;
        }

        int u8() { return b[i++] & 0xff; }
        int u16() { int v = (b[i] & 0xff) | ((b[i + 1] & 0xff) << 8); i += 2; return v; }
        long u32() { long v = (b[i] & 0xffL) | ((b[i + 1] & 0xffL) << 8) | ((b[i + 2] & 0xffL) << 16) | ((b[i + 3] & 0xffL) << 24); i += 4; return v; }
        long i32() { return (int) u32(); }
        long u64() { long v = 0; for (int k = 7; k >= 0; k--) v = (v << 8) | (b[i + k] & 0xffL); i += 8; return v; }
        String utf8(long n) { String s = new String(b, i, (int) n, StandardCharsets.UTF_8); i += (int) n; return s; }
        byte[] raw(long n) { byte[] r = java.util.Arrays.copyOfRange(b, i, i + (int) n); i += (int) n; return r; }
        String line() {
            int s = i;
            while (b[i] != '\n') i++;
            String r = new String(b, s, i - s, StandardCharsets.ISO_8859_1);
            i++;
            return r;
        }

        void memoize(Object o) { memo.put(memoCounter++, o); }

        Object load() {
            while (true) {
                int op = u8();
                switch (op) {
                    case 0x80: u8(); break; // PROTO
                    case 0x95: i += 8; break; // FRAME
                    case '.': return pop(); // STOP
                    case '(': marks.add(stack.size()); break; // MARK
                    case '0': pop(); break; // POP
                    case '1': popMark(); break; // POP_MARK
                    case '2': push(top()); break; // DUP
                    case 'N': push(null); break;
                    case 0x88: push(Boolean.TRUE); break;
                    case 0x89: push(Boolean.FALSE); break;
                    case 'I': { String s = line(); if (s.equals("00")) push(Boolean.FALSE); else if (s.equals("01")) push(Boolean.TRUE); else push(Long.parseLong(s)); break; }
                    case 'J': push(i32()); break;
                    case 'K': push((long) u8()); break;
                    case 'M': push((long) u16()); break;
                    case 'L': { String s = line(); if (s.endsWith("L")) s = s.substring(0, s.length() - 1); push(Long.parseLong(s)); break; }
                    case 0x8a: { int n = u8(); push(longN(n)); break; }
                    case 0x8b: { long n = u32(); push(longN((int) n)); break; }
                    case 'F': push(Double.parseDouble(line())); break;
                    case 'G': { long v = 0; for (int k = 0; k < 8; k++) v = (v << 8) | (b[i++] & 0xffL); push(Double.longBitsToDouble(v)); break; }
                    case 'S': { String s = line(); push(s.substring(1, s.length() - 1)); break; }
                    case 'T': push(new String(raw(u32()), StandardCharsets.ISO_8859_1)); break;
                    case 'U': push(new String(raw(u8()), StandardCharsets.ISO_8859_1)); break;
                    case 'V': push(line()); break; // UNICODE (raw-unicode-escape; plain text assumed)
                    case 'X': push(utf8(u32())); break;
                    case 0x8c: push(utf8(u8())); break;
                    case 0x8d: push(utf8(u64())); break;
                    case 0x8e: push(raw(u64())); break; // BINBYTES8 (shares op with LONG_BINPUT? no: 0x8e)
                    case 'B': push(raw(u32())); break;
                    case 'C': push(raw(u8())); break;
                    case 0x96: push(raw(u64())); break; // BYTEARRAY8
                    case 0x97: break; // NEXT_BUFFER unsupported
                    case ']': push(new PyList()); break;
                    case ')': push(new PyTuple()); break;
                    case '}': push(new PyDict()); break;
                    case 0x8f: push(new java.util.LinkedHashSet<Object>()); break; // EMPTY_SET
                    case 0x90: { // ADDITEMS
                        List<Object> items = popMark();
                        @SuppressWarnings("unchecked") java.util.Set<Object> s = (java.util.Set<Object>) top();
                        s.addAll(items);
                        break;
                    }
                    case 0x91: { List<Object> items = popMark(); push(new PyList(items)); break; } // FROZENSET -> list
                    case 'l': { List<Object> items = popMark(); push(new PyList(items)); break; }
                    case 't': { List<Object> items = popMark(); push(new PyTuple(items)); break; }
                    case 0x85: { Object a = pop(); push(tuple(a)); break; }
                    case 0x86: { Object c = pop(), a = pop(); push(tuple(a, c)); break; }
                    case 0x87: { Object e = pop(), c = pop(), a = pop(); push(tuple(a, c, e)); break; }
                    case 'd': { List<Object> items = popMark(); PyDict d = new PyDict(); for (int k = 0; k + 1 < items.size(); k += 2) d.put(key(items.get(k)), items.get(k + 1)); push(d); break; }
                    case 'a': { Object v = pop(); addTo(top(), v); break; } // APPEND
                    case 'e': { List<Object> items = popMark(); Object t = top(); for (Object v : items) addTo(t, v); break; } // APPENDS
                    case 's': { Object v = pop(), k = pop(); setItem(top(), k, v); break; } // SETITEM
                    case 'u': { List<Object> items = popMark(); Object t = top(); for (int k = 0; k + 1 < items.size(); k += 2) setItem(t, items.get(k), items.get(k + 1)); break; }
                    case 0x93: { Object name = pop(), mod = pop(); push(new Global((String) mod, (String) name)); break; } // STACK_GLOBAL
                    case 'c': { String m = line(), n = line(); push(new Global(m, n)); break; }
                    case 'R': { Object args = pop(), f = pop(); push(reduce(f, args)); break; }
                    case 0x81: { Object args = pop(), cls = pop(); push(reduce(cls, args)); break; } // NEWOBJ
                    case 0x92: { pop(); Object args = pop(), cls = pop(); push(reduce(cls, args)); break; } // NEWOBJ_EX (kwargs ignored)
                    case 'o': { List<Object> items = popMark(); Object cls = items.get(0); push(reduce(cls, new PyTuple(items.subList(1, items.size())))); break; } // OBJ
                    case 'b': { Object st = pop(); build(top(), st); break; }
                    case 'q': memo.put(u8(), top()); break; // BINPUT
                    case 'r': memo.put((int) u32(), top()); break; // LONG_BINPUT
                    case 'p': memo.put(Integer.parseInt(line().trim()), top()); break; // PUT
                    case 0x94: memoize(top()); break; // MEMOIZE
                    case 'h': push(memo.get(u8())); break; // BINGET
                    case 'j': push(memo.get((int) u32())); break; // LONG_BINGET
                    case 'g': push(memo.get(Integer.parseInt(line().trim()))); break; // GET
                    case 'P': line(); push(null); break; // PERSID unsupported
                    case 'Q': pop(); push(null); break; // BINPERSID
                    default: throw new IllegalStateException("pickle: unsupported opcode 0x" + Integer.toHexString(op) + " at " + (i - 1));
                }
            }
        }

        /** LONG1/LONG4: n bytes little-endian two's complement (values beyond 64 bits are not expected). */
        Object longN(int n) {
            if (n == 0) return 0L;
            java.math.BigInteger v = new java.math.BigInteger(reverse(raw(n)));
            return v.bitLength() < 64 ? (Object) v.longValue() : (Object) v.doubleValue();
        }

        static byte[] reverse(byte[] x) {
            byte[] r = new byte[x.length];
            for (int k = 0; k < x.length; k++) r[k] = x[x.length - 1 - k];
            return r;
        }

        PyTuple tuple(Object... items) { PyTuple t = new PyTuple(); for (Object o : items) t.add(o); return t; }

        Object key(Object k) { return k instanceof PyList ? new PyTuple((PyList) k) : k; }

        @SuppressWarnings("unchecked")
        void addTo(Object target, Object v) {
            if (target instanceof List) ((List<Object>) target).add(v);
            else if (target instanceof java.util.Set) ((java.util.Set<Object>) target).add(v);
            else throw new IllegalStateException("pickle: APPEND to " + target);
        }

        @SuppressWarnings("unchecked")
        void setItem(Object target, Object k, Object v) {
            if (target instanceof Map) ((Map<Object, Object>) target).put(key(k), v);
            else throw new IllegalStateException("pickle: SETITEM on " + target);
        }

        @SuppressWarnings("unchecked")
        void build(Object obj, Object state) {
            if (obj instanceof Map) {
                if (state instanceof Map) ((Map<Object, Object>) obj).putAll((Map<Object, Object>) state);
                else if (state instanceof List && ((List<?>) state).size() == 2 && ((List<?>) state).get(1) instanceof Map) {
                    Object slots = ((List<?>) state).get(1);
                    ((Map<Object, Object>) obj).putAll((Map<Object, Object>) slots);
                }
            }
        }

        /** REDUCE / NEWOBJ for the handful of classes that show up in game sessions. */
        Object reduce(Object f, Object args) {
            List<?> a = args instanceof List ? (List<?>) args : new PyList();
            if (f instanceof Global) {
                Global g = (Global) f;
                String full = g.module + "." + g.name;
                switch (full) {
                    case "datetime.datetime": return makeDatetime(a);
                    case "datetime.date": return makeDatetime(a);
                    case "builtins.set": case "builtins.frozenset": return a.isEmpty() ? new PyList() : new PyList((List<?>) a.get(0));
                    case "builtins.list": return a.isEmpty() ? new PyList() : new PyList((List<?>) a.get(0));
                    case "builtins.tuple": return a.isEmpty() ? new PyTuple() : new PyTuple((List<?>) a.get(0));
                    case "builtins.dict": case "collections.OrderedDict": case "pyamf.ASObject": case "pyamf.amf3.ByteArray":
                        return new PyDict();
                    case "builtins.bytearray": return a.isEmpty() ? new byte[0] : a.get(0);
                    case "_codecs.encode": {
                        Object s = a.isEmpty() ? "" : a.get(0);
                        return s instanceof String ? ((String) s).getBytes(StandardCharsets.ISO_8859_1) : s;
                    }
                    case "copyreg._reconstructor": case "copy_reg._reconstructor": return new PyDict();
                    default:
                        // Unknown class: represent as a dict (state arrives through BUILD / SETITEMS).
                        PyDict d = new PyDict();
                        if (!g.module.equals("builtins")) d.put("$class", full);
                        return d;
                }
            }
            return new PyDict();
        }

        Object makeDatetime(List<?> a) {
            if (a.size() == 1 && a.get(0) instanceof byte[]) {
                byte[] s = (byte[]) a.get(0);
                if (s.length == 10) {
                    int year = ((s[0] & 0xff) << 8) | (s[1] & 0xff);
                    int month = s[2] & 0xff, day = s[3] & 0xff, hh = s[4] & 0xff, mm = s[5] & 0xff, ss = s[6] & 0xff;
                    int us = ((s[7] & 0xff) << 16) | ((s[8] & 0xff) << 8) | (s[9] & 0xff);
                    return LocalDateTime.of(year, month, day, hh, mm, ss, us * 1000);
                }
                if (s.length == 4) return LocalDateTime.of(((s[0] & 0xff) << 8) | (s[1] & 0xff), s[2] & 0xff, s[3] & 0xff, 0, 0);
            }
            if (a.size() == 1 && a.get(0) instanceof String) { // latin-1 str state (protocol 2 text)
                return makeDatetime(java.util.Collections.singletonList(((String) a.get(0)).getBytes(StandardCharsets.ISO_8859_1)));
            }
            if (a.size() >= 3) {
                long[] v = new long[7];
                for (int k = 0; k < a.size() && k < 7; k++) v[k] = ((Number) a.get(k)).longValue();
                return LocalDateTime.of((int) v[0], (int) v[1], (int) v[2], (int) v[3], (int) v[4], (int) v[5], (int) v[6] * 1000);
            }
            return new PyDict();
        }
    }
}
