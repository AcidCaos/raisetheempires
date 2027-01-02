package com.rte.server.http;

import com.rte.server.game.GameSettings;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** py: empires-server.py:mobile / mobile_manifest (+ the helpers they use). */
final class MobilePage {
    private MobilePage() {}

    static final String VERSION = com.rte.server.py.Py.str(com.rte.server.game.Server.version);

    // py: empires-server.py:195 mobile_manifest
    static String manifest() {
        PyDict icon1 = Py.dict("src", "/img/app-icon-192.png", "sizes", "192x192", "type", "image/png");
        PyDict icon2 = Py.dict("src", "/img/app-icon-512.png", "sizes", "512x512", "type", "image/png");
        return Json.dump(Py.dict("name", "Empires & Allies", "short_name", "Empires & Allies", "start_url", "/mobile",
                "scope", "/", "display", "fullscreen", "orientation", "landscape", "background_color", "#000000",
                "theme_color", "#000000", "icons", Py.list(icon1, icon2)));
    }

    // py: game_settings.py:267 get_zid  (libscrc fallback: CRC-64/ISO of the sid, // 2048)
    static long zid(String sid) {
        long crc = -1L;
        for (byte x : sid.getBytes(StandardCharsets.UTF_8)) {
            crc ^= (x & 0xffL);
            for (int k = 0; k < 8; k++) crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xD800000000000000L : crc >>> 1;
        }
        crc ^= -1L;
        return Long.divideUnsigned(crc, 2048);
    }

    // py: save_engine.py:get_dict
    private static PyDict getDict(Object save, String... keys) {
        Object cur = save;
        for (String k : keys) {
            Object nxt = cur instanceof Map ? ((Map<?, ?>) cur).get(k) : null;
            cur = nxt instanceof Map ? nxt : new PyDict();
        }
        return cur instanceof PyDict ? (PyDict) cur : new PyDict((Map<?, ?>) cur);
    }

    private static boolean isInt(Object o) { return o instanceof Long || o instanceof Integer || o instanceof Boolean; }
    private static boolean isNum(Object o) { return isInt(o) || o instanceof Double; }

    // py: save_engine.py:validate_save
    static boolean validateSave(Object save, boolean blankAllowed) {
        PyDict player = getDict(save, "user_object", "userInfo", "player");
        boolean ok = isInt(player.get("level"))
                && isInt(player.containsKey("uid") ? player.get("uid") : new PyDict())
                && getDict(save, "user_object", "userInfo").get("worldName") instanceof String
                && isNum(player.containsKey("xp") ? player.get("xp") : new PyDict())
                && isInt(player.containsKey("playerResourceType") ? player.get("playerResourceType") : new PyDict())
                && isNum(getDict(save, "user_object", "userInfo", "world", "resources").get("coins"))
                && isNum(player.containsKey("socialXpGood") ? player.get("socialXpGood") : new PyDict())
                && isInt(player.containsKey("socialLevelGood") ? player.get("socialLevelGood") : new PyDict())
                && isNum(player.containsKey("socialXpBad") ? player.get("socialXpBad") : new PyDict())
                && isInt(player.containsKey("socialLevelBad") ? player.get("socialLevelBad") : new PyDict());
        return ok || (blankAllowed && !(save instanceof Map && ((Map<?, ?>) save).containsKey("user_object")));
    }

    private static String avatarOf(Map<?, ?> save) {
        Object p = save.get("profilePic");
        return "img/avatars/" + (p != null ? Py.str(p) : "blank.png");
    }

    // py: empires-server.py:get_avatar_pic
    static String avatarPic(PyDict session) { return avatarOf(session); }

    // py: empires-server.py:get_motd / get_avail_motds
    static String motd() {
        return "img/motds/" + Motds.LIST[java.util.concurrent.ThreadLocalRandom.current().nextInt(Motds.LIST.length)];
    }

