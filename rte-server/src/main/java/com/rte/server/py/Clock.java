package com.rte.server.py;

import java.time.LocalDateTime;

/** datetime.now() with an overridable fixed time. */
public final class Clock {
    private static volatile LocalDateTime fixed;
    private Clock() {}
    public static LocalDateTime now() {
        LocalDateTime f = fixed;
        return f != null ? f : LocalDateTime.now();
    }
    public static void setFixed(LocalDateTime t) { fixed = t; }
    /** datetime.timestamp() of a naive datetime (system default zone, like CPython's mktime path). */
    public static double toTimestamp(LocalDateTime t) {
        long sec = t.atZone(java.time.ZoneId.systemDefault()).toEpochSecond();
        return sec + (t.getNano() / 1000) / 1e6;
    }
}
