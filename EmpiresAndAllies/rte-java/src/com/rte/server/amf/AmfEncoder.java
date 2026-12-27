package com.rte.server.amf;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Encodes a Flash Remoting envelope like pyamf.remoting.encode(strict=True) with
 * object references disabled. Version 0 -> pure AMF0 (all numbers are doubles, dicts are
 * anonymous objects, lists are strict arrays). Version 3 -> body data wrapped in AMF3 (0x11).
 */
public final class AmfEncoder {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private AmfEncoder() {}

    public static byte[] encode(AmfMessage m) {
        AmfEncoder e = new AmfEncoder();
        e.writeMessage(m);
        return e.out.toByteArray();
    }

    // ---------------------------------------------------------------- primitives
    private void u8(int v) { out.write(v); }

    private void u16(int v) { out.write(v >> 8); out.write(v); }

    private void u32(long v) { u16((int) (v >> 16) & 0xffff); u16((int) v & 0xffff); }

    private void dbl(double d) {
        long v = Double.doubleToLongBits(d);
        for (int i = 56; i >= 0; i -= 8) out.write((int) (v >> i));
    }

    private void raw(byte[] b) { out.write(b, 0, b.length); }

    // ---------------------------------------------------------------- envelope
    private void writeMessage(AmfMessage m) {
        u16(m.version);
        u16(m.headers.size());
        for (AmfHeader h : m.headers) {
            byte[] n = h.name.getBytes(StandardCharsets.UTF_8);
            u16(n.length);
            raw(n);
            u8(h.required ? 1 : 0);
            byte[] body = elementBytes(h.data, m.version);
            u32(body.length);
            raw(body);
        }
        u16(m.bodies.size());
        for (AmfBody b : m.bodies) {
            byte[] t = b.target.getBytes(StandardCharsets.UTF_8);
            u16(t.length);
            raw(t);
            byte[] r = b.response.getBytes(StandardCharsets.UTF_8);
            u16(r.length);
            raw(r);
            byte[] body = elementBytes(b.data, m.version);
            u32(body.length);
            raw(body);
        }
    }

    private static byte[] elementBytes(Object v, int version) {
        AmfEncoder e = new AmfEncoder();
        e.element(v, version);
        return e.out.toByteArray();
    }

    private void element(Object v, int version) {
        if (version == 3 && !(v == null)) {
            // AMF0 container with AMF3 payload for non-trivial values
            if (v instanceof Map || v instanceof List || v instanceof String || v instanceof byte[]
                    || v instanceof LocalDateTime) {
                u8(0x11);
                amf3(v);
                return;
            }
        }
        amf0(v);
    }

    // ---------------------------------------------------------------- AMF0
    private void str0(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        if (b.length > 0xffff) {
            u8(0x0c);
            u32(b.length);
        } else {
            u8(0x02);
            u16(b.length);
        }
        raw(b);
    }

    private void key0(Object k) {
        String s = k instanceof String ? (String) k : String.valueOf(k);
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        if (b.length > 0xffff) throw new AmfException("AMF0 key too long");
        u16(b.length);
        raw(b);
    }

    private void amf0(Object v) {
        if (v == null) {
            u8(0x05);
        } else if (v instanceof Boolean) {
            u8(0x01);
            u8((Boolean) v ? 1 : 0);
        } else if (v instanceof Number) {
            u8(0x00);
            dbl(((Number) v).doubleValue());
        } else if (v instanceof String) {
            str0((String) v);
        } else if (v instanceof byte[]) {
            byte[] b = (byte[]) v;
            if (b.length > 0xffff) { u8(0x0c); u32(b.length); } else { u8(0x02); u16(b.length); }
            raw(b);
        } else if (v instanceof LocalDateTime) {
            LocalDateTime d = (LocalDateTime) v;
            u8(0x0b);
            dbl(d.toEpochSecond(ZoneOffset.UTC) * 1000.0 + d.getNano() / 1_000_000.0);
            u16(0);
        } else if (v instanceof AmfTypedObject) {
            AmfTypedObject o = (AmfTypedObject) v;
            u8(0x10);
            key0(o.className);
            attrs0(o);
        } else if (v instanceof Map) {
            u8(0x03);
            attrs0((Map<?, ?>) v);
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            u8(0x0a);
            u32(l.size());
            for (Object o : l) amf0(o);
        } else {
            throw new AmfException("Cannot encode " + v.getClass().getName());
        }
    }

    private void attrs0(Map<?, ?> m) {
        for (Map.Entry<?, ?> e : m.entrySet()) {
            key0(e.getKey());
            amf0(e.getValue());
        }
        u16(0);
        u8(0x09);
    }

    // ---------------------------------------------------------------- AMF3 (no references)
    private void u29(int v) {
        v &= 0x1fffffff;
        if (v < 0x80) {
            u8(v);
        } else if (v < 0x4000) {
            u8(((v >> 7) & 0x7f) | 0x80);
            u8(v & 0x7f);
        } else if (v < 0x200000) {
            u8(((v >> 14) & 0x7f) | 0x80);
            u8(((v >> 7) & 0x7f) | 0x80);
            u8(v & 0x7f);
        } else {
            u8(((v >> 22) & 0x7f) | 0x80);
            u8(((v >> 15) & 0x7f) | 0x80);
            u8(((v >> 8) & 0x7f) | 0x80);
            u8(v & 0xff);
        }
    }

    private void s3(String s) {
        if (s.isEmpty()) { u8(0x01); return; }
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        u29((b.length << 1) | 1);
        raw(b);
    }

    private void amf3(Object v) {
        if (v == null) {
            u8(0x01);
        } else if (v instanceof Boolean) {
            u8((Boolean) v ? 0x03 : 0x02);
        } else if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
            long l = ((Number) v).longValue();
            if (l >= -0x10000000L && l <= 0x0fffffffL) {
                u8(0x04);
                u29((int) l);
            } else {
                u8(0x05);
                dbl((double) l);
            }
        } else if (v instanceof Number) {
            u8(0x05);
            dbl(((Number) v).doubleValue());
        } else if (v instanceof String) {
            u8(0x06);
            s3((String) v);
        } else if (v instanceof byte[]) {
            byte[] b = (byte[]) v;
            u8(0x0c);
            u29((b.length << 1) | 1);
            raw(b);
        } else if (v instanceof LocalDateTime) {
            LocalDateTime d = (LocalDateTime) v;
            u8(0x08);
            u29(1);
            dbl(d.toEpochSecond(ZoneOffset.UTC) * 1000.0 + d.getNano() / 1_000_000.0);
        } else if (v instanceof Map) {
            u8(0x0a);
            if (v instanceof AmfTypedObject) {
                // dynamic traits, no sealed members: U29O-traits = 0b1011
                u29(0x0b);
                s3(((AmfTypedObject) v).className);
            } else {
                u29(0x0b);
                u8(0x01);
            }
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                s3(e.getKey() instanceof String ? (String) e.getKey() : String.valueOf(e.getKey()));
                amf3(e.getValue());
            }
            u8(0x01);
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            u8(0x09);
            u29((l.size() << 1) | 1);
            u8(0x01);
            for (Object o : l) amf3(o);
        } else {
            throw new AmfException("Cannot encode " + v.getClass().getName());
        }
    }
}
