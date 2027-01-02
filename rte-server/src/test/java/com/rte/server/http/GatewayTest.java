package com.rte.server.http;

import com.rte.server.Ctx;
import com.rte.server.Main;
import com.rte.server.amf.*;
import com.rte.server.game.Server;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Batches over HTTP, as in test/resources_test.py: resends, failed batches and the delayed answer of a bomb. */
class GatewayTest {
    static {
        Ctx.gameDir = System.getProperty("rte.gameDir", "../../raisetheempires");
        Main.initGameData();
    }

    @TempDir
    File dataDir;
    HttpServer server;
    String sid;

    @BeforeEach
    void start() throws Exception {
        server = new HttpServer(new File(Ctx.gameDir), new SessionStore(dataDir), 0);
        server.start();
        sid = newPlayer();
    }

    @AfterEach
    void stop() {
        Server.BOMBER_ANSWER_DELAY_SECONDS = 3.9;
        server.stop();
    }

    private String newPlayer() throws Exception {
        String s = server.importSession(null, Py.dict("_permanent", Boolean.TRUE, "user_object", new PyDict(), "quests", new PyList()));
        server.withSession(s, (x, session) -> {
            session.put("profilePic", "assets/game/GeneralAssetGroup_UI.swf/TheVille_50.png");
            session.put("user_object", Server.initUser());
            session.put("quests", new PyList());
            return null;
        });
        return s;
    }

    private PyDict saved() throws Exception { return server.withSession(sid, (s, session) -> (PyDict) Py.deepCopy(session)); }

    private PyDict world() throws Exception { return (PyDict) Py.get(Py.get(saved().get("user_object"), "userInfo"), "world"); }

    private PyDict player() throws Exception { return (PyDict) Py.get(Py.get(saved().get("user_object"), "userInfo"), "player"); }

    private static Object[] call(String name, Object... params) { return new Object[]{name, Py.list(params)}; }

    /** Sends the calls in one batch, like the client's TransactionManager. Returns {status, target, answers}. */
    private Object[] batch(String player, long retry, long sequence, Object[]... calls) throws Exception {
        PyList list = new PyList();
        for (Object[] c : calls)
            list.add(Py.dict("transaction", null, "sequence", sequence + list.size(), "stamp", 1798797581160.5 + sequence,
                    "params", c[1], "functionName", c[0]));
        AmfMessage m = new AmfMessage(0);
        m.bodies.add(new AmfBody("BaseService.dispatchBatch", "/" + (sequence + retry), Py.list(Py.dict("flashRevision", null), list, retry)));
        HttpURLConnection c = (HttpURLConnection) URI.create("http://127.0.0.1:" + server.port()
                + "/127.0.0.1flashservices/gateway.php").toURL().openConnection();
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-amf");
        c.setRequestProperty("Cookie", "session=" + player);
        c.getOutputStream().write(AmfEncoder.encode(m));
        if (c.getResponseCode() != 200) return new Object[]{c.getResponseCode(), null, null};
        AmfBody body = AmfDecoder.decode(c.getInputStream().readAllBytes()).bodies.get(0);
        return new Object[]{200, body.target, Py.get(body.data, "data")};
    }

    private static Object[] house(String itemName, String position) {
        return call("WorldService.performAction", "place", Py.dict("id", 0L, "itemName", itemName, "position", position),
                Py.list(Py.dict("isGift", true, "referenceItem", null)));
    }

    private List<String> houses() throws Exception {
        List<String> out = new ArrayList<>();
        for (Object o : (PyList) world().get("objects"))
            if ("Brick House".equals(Py.get(o, "itemName"))) out.add(Py.get(o, "id") + "@" + Py.get(o, "position"));
        return out;
    }

    @Test
    void resentBatchIsCarriedOutOnceAndTheNextOneAgain() throws Exception {
        long first = Py.asLong(world().get("globalObjectId")) + 1;
        Object[] a = batch(sid, 0, 20, house("Brick House", "90,90,0"));
        Object[] b = batch(sid, 1, 20, house("Brick House", "90,90,0")); // the answer got lost
        assertEquals(List.of(first + "@90,90,0"), houses());
        assertTrue(Py.eq(Py.getItem(a[2], 0), Py.getItem(b[2], 0)));
        assertNotEquals(a[1], b[1]); // answers the new request
        batch(sid, 0, 21, house("Brick House", "95,95,0"));
        assertEquals(List.of(first + "@90,90,0", (first + 1) + "@95,95,0"), houses());
    }

    @Test
    void failedBatchLeavesTheSaveAloneAndWorksWhenResent() throws Exception {
        PyDict before = saved();
        assertEquals(500, batch(sid, 0, 20, house("Brick House", "90,90,0"), house("no such item", "95,95,0"))[0]);
        assertTrue(Py.eq(before, saved())); // not even the first house or the id counter
        batch(sid, 1, 20, house("Brick House", "90,90,0"), house("Brick House", "95,95,0"));
        assertEquals(2, houses().size());
    }