    // py: save_engine.py:get_saves  (every stored session that has a user_object)
    private static List<PyDict> getSaves(SessionStore store) {
        List<PyDict> out = new ArrayList<>();
        for (Object[] row : store.all()) {
            PyDict s = (PyDict) row[1];
            if (s.containsKey("user_object")) out.add(s);
        }
        return out;
    }

    private static Object nested(Object o, String... keys) {
        for (String k : keys) o = Py.get(o, k);
        return o;
    }

    // py: empires-server.py:get_allies_friend + game_settings.py:get_sessions_friends
    private static PyList alliesFriend(List<PyDict> saves) {
        PyList r = new PyList();
        Object allies = GameSettings.allies;
        if (allies instanceof Map) {
            for (Object a : ((Map<?, ?>) allies).values()) {
                if (a instanceof Map && ((Map<?, ?>) a).containsKey("friend") && Py.truthy(((Map<?, ?>) a).get("friend"))
                        && Py.truthy(Py.get(a, "neighbor")))
                    r.add(((Map<?, ?>) a).get("friend"));
            }
        }
        for (PyDict save : saves) {
            if (!validateSave(save, false) || Py.compare(nested(save, "user_object", "userInfo", "player", "level"), -6L) < 0) continue;
            String portrait = avatarOf(save);
            r.add(Py.dict("zid", nested(save, "user_object", "userInfo", "player", "uid"),
                    "uid", nested(save, "user_object", "userInfo", "player", "uid"),
                    "first_name", nested(save, "user_object", "userInfo", "worldName"),
                    "name", nested(save, "user_object", "userInfo", "worldName"),
                    "sex", "F", "portrait", portrait, "pic", portrait, "pic_square", portrait));
        }
        return r;
    }

    // py: empires-server.py:get_allies_id + game_settings.py:get_sessions_id
    private static PyList alliesId(List<PyDict> saves) {
        PyList r = new PyList();
        Object allies = GameSettings.allies;
        if (allies instanceof Map) {
            for (Object a : ((Map<?, ?>) allies).values())
                if (a instanceof Map && ((Map<?, ?>) a).get("appFriendId") != null) r.add(((Map<?, ?>) a).get("appFriendId"));
        }
        for (PyDict save : saves) {
            if (!validateSave(save, false) || Py.compare(nested(save, "user_object", "userInfo", "player", "level"), -6L) < 0) continue;
            r.add(nested(save, "user_object", "userInfo", "player", "uid"));
        }
        return r;
    }

    /** Renders templates/mobile.html; returns null if the save is invalid (caller redirects to /save-editor). */
    static String render(File gameDir, SessionStore store, String sid, PyDict session, String hostUrl) throws IOException {
        return render(gameDir, store, sid, session, hostUrl, "mobile.html");
    }

    /** Renders a game page template (mobile.html for Ruffle, flash.html for Flash Player) with the same values. */
    static String render(File gameDir, SessionStore store, String sid, PyDict session, String hostUrl, String template) throws IOException {
        if (!validateSave(session, true)) return null;
        File tpl = new File(gameDir, "templates/" + template);
        if (!tpl.isFile()) throw new IOException("missing page templates/" + template);
        String text = new String(Files.readAllBytes(tpl.toPath()), StandardCharsets.UTF_8);
        List<PyDict> saves = getSaves(store);
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("time", Clock.toTimestamp(Clock.now()));
        ctx.put("zid", String.valueOf(zid(sid)));
        ctx.put("version", VERSION);
        ctx.put("allies", Json.dump(alliesFriend(saves)));
        ctx.put("app_friends", Json.dump(alliesId(saves)));
        Object world = session.containsKey("user_object") ? nested(session, "user_object", "userInfo", "worldName") : "Emperor";
        ctx.put("worldname", world);
        ctx.put("picture", avatarPic(session));
        ctx.put("motd", motd());
        ctx.put("request", Collections.singletonMap("host_url", hostUrl));
        return Template.render(text, ctx);
    }
}
