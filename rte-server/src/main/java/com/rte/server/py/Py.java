package com.rte.server.py;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Python semantics helpers over the dynamic value model (null, Boolean, Long, Double, String, PyList, PyDict, LocalDateTime, byte[]). */
public final class Py {
    private Py() {}

    // ---------------------------------------------------------------- construction
    public static PyList list(Object... items) {
        PyList l = new PyList();
        for (Object o : items) l.add(o);
        return l;
    }
    public static PyList tuple(Object... items) {
        PyList l = new PyTuple();
        for (Object o : items) l.add(o);
        return l;
    }
    public static PyDict dict(Object... kv) {
        if ((kv.length & 1) != 0) throw new IllegalArgumentException("odd number of dict args");
        PyDict d = new PyDict();
        for (int i = 0; i < kv.length; i += 2) d.put(kv[i], kv[i + 1]);
        return d;
    }

    // ---------------------------------------------------------------- type predicates
    public static boolean isInt(Object o) { return o instanceof Long || o instanceof Boolean || o instanceof Integer; }
    public static boolean isNum(Object o) { return o instanceof Number || o instanceof Boolean; }
    private static boolean isFloat(Object o) { return o instanceof Double || o instanceof Float; }

    private static long lv(Object o) {
        if (o instanceof Long) return (Long) o;
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        return ((Number) o).longValue();
    }
    private static double dv(Object o) {
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        return ((Number) o).doubleValue();
    }