    @Test
    void idCounterIsNeverBehindTheObjectsAfterLoading() throws Exception {
        long highest = 0;
        for (Object o : (PyList) world().get("objects")) highest = Math.max(highest, Py.asLong(Py.get(o, "id")));
        server.withSession(sid, (s, session) -> {
            Py.setItem(Py.get(Py.get(session.get("user_object"), "userInfo"), "world"), "globalObjectId", 1L);
            return null;
        });
        batch(sid, 0, 20, call("UserService.initUser"));
        assertEquals(highest, Py.asLong(world().get("globalObjectId")));
    }

    @Test
    void fallingBombIsSavedAtOnceAndDoesNotHoldUpOtherRequests() throws Exception {
        Server.BOMBER_ANSWER_DELAY_SECONDS = 2.0;
        String other = newPlayer();
        batch(sid, 0, 20, call("MiniGameService.loadGame"));
        long started = System.nanoTime();
        long[] took = new long[1];
        Thread bomb = new Thread(() -> {
            try {
                batch(sid, 0, 21, call("MiniGameService.dropBomb"));
                took[0] = System.nanoTime() - started;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        bomb.start();
        while (Py.eq(player().get("bombTierReached"), 0L) && System.nanoTime() - started < 1_500_000_000L) Thread.sleep(20);
        batch(other, 0, 20, call("UserService.setWorldName", "Other"));
        batch(sid, 0, 22, call("UserService.setWorldName", "Mine"));
        assertTrue(Py.eq(player().get("bombTierReached"), 1L));
        assertTrue(System.nanoTime() - started < 1_500_000_000L);
        assertTrue(bomb.isAlive()); // its answer is still on the way
        bomb.join(5000);
        assertTrue(took[0] >= 1_990_000_000L, "answer after " + took[0] / 1e9 + " s");
    }

    @Test
    void oneClickUsesUpOneBombAfterClosingTheGameWhileABombFell() throws Exception {
        Server.BOMBER_ANSWER_DELAY_SECONDS = 0.3;
        batch(sid, 0, 20, call("MiniGameService.loadGame"));
        batch(sid, 0, 21, call("MiniGameService.dropBomb"));
        batch(sid, 0, 22, call("MiniGameService.stop", 900L)); // waited for the bomb's answer
        batch(sid, 0, 23, call("MiniGameService.loadGame")); // "Keep Playing"
        Object first = Py.getItem(batch(sid, 0, 24, call("MiniGameService.dropBomb"))[2], 0);
        Object doubled = Py.getItem(batch(sid, 0, 25, call("MiniGameService.dropBomb"))[2], 0);
        assertNotEquals("0", Py.get(Py.get(first, "data"), "reward"));
        assertEquals("0", Py.get(Py.get(doubled, "data"), "reward"));
        assertEquals(0, Py.asLong(Py.get(Py.get(player().get("inventory"), "items"), "MGB0"))); // both free bombs, not three
        batch(sid, 0, 26, call("UserService.initUser")); // the page is loaded again: no doubles any more
        assertFalse(saved().containsKey("bomber_double_clicks"));
    }

    // ---------------------------------------------------------------- several players on one server

    private Object[] rte(String method, String path, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create("http://127.0.0.1:" + server.port() + path).toURL().openConnection();
        c.setRequestMethod(method);
        if (cookie != null) c.setRequestProperty("Cookie", "session=" + cookie);
        int code = c.getResponseCode();
        return new Object[]{code, code == 200 ? Json.parse(new String(c.getInputStream().readAllBytes(), "UTF-8")) : null,
                c.getHeaderField("Set-Cookie")};
    }

    private static Object path(Object o, Object... keys) {
        for (Object k : keys) o = Py.get(o, k);
        return o;
    }

    private Object initUser(String player) throws Exception {
        return path(Py.getItem(batch(player, 0, 20, call("UserService.initUser"))[2], 0), "data");
    }

    private static Object neighbor(Object user, Object uid) {
        for (Object n : (PyList) Py.get(user, "neighbors")) if (Py.eq(Py.get(n, "uid"), uid)) return n;
        return null;
    }

    @Test
    void joiningPlayerCreatesAnEmpireWithAnAvatarAndBothSeeEachOther() throws Exception {
        assertEquals(Boolean.FALSE, path(rte("GET", "/rte/profile", null)[1], "exists"));
        assertEquals(400, rte("POST", "/rte/new-empire?avatar=../save.db", null)[0]);
        Object[] created = rte("POST", "/rte/new-empire?avatar=9_ArtCP_100.png", null);
        String joined = (String) path(created[1], "sid");
        assertTrue(((String) created[2]).startsWith("session=" + joined));
        assertNotEquals(sid, joined);

        initUser(sid);
        Object host = Py.deepCopy(path(saved().get("user_object"), "userInfo", "player", "uid"));
        Object user = initUser(joined);
        Object uid = path(user, "userInfo", "player", "uid");
        assertFalse(Py.eq(host, uid));
        assertNotNull(neighbor(user, host));
        Object seen = neighbor(initUser(sid), uid);
        assertEquals("img/avatars/9_ArtCP_100.png", Py.get(seen, "profilePic"));

        Object profile = rte("GET", "/rte/profile", joined)[1];
        assertEquals(Boolean.TRUE, path(profile, "exists"));
        assertEquals("9_ArtCP_100.png", path(profile, "avatar"));
    }

    private String bring(String cookie, PyDict save) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create("http://127.0.0.1:" + server.port() + "/rte/bring-save").toURL().openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        if (cookie != null) c.setRequestProperty("Cookie", "session=" + cookie);
        c.getOutputStream().write(Json.dump(TaggedJson.dump(save), true).getBytes("UTF-8"));
        return (String) Py.get(Json.parse(new String(c.getInputStream().readAllBytes(), "UTF-8")), "sid");
    }

    @Test
    void broughtSaveIsPlayedOnTheHostNextToTheHostsOwn() throws Exception {
        // the other phone's own game, played there before
        initUser(sid);
        batch(sid, 0, 21, call("UserService.setWorldName", "My Phone"), house("Brick House", "90,90,0"));
        rte("POST", "/rte/avatar?name=8_HansCP_100.png", sid);
        PyDict phone = saved();
        Object phoneUid = path(phone.get("user_object"), "userInfo", "player", "uid");
        int objects = ((PyList) path(phone.get("user_object"), "userInfo", "world", "objects")).size();

        String host = newPlayer();
        String guest = bring(null, phone); // first time on this host: no cookie yet
        assertNotEquals(host, guest);
        Object user = initUser(guest);
        assertEquals("My Phone", path(user, "userInfo", "worldName"));
        assertEquals(objects, ((PyList) path(user, "userInfo", "world", "objects")).size());
        Object guestUid = path(user, "userInfo", "player", "uid");
        assertFalse(Py.eq(phoneUid, guestUid)); // its own player id on the host
        Object seen = neighbor(initUser(host), guestUid);
        assertEquals("img/avatars/8_HansCP_100.png", Py.get(seen, "profilePic"));
        assertTrue(Py.eq(phone, saved())); // the phone's copy stays as it was

        assertEquals(guest, bring(guest, phone)); // bringing it again replaces this player's save there, no second one
        assertEquals("My Phone", path(initUser(guest), "userInfo", "worldName"));
        int players = 0;
        for (Object n : (PyList) Py.get(initUser(host), "neighbors")) if (Py.eq(Py.get(n, "uid"), guestUid)) players++;
        assertEquals(1, players);
    }

    @Test
    void avatarCanBeChanged() throws Exception {
        assertEquals(200, rte("POST", "/rte/avatar?name=8_HansCP_100.png", sid)[0]);
        assertEquals("8_HansCP_100.png", saved().get("profilePic"));
        assertEquals(400, rte("POST", "/rte/avatar?name=nothing.png", sid)[0]);
        assertEquals(405, rte("GET", "/rte/avatar?name=8_HansCP_100.png", sid)[0]);
        assertEquals("8_HansCP_100.png", saved().get("profilePic"));
    }

    @Test
    void playersVisitAndInvadeEachOther() throws Exception {
        String other = newPlayer();
        initUser(sid);
        Object host = Py.deepCopy(path(saved().get("user_object"), "userInfo", "player", "uid"));
        Object visitor = path(initUser(other), "userInfo", "player", "uid");
        batch(sid, 0, 21, call("UserService.setWorldName", "Host Island"));

        Object visited = Py.getItem(batch(other, 0, 22, call("WorldService.loadWorld", Py.str(host), null, 0L))[2], 0);
        assertEquals("Host Island", path(visited, "data", "worldName"));

        batch(other, 0, 23, call("PVPService.occupationPlace", host, 50L, 50L));
        PyDict after = saved();
        Object invaders = path(after.get("user_object"), "pvp", "invaders");
        assertNotNull(Py.get(invaders, "u" + Py.str(visitor), null));
        assertFalse(after.containsKey("session_id"));
        assertEquals("Host Island", path(after.get("user_object"), "userInfo", "worldName"));
        batch(sid, 0, 24, call("UserService.setWorldName", "Still mine")); // the host keeps playing on the changed save
        assertNotNull(Py.get(path(saved().get("user_object"), "pvp", "invaders"), "u" + Py.str(visitor), null));
    }

    @Test
    void realDelayFitsTheFallingBomb() {
        double drop = 3.644, pause = 2.0; // PlayBomberGame.BOMB_DROP_TIME, pauseGame
        assertTrue(drop + 0.1 < Server.BOMBER_ANSWER_DELAY_SECONDS && Server.BOMBER_ANSWER_DELAY_SECONDS < drop + pause - 1);
    }
}
