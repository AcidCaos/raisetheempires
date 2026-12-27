import com.rte.server.http.HttpServer;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Check for the main menu's save actions: switch, erase, restore, export, import (also damaged files), new.
 * Needs one real save file, which is copied and never changed. Run from rte-java/:
 *   javac -nowarn -encoding UTF-8 -d out $(find src -name "*.java") test/SaveMenuTest.java
 *   java -cp out SaveMenuTest <gameDir> <save.json>
 */
public class SaveMenuTest {
    static String base, cookie;
    static int code;

    static byte[] call(String method, String path, byte[] body, String origin) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setRequestMethod(method);
        if (cookie != null) c.setRequestProperty("Cookie", "session=" + cookie);
        if (origin != null) c.setRequestProperty("Origin", origin);
        if (method.equals("POST")) { c.setDoOutput(true); c.getOutputStream().write(body == null ? new byte[0] : body); }
        code = c.getResponseCode();
        String set = c.getHeaderField("Set-Cookie");
        if (set != null) cookie = set.substring(8, set.indexOf(';'));
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (in != null) for (int b; (b = in.read()) >= 0; ) o.write(b);
        return o.toByteArray();
    }
    static void post(int want, String path, byte[] body) throws Exception {
        call("POST", path, body, null);
        check(code == want, path + " gave " + code + ", expected " + want);
    }
    static PyList list(String key) throws Exception {
        return (PyList) Py.get(Json.parse(new String(call("GET", "/rte/save/list", null, null), StandardCharsets.UTF_8)), key);
    }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        System.setProperty("sun.net.http.allowRestrictedHeaders", "true");   // lets the test send Origin
        Path data = Files.createTempDirectory("savemenu"), sessions = Files.createDirectories(data.resolve("sessions"));
        Files.copy(Paths.get(a[1]), sessions.resolve("one.json"));
        HttpServer s = com.rte.server.Main.start(a[0], data.toString(), 0);
        base = "http://127.0.0.1:" + s.port();
        String before = s.store().text("one");

        PyList l = list("saves");
        check(l.size() == 1, "one save expected, got " + l.size());
        String one = (String) Py.get(l.get(0), "id");
        check(!new String(call("GET", "/rte/save/list", null, null)).contains("\"one\""), "session id leaked");
        post(200, "/rte/save/play?id=" + one, null);
        check("one".equals(cookie), "play did not switch to the save");
        check(Boolean.TRUE.equals(Py.get(list("saves").get(0), "current")), "played save is not current");

        byte[] file = call("GET", "/rte/save/export?id=" + one, null, null);
        check(new String(file, StandardCharsets.UTF_8).equals(before), "export differs from the save");
        post(200, "/rte/save/import", file);
        check(list("saves").size() == 2, "import did not add a save");
        Set<Object> ids = new HashSet<>();
        for (Object x : list("saves")) ids.add(Py.get(x, "id"));
        check(ids.size() == 2 && ids.contains(one), "imported save must get its own id");

        String text = new String(file, StandardCharsets.UTF_8);
        for (String bad : new String[]{"", "hello", "[]", "{}", text.substring(0, text.length() / 2), text.replace("\"invaders\"", "\"x\""), text.replace("\"worldName\"", "\"x\"")})
            post(400, "/rte/save/import", bad.getBytes(StandardCharsets.UTF_8));
        check(list("saves").size() == 2, "a damaged import left something behind");

        call("POST", "/rte/save/erase?id=" + one, null, "http://evil.example");
        check(code == 403, "other web pages must not erase saves");
        post(200, "/rte/save/erase?id=" + one, null);
        s.store().flushAll();
        check(!Files.exists(sessions.resolve("one.json")) && list("saves").size() == 1 && list("trash").size() == 1, "erase failed");
        post(404, "/rte/save/play?id=" + one, null);
        post(200, "/rte/save/restore?id=" + one, null);
        check(s.store().text("one").equals(before) && list("trash").isEmpty(), "restore changed the save");

        post(200, "/rte/save/erase?id=" + one, null);
        File t = data.resolve("trash").toFile().listFiles()[0];
        check(t.renameTo(new File(t.getParentFile(), "one." + (System.currentTimeMillis() - SessionStore.TRASH_MS - 1000) + ".json")), "rename");
        check(list("trash").isEmpty() && data.resolve("trash").toFile().list().length == 0, "week-old trash must go");

        post(200, "/rte/save/new?name=" + URLEncoder.encode("  </script>Pulau <b> yang sangat panjang sekali", "UTF-8") + "&avatar=../x.png", null);
        PyDict fresh = s.store().load(cookie);
        check("/scriptPulau b yang".equals(fresh.get("rte_name")) && !fresh.containsKey("profilePic"), "name / avatar not cleaned: " + fresh);
        check(list("saves").size() == 1, "a game that never started must not be listed");
        com.rte.server.Ctx.set(new com.rte.server.Ctx(fresh, cookie, null));
        com.rte.server.game.Server.userResponse();
        check("/scriptPulau b yang".equals(Py.get(Py.get(Py.get(fresh, "user_object"), "userInfo"), "worldName")), "typed name not used");
        s.store().saveNow(cookie, fresh);
        check(list("saves").size() == 2, "started game must be listed");
        System.out.println("SaveMenuTest OK");
        System.exit(0);
    }
}