    // ---------------------------------------------------------------- truthiness / equality / ordering
    public static boolean truthy(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Long) return (Long) o != 0;
        if (o instanceof Double) return (Double) o != 0.0;
        if (o instanceof String) return !((String) o).isEmpty();
        if (o instanceof Number) return ((Number) o).doubleValue() != 0.0;
        if (o instanceof java.util.Collection) return !((java.util.Collection<?>) o).isEmpty();
        if (o instanceof Map) return !((Map<?, ?>) o).isEmpty();
        if (o instanceof byte[]) return ((byte[]) o).length != 0;
        return true;
    }

    public static boolean eq(Object a, Object b) {
        if (a == b) return !(a instanceof Double && ((Double) a).isNaN());
        if (a == null || b == null) return false;
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) {
                if (isFloat(a) && isFloat(b)) return dv(a) == dv(b);
                return cmpIntFloat(a, b) == 0;
            }
            return lv(a) == lv(b);
        }
        if (a instanceof String) return a.equals(b);
        if (a instanceof List && b instanceof List) {
            List<?> x = (List<?>) a, y = (List<?>) b;
            if (x.size() != y.size()) return false;
            for (int i = 0; i < x.size(); i++) if (!eq(x.get(i), y.get(i))) return false;
            return true;
        }
        if (a instanceof Map && b instanceof Map) {
            Map<?, ?> x = (Map<?, ?>) a, y = (Map<?, ?>) b;
            if (x.size() != y.size()) return false;
            for (Map.Entry<?, ?> e : x.entrySet()) {
                Object k = e.getKey();
                Object yv = y.get(k);
                if (yv == null && !y.containsKey(k)) {
                    Object nk = normKey(k);
                    if (nk == k || !y.containsKey(nk)) return false;
                    yv = y.get(nk);
                }
                if (!eq(e.getValue(), yv)) return false;
            }
            return true;
        }
        if (a instanceof byte[] && b instanceof byte[]) return java.util.Arrays.equals((byte[]) a, (byte[]) b);
        if (a instanceof LocalDateTime && b instanceof LocalDateTime) return a.equals(b);
        return false;
    }

    /** exact comparison of an int-ish and a float-ish (either order); NaN -> 2 (unordered). */
    private static int cmpIntFloat(Object a, Object b) {
        boolean af = isFloat(a);
        if (af && !isFloat(b)) { int c = cmpIntFloat(b, a); return c == 2 ? 2 : -c; }
        // a is int, b is float
        double d = dv(b);
        if (Double.isNaN(d)) return 2;
        long l = lv(a);
        if (Double.isInfinite(d)) return d > 0 ? -1 : 1;
        if (l > -(1L << 53) && l < (1L << 53)) return Double.compare((double) l, d == 0.0 ? 0.0 : d) ;
        return new BigDecimal(l).compareTo(new BigDecimal(d));
    }

    private static int cmpCodePoints(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            int x = a.codePointAt(i), y = b.codePointAt(j);
            if (x != y) return x < y ? -1 : 1;
            i += Character.charCount(x); j += Character.charCount(y);
        }
        return i < a.length() ? 1 : (j < b.length() ? -1 : 0);
    }

    /** Python ordering: negative, 0, positive. Raises TypeError for unorderable types. */
    public static int compare(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) {
                if (isFloat(a) && isFloat(b)) {
                    double x = dv(a), y = dv(b);
                    return x < y ? -1 : x > y ? 1 : 0;
                }
                int c = cmpIntFloat(a, b);
                return c == 2 ? 0 : c;
            }
            return Long.compare(lv(a), lv(b));
        }
        if (a instanceof String && b instanceof String) return cmpCodePoints((String) a, (String) b);
        if (a instanceof List && b instanceof List) {
            List<?> x = (List<?>) a, y = (List<?>) b;
            int n = Math.min(x.size(), y.size());
            for (int i = 0; i < n; i++) {
                if (!eq(x.get(i), y.get(i))) return compare(x.get(i), y.get(i));
            }
            return Integer.compare(x.size(), y.size());
        }
        if (a instanceof LocalDateTime && b instanceof LocalDateTime) return ((LocalDateTime) a).compareTo((LocalDateTime) b);
        throw PyException.typeError("'<' not supported between instances of '" + typeName(a) + "' and '" + typeName(b) + "'");
    }
    public static boolean lt(Object a, Object b) { return nanSafe(a, b) && compare(a, b) < 0; }
    public static boolean le(Object a, Object b) { return nanSafe(a, b) && compare(a, b) <= 0; }
    public static boolean gt(Object a, Object b) { return nanSafe(a, b) && compare(a, b) > 0; }
    public static boolean ge(Object a, Object b) { return nanSafe(a, b) && compare(a, b) >= 0; }
    private static boolean nanSafe(Object a, Object b) {
        return !((a instanceof Double && ((Double) a).isNaN()) || (b instanceof Double && ((Double) b).isNaN()));
    }

    public static String typeName(Object o) {
        if (o == null) return "NoneType";
        if (o instanceof Boolean) return "bool";
        if (o instanceof Long || o instanceof Integer) return "int";
        if (o instanceof Double) return "float";
        if (o instanceof String) return "str";
        if (o instanceof PyTuple) return "tuple";
        if (o instanceof List) return "list";
        if (o instanceof Map) return "dict";
        if (o instanceof byte[]) return "bytes";
        if (o instanceof LocalDateTime) return "datetime";
        return o.getClass().getSimpleName();
    }

    // ---------------------------------------------------------------- item access
    /** Key normalization so that True/1/1.0 hit the same dict slot. */
    private static Object normKey(Object k) {
        if (k instanceof Boolean) return ((Boolean) k) ? 1L : 0L;
        if (k instanceof Integer) return ((Integer) k).longValue();
        if (k instanceof Double) {
            double d = (Double) k;
            if (d == Math.rint(d) && Math.abs(d) < 9.2e18) return (long) d;
        }
        return k;
    }

    /** d[key] / seq[index] / attribute-style access; KeyError / IndexError otherwise. */
    public static Object get(Object container, Object key) {
        if (container instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) container;
            Object v = m.get(key);
            if (v != null || m.containsKey(key)) return v;
            Object nk = normKey(key);
            if (nk != key) { v = m.get(nk); if (v != null || m.containsKey(nk)) return v; }
            throw PyException.keyError(key);
        }
        if (container instanceof List || container instanceof String || container instanceof byte[]) {
            if (!isInt(key)) throw PyException.typeError("indices must be integers or slices, not " + typeName(key));
            return getItem(container, lv(key));
        }
        if (container == null) throw PyException.typeError("'NoneType' object is not subscriptable");
        throw PyException.typeError("'" + typeName(container) + "' object is not subscriptable");
    }

    /** d.get(key, dflt) */
    public static Object get(Object container, Object key, Object dflt) {
        if (container instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) container;
            Object v = m.get(key);
            if (v != null || m.containsKey(key)) return v;
            Object nk = normKey(key);
            if (nk != key) { v = m.get(nk); if (v != null || m.containsKey(nk)) return v; }
            return dflt;
        }
        if (container == null) throw new PyException("AttributeError", "'NoneType' object has no attribute 'get'");
        throw new PyException("AttributeError", "'" + typeName(container) + "' object has no attribute 'get'");
    }

    public static Object getItem(Object seq, long index) {
        if (seq instanceof List) {
            List<?> l = (List<?>) seq;
            long i = index < 0 ? index + l.size() : index;
            if (i < 0 || i >= l.size()) throw PyException.indexError("list index out of range");
            return l.get((int) i);
        }
        if (seq instanceof String) {
            String s = (String) seq;
            int n = s.codePointCount(0, s.length());
            long i = index < 0 ? index + n : index;
            if (i < 0 || i >= n) throw PyException.indexError("string index out of range");
            int off = s.offsetByCodePoints(0, (int) i);
            return new String(Character.toChars(s.codePointAt(off)));
        }
        if (seq instanceof byte[]) {
            byte[] b = (byte[]) seq;
            long i = index < 0 ? index + b.length : index;
            if (i < 0 || i >= b.length) throw PyException.indexError("index out of range");
            return (long) (b[(int) i] & 0xff);
        }
        if (seq instanceof Map) return get(seq, index);
        throw PyException.typeError("'" + typeName(seq) + "' object is not subscriptable");
    }

    /** seq[i] = v / d[k] = v */
    @SuppressWarnings("unchecked")
    public static void setItem(Object container, Object key, Object value) {
        if (container instanceof Map) { ((Map<Object, Object>) container).put(key, value); return; }
        if (container instanceof List) {
            List<Object> l = (List<Object>) container;
            long i = lv(key);
            if (i < 0) i += l.size();
            if (i < 0 || i >= l.size()) throw PyException.indexError("list assignment index out of range");
            l.set((int) i, value);
            return;
        }
        throw PyException.typeError("'" + typeName(container) + "' object does not support item assignment");
    }

    /** seq[start:stop] (null bounds allowed). */
    public static Object slice(Object seq, Long start, Long stop) {
        int n = (int) len(seq);
        int s = sliceBound(start, n, 0), e = sliceBound(stop, n, n);
        if (e < s) e = s;
        if (seq instanceof List) {
            PyList r = (seq instanceof PyTuple) ? new PyTuple() : new PyList();
            r.addAll(((List<?>) seq).subList(s, e));
            return r;
        }
        if (seq instanceof String) {
            String str = (String) seq;
            return str.substring(str.offsetByCodePoints(0, s), str.offsetByCodePoints(0, e));
        }
        if (seq instanceof byte[]) return java.util.Arrays.copyOfRange((byte[]) seq, s, e);
        throw PyException.typeError("'" + typeName(seq) + "' object is not subscriptable");
    }
    private static int sliceBound(Long v, int n, int dflt) {
        if (v == null) return dflt;
        long x = v;
        if (x < 0) x += n;
        return (int) Math.max(0, Math.min(n, x));
    }

    public static boolean contains(Object container, Object item) {
        if (container instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) container;
            if (m.containsKey(item)) return true;
            Object nk = normKey(item);
            return nk != item && m.containsKey(nk);
        }
        if (container instanceof String) {
            if (!(item instanceof String)) throw PyException.typeError("'in <string>' requires string as left operand, not " + typeName(item));
            return ((String) container).contains((String) item);
        }
        if (container instanceof List) {
            for (Object o : (List<?>) container) if (o == item || eq(o, item)) return true;
            return false;
        }
        if (container instanceof byte[]) {
            if (isInt(item)) { long v = lv(item); for (byte b : (byte[]) container) if ((b & 0xff) == v) return true; }
            return false;
        }
        throw PyException.typeError("argument of type '" + typeName(container) + "' is not iterable");
    }

    public static long len(Object o) {
        if (o instanceof String) { String s = (String) o; return s.codePointCount(0, s.length()); }
        if (o instanceof java.util.Collection) return ((java.util.Collection<?>) o).size();
        if (o instanceof Map) return ((Map<?, ?>) o).size();
        if (o instanceof byte[]) return ((byte[]) o).length;
        throw PyException.typeError("object of type '" + typeName(o) + "' has no len()");
    }

    // ---------------------------------------------------------------- conversions
    /** int(o) */
    public static long asLong(Object o) {
        if (o instanceof Long) return (Long) o;
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        if (o instanceof Integer) return (Integer) o;
        if (o instanceof Double) {
            double d = (Double) o;
            if (Double.isNaN(d)) throw PyException.valueError("cannot convert float NaN to integer");
            if (Double.isInfinite(d)) throw new PyException("OverflowError", "cannot convert float infinity to integer");
            return (long) d;
        }
        if (o instanceof String) {
            try { return Long.parseLong(Py.strip((String) o).replace("_", "")); }
            catch (NumberFormatException e) { throw PyException.valueError("invalid literal for int() with base 10: " + repr(o)); }
        }
        throw PyException.typeError("int() argument must be a string or a real number, not '" + typeName(o) + "'");
    }
    /** float(o) */
    public static double asDouble(Object o) {
        if (o instanceof Double) return (Double) o;
        if (o instanceof Number) return ((Number) o).doubleValue();
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        if (o instanceof String) {
            String s = Py.strip((String) o).toLowerCase().replace("_", "");
            switch (s) {
                case "inf": case "+inf": case "infinity": case "+infinity": return Double.POSITIVE_INFINITY;
                case "-inf": case "-infinity": return Double.NEGATIVE_INFINITY;
                case "nan": case "+nan": case "-nan": return Double.NaN;
                default:
            }
            try {
                if (s.isEmpty() || s.endsWith("d") || s.endsWith("f") || s.startsWith("0x")) throw new NumberFormatException();
                return Double.parseDouble(s);
            } catch (NumberFormatException e) { throw PyException.valueError("could not convert string to float: " + repr(o)); }
        }
        throw PyException.typeError("float() argument must be a string or a real number, not '" + typeName(o) + "'");
    }

    public static String str(Object o) {
        if (o instanceof String) return (String) o;
        if (o instanceof LocalDateTime) return dtString((LocalDateTime) o, ' ');
        return repr(o);
    }

    // ---------------------------------------------------------------- repr
    public static String repr(Object o) {
        StringBuilder sb = new StringBuilder();
        repr(o, sb);
        return sb.toString();
    }

    private static void repr(Object o, StringBuilder sb) {
        if (o == null) sb.append("None");
        else if (o instanceof Boolean) sb.append(((Boolean) o) ? "True" : "False");
        else if (o instanceof Long || o instanceof Integer) sb.append(o.toString());
        else if (o instanceof Double) sb.append(reprFloat((Double) o));
        else if (o instanceof Float) sb.append(reprFloat(((Float) o).doubleValue()));
        else if (o instanceof String) reprStr((String) o, sb);
        else if (o instanceof List) {
            boolean tup = o instanceof PyTuple;
            List<?> l = (List<?>) o;
            sb.append(tup ? '(' : '[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(", ");
                repr(l.get(i), sb);
            }
            if (tup && l.size() == 1) sb.append(',');
            sb.append(tup ? ')' : ']');
        } else if (o instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                repr(e.getKey(), sb);
                sb.append(": ");
                repr(e.getValue(), sb);
            }
            sb.append('}');
        } else if (o instanceof byte[]) {
            byte[] b = (byte[]) o;
            boolean sq = true, dq = false;
            for (byte x : b) { if (x == '\'') dq = true; }
            for (byte x : b) { if (x == '"') sq = false; }
            char q = (dq && sq) ? '"' : '\'';
            if (dq && !sq) q = '\'';
            sb.append('b').append(q);
            for (byte x : b) {
                int c = x & 0xff;
                if (c == q || c == '\\') sb.append('\\').append((char) c);
                else if (c == '\t') sb.append("\\t");
                else if (c == '\n') sb.append("\\n");
                else if (c == '\r') sb.append("\\r");
                else if (c < 32 || c >= 127) sb.append(String.format("\\x%02x", c));
                else sb.append((char) c);
            }
            sb.append(q);
        } else if (o instanceof LocalDateTime) {
            LocalDateTime t = (LocalDateTime) o;
            sb.append("datetime.datetime(").append(t.getYear()).append(", ").append(t.getMonthValue()).append(", ")
              .append(t.getDayOfMonth()).append(", ").append(t.getHour()).append(", ").append(t.getMinute());
            int micro = t.getNano() / 1000;
            if (t.getSecond() != 0 || micro != 0) sb.append(", ").append(t.getSecond());
            if (micro != 0) sb.append(", ").append(micro);
            sb.append(')');
        } else sb.append(o.toString());
    }

    /** datetime.isoformat() (sep 'T') / str() (sep ' ') */
    public static String dtString(LocalDateTime t, char sep) {
        StringBuilder sb = new StringBuilder(26);
        int y = t.getYear();
        pad(sb, y, 4); sb.append('-'); pad(sb, t.getMonthValue(), 2); sb.append('-'); pad(sb, t.getDayOfMonth(), 2);
        sb.append(sep);
        pad(sb, t.getHour(), 2); sb.append(':'); pad(sb, t.getMinute(), 2); sb.append(':'); pad(sb, t.getSecond(), 2);
        int micro = t.getNano() / 1000;
        if (micro != 0) { sb.append('.'); pad(sb, micro, 6); }
        return sb.toString();
    }
    private static void pad(StringBuilder sb, int v, int w) {
        String s = Integer.toString(v);
        for (int i = s.length(); i < w; i++) sb.append('0');
        sb.append(s);
    }

    private static boolean printable(int cp) {
        if (cp == ' ') return true;
        switch (Character.getType(cp)) {
            case Character.CONTROL: case Character.FORMAT: case Character.SURROGATE: case Character.PRIVATE_USE:
            case Character.UNASSIGNED: case Character.LINE_SEPARATOR: case Character.PARAGRAPH_SEPARATOR:
            case Character.SPACE_SEPARATOR:
                return false;
            default: return true;
        }
    }

    public static void reprStr(String s, StringBuilder sb) {
        char q = '\'';
        if (s.indexOf('\'') >= 0 && s.indexOf('"') < 0) q = '"';
        sb.append(q);
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == q || cp == '\\') sb.append('\\').appendCodePoint(cp);
            else if (cp == '\t') sb.append("\\t");
            else if (cp == '\n') sb.append("\\n");
            else if (cp == '\r') sb.append("\\r");
            else if (cp < 0x80 && cp >= 32 && cp != 127) sb.append((char) cp);
            else if (cp < 0x100 && !printable(cp)) sb.append(String.format("\\x%02x", cp));
            else if (printable(cp)) sb.appendCodePoint(cp);
            else if (cp < 0x10000) sb.append(String.format("\\u%04x", cp));
            else sb.append(String.format("\\U%08x", cp));
        }
        sb.append(q);
    }

    /** repr(float) */
    public static String reprFloat(double x) {
        if (Double.isNaN(x)) return "nan";
        if (Double.isInfinite(x)) return x > 0 ? "inf" : "-inf";
        if (x == 0) return (1 / x < 0) ? "-0.0" : "0.0";
        boolean neg = x < 0;
        double ax = Math.abs(x);
        // shortest round-tripping digit string
        BigDecimal exact = new BigDecimal(ax);
        String digits = null;
        int decpt = 0;
        // fast path: JDK 19+ Double.toString is shortest; verify and fall back to search otherwise
        for (int p = 1; p <= 17; p++) {
            BigDecimal r = exact.round(new MathContext(p, RoundingMode.HALF_EVEN));
            if (r.doubleValue() == ax) {
                BigDecimal st = r.stripTrailingZeros();
                digits = st.unscaledValue().toString();
                decpt = digits.length() - st.scale();
                break;
            }
        }
        int nd = digits.length();
        int exp10 = decpt - 1;
        StringBuilder sb = new StringBuilder();
        if (neg) sb.append('-');
        if (exp10 >= -4 && exp10 < 16) {
            if (decpt <= 0) {
                sb.append("0.");
                for (int i = 0; i < -decpt; i++) sb.append('0');
                sb.append(digits);
            } else if (decpt >= nd) {
                sb.append(digits);
                for (int i = nd; i < decpt; i++) sb.append('0');
                sb.append(".0");
            } else {
                sb.append(digits, 0, decpt).append('.').append(digits, decpt, nd);
            }
        } else {
            sb.append(digits.charAt(0));
            if (nd > 1) sb.append('.').append(digits, 1, nd);
            sb.append('e').append(exp10 < 0 ? '-' : '+');
            int ae = Math.abs(exp10);
            if (ae < 10) sb.append('0');
            sb.append(ae);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- arithmetic
    private static PyException unsupported(String op, Object a, Object b) {
        return PyException.typeError("unsupported operand type(s) for " + op + ": '" + typeName(a) + "' and '" + typeName(b) + "'");
    }

    public static Object add(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) return dv(a) + dv(b);
            return lv(a) + lv(b);
        }
        if (a instanceof String && b instanceof String) return (String) a + (String) b;
        if (a instanceof List && b instanceof List) {
            PyList r = (a instanceof PyTuple && b instanceof PyTuple) ? new PyTuple() : new PyList();
            r.addAll((List<?>) a); r.addAll((List<?>) b);
            return r;
        }
        if (a instanceof byte[] && b instanceof byte[]) {
            byte[] x = (byte[]) a, y = (byte[]) b, r = new byte[x.length + y.length];
            System.arraycopy(x, 0, r, 0, x.length); System.arraycopy(y, 0, r, x.length, y.length);
            return r;
        }
        throw unsupported("+", a, b);
    }
    public static Object sub(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) return dv(a) - dv(b);
            return lv(a) - lv(b);
        }
        throw unsupported("-", a, b);
    }
    public static Object mul(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) return dv(a) * dv(b);
            return lv(a) * lv(b);
        }
        if (a instanceof String && isInt(b)) return repeatStr((String) a, lv(b));
        if (b instanceof String && isInt(a)) return repeatStr((String) b, lv(a));
        if (a instanceof List && isInt(b)) return repeatList((List<?>) a, lv(b));
        if (b instanceof List && isInt(a)) return repeatList((List<?>) b, lv(a));
        throw unsupported("*", a, b);
    }
    private static String repeatStr(String s, long n) {
        if (n <= 0 || s.isEmpty()) return "";
        StringBuilder b = new StringBuilder((int) Math.min((long) s.length() * n, Integer.MAX_VALUE));
        for (long i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    /** String.strip() (Unicode whitespace) without needing Android API 33. */
    public static String strip(String s) {
        int a = 0, e = s.length();
        while (a < e && Character.isWhitespace(s.codePointAt(a))) a += Character.charCount(s.codePointAt(a));
        while (e > a && Character.isWhitespace(s.codePointBefore(e))) e -= Character.charCount(s.codePointBefore(e));
        return s.substring(a, e);
    }
    private static PyList repeatList(List<?> l, long n) {
        PyList r = (l instanceof PyTuple) ? new PyTuple() : new PyList();
        for (long i = 0; i < n; i++) r.addAll(l);
        return r;
    }
    public static Object truediv(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            double y = dv(b);
            if (y == 0.0) throw PyException.zeroDivision(isFloat(a) || isFloat(b) ? "float division by zero" : "division by zero");
            return dv(a) / y;
        }
        throw unsupported("/", a, b);
    }
    public static Object floordiv(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) {
                double y = dv(b);
                if (y == 0.0) throw PyException.zeroDivision("float floor division by zero");
                return floatDivmod(dv(a), y)[0];
            }
            long y = lv(b);
            if (y == 0) throw PyException.zeroDivision("integer division or modulo by zero");
            return Math.floorDiv(lv(a), y);
        }
        throw unsupported("//", a, b);
    }
    public static Object mod(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (isFloat(a) || isFloat(b)) {
                double y = dv(b);
                if (y == 0.0) throw PyException.zeroDivision("float modulo by zero");
                return floatMod(dv(a), y);
            }
            long y = lv(b);
            if (y == 0) throw PyException.zeroDivision("integer division or modulo by zero");
            return Math.floorMod(lv(a), y);
        }
        throw unsupported("%", a, b);
    }
    private static double floatMod(double x, double y) {
        double m = x % y;
        if (m != 0.0) { if ((y < 0) != (m < 0)) m += y; }
        else m = Math.copySign(0.0, y);
        return m;
    }
    private static double[] floatDivmod(double x, double y) {
        double m = x % y, div = (x - m) / y;
        if (m != 0.0) { if ((y < 0) != (m < 0)) { m += y; div -= 1.0; } }
        else m = Math.copySign(0.0, y);
        double fd;
        if (div != 0.0) {
            fd = Math.floor(div);
            if (div - fd > 0.5) fd += 1.0;
        } else fd = Math.copySign(0.0, x / y);
        return new double[]{fd, m};
    }
    public static Object neg(Object a) {
        if (a instanceof Double) return -(Double) a;
        if (isNum(a)) return -lv(a);
        throw PyException.typeError("bad operand type for unary -: '" + typeName(a) + "'");
    }
    public static Object abs(Object a) {
        if (a instanceof Double) return Math.abs((Double) a);
        if (isNum(a)) return Math.abs(lv(a));
        throw PyException.typeError("bad operand type for abs(): '" + typeName(a) + "'");
    }
    /** a ** b */
    public static Object pow(Object a, Object b) {
        if (isNum(a) && isNum(b)) {
            if (!isFloat(a) && !isFloat(b) && lv(b) >= 0) {
                long base = lv(a), e = lv(b), r = 1;
                while (e > 0) { if ((e & 1) != 0) r *= base; base *= base; e >>= 1; }
                return r;
            }
            double x = dv(a), y = dv(b);
            if (x == 0.0 && y < 0) throw PyException.zeroDivision("zero to a negative power");
            return Math.pow(x, y);
        }
        throw unsupported("** or pow()", a, b);
    }

    // ---------------------------------------------------------------- rounding
    /** round(x) -> int, half to even */
    public static long pyRound(double x) {
        if (Double.isNaN(x)) throw PyException.valueError("cannot convert float NaN to integer");
        if (Double.isInfinite(x)) throw new PyException("OverflowError", "cannot convert float infinity to integer");
        return (long) Math.rint(x);
    }
    /** round(x, n) -> float (correctly rounded, half-even on the exact binary value like CPython) */
    public static Object roundN(double x, int n) {
        if (Double.isNaN(x) || Double.isInfinite(x) || x == 0.0) return x;
        if (n > 330) return x;
        BigDecimal r = new BigDecimal(x).setScale(n, RoundingMode.HALF_EVEN);
        double d = r.doubleValue();
        if (d == 0.0 && (x < 0 || 1 / x < 0)) return -0.0;
        return d;
    }

    // ---------------------------------------------------------------- copy
    public static Object deepCopy(Object o) {
        if (o instanceof PyDict) {
            PyDict src = (PyDict) o, d = src.copyShell();
            for (Map.Entry<Object, Object> e : src.entrySet()) d.put(deepCopy(e.getKey()), deepCopy(e.getValue()));
            return d;
        }
        if (o instanceof Map) {
            PyDict d = new PyDict();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) d.put(deepCopy(e.getKey()), deepCopy(e.getValue()));
            return d;
        }
        if (o instanceof List) {
            PyList l = (o instanceof PyTuple) ? new PyTuple() : new PyList();
            for (Object x : (List<?>) o) l.add(deepCopy(x));
            return l;
        }
        if (o instanceof byte[]) return ((byte[]) o).clone();
        return o;
    }
}
