package com.rte.server.py;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** json.loads / json.dumps equivalents. */
public final class Json {
    private Json() {}

    // ================================================================= parse
    public static Object parse(String s) {
        Parser p = new Parser(s.toCharArray());
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i != p.n) throw p.err("Extra data");
        return v;
    }
    public static Object parse(byte[] utf8) { return parse(new String(utf8, StandardCharsets.UTF_8)); }

    private static final class Parser {
        final char[] c; final int n; int i = 0;
        // The settings repeat the same few thousand keys and values hundreds of thousands of times: share them.
        private final java.util.HashMap<String, String> seen = new java.util.HashMap<>();
        Parser(char[] c) { this.c = c; this.n = c.length; }

        private String share(String s) {
            if (s.length() >= 40) return s;
            String old = seen.putIfAbsent(s, s);
            return old != null ? old : s;
        }

        PyException err(String m) { return PyException.valueError(m + ": char " + i); }

        void ws() {
            while (i < n) {
                char ch = c[i];
                if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') i++; else break;
            }
        }

        Object value() {
            if (i >= n) throw err("Expecting value");
            char ch = c[i];
            switch (ch) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': if (match("true")) return Boolean.TRUE; break;
                case 'f': if (match("false")) return Boolean.FALSE; break;
                case 'n': if (match("null")) return null; break;
                case 'N': if (match("NaN")) return Double.NaN; break;
                case 'I': if (match("Infinity")) return Double.POSITIVE_INFINITY; break;
                case '-': if (i + 1 < n && c[i + 1] == 'I') { i++; if (match("Infinity")) return Double.NEGATIVE_INFINITY; i--; } return number();
                default:
                    if (ch >= '0' && ch <= '9') return number();
            }
            throw err("Expecting value");
        }

        boolean match(String w) {
            int l = w.length();
            if (i + l > n) return false;
            for (int k = 0; k < l; k++) if (c[i + k] != w.charAt(k)) return false;
            i += l;
            return true;
        }

        Object number() {
            int st = i;
            if (c[i] == '-') i++;
            if (i >= n) throw err("Expecting value");
            if (c[i] == '0') i++;
            else if (c[i] >= '1' && c[i] <= '9') { while (i < n && c[i] >= '0' && c[i] <= '9') i++; }
            else throw err("Expecting value");
            boolean isFloat = false;
            if (i + 1 < n && c[i] == '.' && c[i + 1] >= '0' && c[i + 1] <= '9') {
                isFloat = true; i++;
                while (i < n && c[i] >= '0' && c[i] <= '9') i++;
            }
            if (i < n && (c[i] == 'e' || c[i] == 'E')) {
                int j = i + 1;
                if (j < n && (c[j] == '+' || c[j] == '-')) j++;
                if (j < n && c[j] >= '0' && c[j] <= '9') {
                    while (j < n && c[j] >= '0' && c[j] <= '9') j++;
                    i = j; isFloat = true;
                }
            }
            if (!isFloat) {
                int len = i - st;
                if (len <= 18) {
                    long v = 0; int k = st; boolean neg = false;
                    if (c[k] == '-') { neg = true; k++; }
                    for (; k < i; k++) v = v * 10 + (c[k] - '0');
                    return neg ? -v : v;
                }
                String t = new String(c, st, len);
                try { return Long.parseLong(t); } catch (NumberFormatException e) { return Double.parseDouble(t); }
            }
            return Double.parseDouble(new String(c, st, i - st));
        }

        String string() {
            i++; // opening quote
            int st = i;
            while (i < n) {
                char ch = c[i];
                if (ch == '"') { String r = share(new String(c, st, i - st)); i++; return r; }
                if (ch == '\\') break;
                if (ch < 0x20) throw err("Invalid control character at");
                i++;
            }
            if (i >= n) throw err("Unterminated string starting at");
            StringBuilder sb = new StringBuilder(i - st + 16);
            sb.append(c, st, i - st);
            while (i < n) {
                char ch = c[i++];
                if (ch == '"') return sb.toString();
                if (ch == '\\') {
                    if (i >= n) break;
                    char e = c[i++];
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u': {
                            if (i + 4 > n) throw err("Invalid \\uXXXX escape");
                            int v = 0;
                            for (int k = 0; k < 4; k++) {
                                int d = Character.digit(c[i + k], 16);
                                if (d < 0) throw err("Invalid \\uXXXX escape");
                                v = v * 16 + d;
                            }
                            i += 4;
                            sb.append((char) v);
                            break;
                        }
                        default: throw err("Invalid \\escape");
                    }
                } else {
                    if (ch < 0x20) throw err("Invalid control character at");
                    sb.append(ch);
                }
            }
            throw err("Unterminated string starting at");
        }

        PyList array() {
            i++;
            PyList l = new PyList();
            ws();
            if (i < n && c[i] == ']') { i++; return l; }
            while (true) {
                ws();
                l.add(value());
                ws();
                if (i >= n) throw err("Expecting ',' delimiter");
                char ch = c[i++];
                if (ch == ',') continue;
                if (ch == ']') return l;
                i--;
                throw err("Expecting ',' delimiter");
            }
        }

        PyDict object() {
            i++;
            PyDict d = new PyDict();
            ws();
            if (i < n && c[i] == '}') { i++; return d; }
            while (true) {
                ws();
                if (i >= n || c[i] != '"') throw err("Expecting property name enclosed in double quotes");
                String k = string();
                ws();
                if (i >= n || c[i] != ':') throw err("Expecting ':' delimiter");
                i++;
                ws();
                d.put(k, value());
                ws();
                if (i >= n) throw err("Expecting ',' delimiter");
                char ch = c[i++];
                if (ch == ',') continue;
                if (ch == '}') return d;
                i--;
                throw err("Expecting ',' delimiter");
            }
        }
    }

    // ================================================================= dump
    /** json.dumps(o) with default separators (", ", ": ") and ensure_ascii. */
    public static String dump(Object o) { return dump(o, false); }
    /** compact=true: separators (",", ":"). */
    public static String dump(Object o, boolean compact) {
        StringBuilder sb = new StringBuilder();
        write(o, sb, compact ? "," : ", ", compact ? ":" : ": ");
        return sb.toString();
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int k = 0, n = s.length(); k < n; k++) {
            char ch = s.charAt(k);
            switch (ch) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (ch < 0x20 || ch > 0x7e) {
                        sb.append("\\u").append(HEX[ch >> 12]).append(HEX[(ch >> 8) & 15]).append(HEX[(ch >> 4) & 15]).append(HEX[ch & 15]);
                    } else sb.append(ch);
            }
        }
        sb.append('"');
    }

    private static void writeFloat(double d, StringBuilder sb) {
        if (Double.isNaN(d)) sb.append("NaN");
        else if (Double.isInfinite(d)) sb.append(d > 0 ? "Infinity" : "-Infinity");
        else sb.append(Py.reprFloat(d));
    }

    private static void write(Object o, StringBuilder sb, String isep, String ksep) {
        if (o == null) sb.append("null");
        else if (o instanceof String) writeString((String) o, sb);
        else if (o instanceof Boolean) sb.append(((Boolean) o) ? "true" : "false");
        else if (o instanceof Long || o instanceof Integer) sb.append(o.toString());
        else if (o instanceof Double) writeFloat((Double) o, sb);
        else if (o instanceof List) {
            List<?> l = (List<?>) o;
            sb.append('[');
            for (int k = 0; k < l.size(); k++) {
                if (k > 0) sb.append(isep);
                write(l.get(k), sb, isep, ksep);
            }
            sb.append(']');
        } else if (o instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (!first) sb.append(isep);
                first = false;
                Object k = e.getKey();
                String ks;
                if (k instanceof String) ks = (String) k;
                else if (k instanceof Boolean) ks = ((Boolean) k) ? "true" : "false";
                else if (k == null) ks = "null";
                else if (k instanceof Long || k instanceof Integer) ks = k.toString();
                else if (k instanceof Double) { StringBuilder t = new StringBuilder(); writeFloat((Double) k, t); ks = t.toString(); }
                else throw PyException.typeError("keys must be str, int, float, bool or None, not " + Py.typeName(k));
                writeString(ks, sb);
                sb.append(ksep);
                write(e.getValue(), sb, isep, ksep);
            }
            sb.append('}');
        } else throw PyException.typeError("Object of type " + Py.typeName(o) + " is not JSON serializable");
    }
}
