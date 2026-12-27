package com.rte.server.http;

import com.rte.server.http.HttpServer.Request;
import com.rte.server.http.HttpServer.Response;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

/**
 * The main menu's save actions, under /rte/save/: list, play, new, erase, restore, export, import.
 * A save is named by its public id (the game's player id), never by its session id.
 */
final class SaveMenu {
    private final SessionStore store;

    SaveMenu(SessionStore store) { this.store = store; }

    Response handle(String action, boolean get, Request req) throws Exception {
        String id = req.query.get("id");
        if (get) {
            switch (action) {
                case "list": return Response.text(200, "application/json", Json.dump(list(req.cookie(HttpServer.COOKIE_NAME)))).header("Cache-Control", "no-store");
                case "export": return export(find(store.listSids(), id));
                default: return Response.text(404, "text/plain", "Not Found");
            }
        }
        if (!"POST".equals(req.method)) return Response.text(405, "text/plain", "Method Not Allowed");
        switch (action) {
            case "play": {
                String sid = find(store.listSids(), id);
                return sid == null ? gone() : HttpServer.setCookie(ok(), sid);
            }
            case "new": return create(req.query.get("name"), req.query.get("avatar"));
            case "erase": {
                String sid = find(store.listSids(), id);
                if (sid == null) return gone();
                store.trash(sid);
                return ok();
            }
            case "restore": {
                String sid = find(store.trashed().keySet(), id);
                if (sid == null) return gone();
                store.restore(sid);
                return ok();
            }
            case "import": return importSave(req.body);
            default: return Response.text(404, "text/plain", "Not Found");
        }
    }

    private static Response ok() { return Response.text(200, "text/plain", "ok"); }
    private static Response gone() { return Response.text(404, "text/plain", "no such save"); }

    private static String find(Iterable<String> sids, String id) {
        for (String sid : sids) if (String.valueOf(MobilePage.zid(sid)).equals(id)) return sid;
        return null;
    }

    private PyDict list(String cookie) {
        PyList saves = new PyList(), trash = new PyList();
        for (Object[] row : store.all()) {
            String sid = (String) row[0];
            PyDict s = summary(sid, (PyDict) row[1], store.lastModified(sid));
            if (s == null) continue;
            s.put("current", sid.equals(cookie));
            saves.add(s);
        }
        for (Map.Entry<String, File> e : store.trashed().entrySet()) {
            try {
                PyDict s = summary(e.getKey(), SessionStore.parse(new String(Files.readAllBytes(e.getValue().toPath()), StandardCharsets.UTF_8)), e.getValue().lastModified());
                if (s != null) trash.add(s);
            } catch (IOException | RuntimeException x) {
                System.err.println("trash: skipping " + e.getValue().getName() + ": " + x);
            }
        }
        return Py.dict("saves", saves, "trash", trash);
    }

    /** What a save card shows; null for a session without a (valid) game in it. */
    private static PyDict summary(String sid, PyDict save, long played) {
        if (!MobilePage.validateSave(save, false)) return null;
        Object info = Py.get(Py.get(save, "user_object"), "userInfo"), player = Py.get(info, "player");
        return Py.dict("id", String.valueOf(MobilePage.zid(sid)), "name", Py.get(info, "worldName"),
                "level", num(Py.get(player, "level")), "medals", num(Py.get(player, "cash", 0L)),
                "coins", num(Py.get(Py.get(Py.get(info, "world"), "resources"), "coins")),
                "avatar", MobilePage.avatarPic(save), "played", played);
    }

    private static long num(Object o) { return o instanceof Number ? ((Number) o).longValue() : 0L; }

    private static boolean avatarOk(Object a) { return a instanceof String && ((String) a).matches("[A-Za-z0-9_]{1,60}\\.png"); }

    /** A session with only a name and an avatar: the game's first call makes the island (Server.userResponse). */
    private Response create(String name, String avatar) throws IOException {
        name = name == null ? "" : name.replaceAll("[\\p{Cntrl}<>&\"]", "").trim();
        if (name.length() > 20) name = name.substring(0, 20).trim();
        PyDict s = SessionStore.blankSession();
        s.put("rte_name", name.isEmpty() ? "Rising Empire" : name);
        if (avatarOk(avatar)) s.put("profilePic", avatar);
        String sid = store.newSid();
        store.put(sid, s);
        return HttpServer.setCookie(ok(), sid);
    }

    private Response export(String sid) throws IOException {
        if (sid == null) return gone();
        String day = java.time.LocalDate.now().toString();
        return Response.text(200, "application/json", store.text(sid))
                .header("Content-Disposition", "attachment; filename=\"empires-allies-save-" + day + ".json\"");
    }

    /** Adds the save as a new one: it can never replace an existing save. */
    private Response importSave(byte[] body) throws IOException {
        PyDict s;
        try {
            s = SessionStore.parse(new String(body, StandardCharsets.UTF_8));
            Object user = Py.get(s, "user_object"), info = Py.get(user, "userInfo");
            boolean ok = MobilePage.validateSave(s, false) && Py.get(s, "quests") instanceof PyList
                    && Py.get(Py.get(info, "world"), "objects") instanceof List
                    && Py.get(Py.get(user, "pvp"), "invaders") instanceof PyDict;
            if (!ok) throw new IllegalArgumentException("not a complete save");
            if (!avatarOk(Py.get(s, "profilePic", null))) s.remove("profilePic");
            String sid = store.newSid();
            Py.setItem(Py.get(info, "player"), "uid", MobilePage.zid(sid));
            store.put(sid, s);
            return Response.text(200, "text/plain", String.valueOf(MobilePage.zid(sid)));
        } catch (RuntimeException e) {
            return Response.text(400, "text/plain", "not a valid save: " + e.getMessage());
        }
    }
}
