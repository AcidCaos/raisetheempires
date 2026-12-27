package com.rte.server.http;

import com.rte.server.py.Json;
import com.rte.server.py.Py;

import java.util.Map;

/**
 * Just enough Jinja2 for templates/mobile.html: {{ expr | filter | filter(arg) }} with dotted lookups,
 * autoescape (HTML) unless the value went through |safe, plus the filters safe, tojson, default.
 * {# comments #} are dropped. {% ... %} statements are not supported (they are removed).
 */
final class Template {
    private Template() {}

    /** Marker for already-escaped / trusted output. */
    private static final class Safe {
        final String s;
        Safe(String s) { this.s = s; }
    }

    static String render(String tpl, Map<String, Object> ctx) {
        StringBuilder out = new StringBuilder(tpl.length() + 256);
        int i = 0, n = tpl.length();
        while (i < n) {
            int a = tpl.indexOf('{', i);
            if (a < 0 || a + 1 >= n) { out.append(tpl, i, n); break; }
            char k = tpl.charAt(a + 1);
            if (k != '{' && k != '%' && k != '#') { out.append(tpl, i, a + 1); i = a + 1; continue; }
            out.append(tpl, i, a);
            String close = k == '{' ? "}}" : k == '%' ? "%}" : "#}";
            int b = tpl.indexOf(close, a + 2);
            if (b < 0) { out.append(tpl, a, n); break; }
            if (k == '{') out.append(evalExpr(tpl.substring(a + 2, b).trim(), ctx));
            i = b + 2;
        }
        // Jinja strips a single trailing newline (keep_trailing_newline=False)
        int len = out.length();
        if (len > 0 && out.charAt(len - 1) == '\n') out.setLength(len - 1);
        return out.toString();
    }

    private static String evalExpr(String expr, Map<String, Object> ctx) {
        java.util.List<String> parts = splitPipes(expr);
        Object v = lookup(parts.get(0).trim(), ctx);
        boolean safe = false;
        for (int p = 1; p < parts.size(); p++) {
            String f = parts.get(p).trim();
            String name = f, arg = null;
            int paren = f.indexOf('(');
            if (paren >= 0 && f.endsWith(")")) { name = f.substring(0, paren).trim(); arg = f.substring(paren + 1, f.length() - 1).trim(); }
            switch (name) {
                case "safe": safe = true; break;
                case "tojson": v = new Safe(htmlSafeJson(unwrap(v))); safe = true; break;
                case "default": case "d":
                    if (v == null) { v = arg == null ? "" : new Safe(arg); safe = true; }
                    break;
                default: throw new IllegalStateException("template: unsupported filter " + name);
            }
        }
        if (v instanceof Safe) return ((Safe) v).s;
        String s = v == null ? "" : v instanceof String ? (String) v : Py.str(v);
        return safe ? s : escape(s);
    }

    private static Object unwrap(Object v) { return v instanceof Safe ? ((Safe) v).s : v; }

    private static java.util.List<String> splitPipes(String e) {
        java.util.List<String> r = new java.util.ArrayList<>();
        int depth = 0; char q = 0; int s = 0;
        for (int i = 0; i < e.length(); i++) {
            char c = e.charAt(i);
            if (q != 0) { if (c == q) q = 0; continue; }
            if (c == '\'' || c == '"') q = c;
            else if (c == '(' || c == '[') depth++;
            else if (c == ')' || c == ']') depth--;
            else if (c == '|' && depth == 0) { r.add(e.substring(s, i)); s = i + 1; }
        }
        r.add(e.substring(s));
        return r;
    }

    private static Object lookup(String path, Map<String, Object> ctx) {
        String[] seg = path.split("\\.");
        Object cur = ctx.get(seg[0]);
        for (int i = 1; i < seg.length && cur != null; i++) {
            cur = cur instanceof Map ? ((Map<?, ?>) cur).get(seg[i]) : null;
        }
        return cur;
    }

    /** markupsafe.escape */
    static String escape(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String r = c == '&' ? "&amp;" : c == '<' ? "&lt;" : c == '>' ? "&gt;" : c == '"' ? "&#34;" : c == '\'' ? "&#39;" : null;
            if (r != null) {
                if (b == null) { b = new StringBuilder(s.length() + 16); b.append(s, 0, i); }
                b.append(r);
            } else if (b != null) b.append(c);
        }
        return b == null ? s : b.toString();
    }

    /** jinja2.utils.htmlsafe_json_dumps */
    static String htmlSafeJson(Object o) {
        return Json.dump(o, true).replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026").replace("'", "\\u0027");
    }
}
