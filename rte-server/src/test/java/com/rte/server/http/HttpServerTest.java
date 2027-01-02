package com.rte.server.http;

import com.rte.server.Ctx;
import com.rte.server.Main;
import com.rte.server.game.SaveEditor;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Multiplayer host mode, host-only endpoints, the save editor and sessions of several players at once. */
class HttpServerTest {
    static {
        Ctx.gameDir = System.getProperty("rte.gameDir", "../../raisetheempires");
        Main.initGameData();
    }

    @TempDir
    File dataDir;
    HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = new HttpServer(new File(Ctx.gameDir), new SessionStore(dataDir), 0);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private static int status(String url, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(3000);
        c.setReadTimeout(5000);
        if (method.equals("POST")) {
            c.setDoOutput(true);
            c.getOutputStream().write("{}".getBytes(StandardCharsets.UTF_8));
        }
        try {
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    /** A non-loopback IPv4 address of this PC, or null. */
    private static InetAddress lanAddress() throws SocketException {
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || ni.isLoopback()) continue;
            for (InetAddress a : Collections.list(ni.getInetAddresses()))
                if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) return a;
        }
        return null;
    }

    private static boolean canConnect(InetAddress address, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(address, port), 1000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    void offlineByDefaultAndHostingRebinds() throws Exception {
        InetAddress lan = lanAddress();
        assumeTrue(lan != null, "no network interface to test with");
        int port = server.port();
        assertFalse(server.isHosting());
        assertTrue(canConnect(InetAddress.getLoopbackAddress(), port));
        assertFalse(canConnect(lan, port)); // offline: 127.0.0.1 only

        server.setHosting(true);
        assertEquals(port, server.port()); // same port
        assertTrue(canConnect(lan, port));
        assertEquals(200, status("http://" + lan.getHostAddress() + ":" + port + "/rte/status", "GET"));
        // only this device may edit saves, import or add medals
        assertEquals(403, status("http://" + lan.getHostAddress() + ":" + port + "/rte/save-editor", "GET"));
        assertEquals(403, status("http://" + lan.getHostAddress() + ":" + port + "/rte/add_cash?n=5", "POST"));
        assertEquals(403, status("http://" + lan.getHostAddress() + ":" + port + "/wipe_session", "GET"));
        assertEquals(403, status("http://" + lan.getHostAddress() + ":" + port + "/save-editor", "GET"));
        assertNotEquals(403, status("http://127.0.0.1:" + port + "/rte/save-editor", "GET"));

        server.setHosting(false);
        assertFalse(canConnect(lan, port));
        assertTrue(canConnect(InetAddress.getLoopbackAddress(), port));
    }

    @Test
    void hostingOffClosesTheOtherDevicesConnections() throws Exception {
        InetAddress lan = lanAddress();
        assumeTrue(lan != null, "no network interface to test with");
        server.setHosting(true);
        try (Socket s = new Socket(lan, server.port())) {
            s.setSoTimeout(5000);
            OutputStream out = s.getOutputStream();
            out.write("GET /rte/status HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = s.getInputStream();
            byte[] buf = new byte[4096];
            assertTrue(in.read(buf) > 0); // keep-alive connection is open
            server.setHosting(false);
            Thread.sleep(200);
            int n;
            try {
                do { n = in.read(buf); } while (n > 0);
            } catch (SocketException closed) {
                n = -1;
            }
            assertEquals(-1, n); // closed by the server
        }
    }

    private static PyDict newSave(String worldName, long level) {
        PyDict player = Py.dict("level", level, "uid", 1L, "xp", 100L, "playerResourceType", 3L, "socialXpGood", 0L,
                "socialLevelGood", 1L, "socialXpBad", 0L, "socialLevelBad", 1L, "cash", 50L,
                "inventory", Py.dict("items", new PyDict()));
        PyDict world = Py.dict("resources", Py.dict("coins", 1000L), "objects", new PyList());
        return Py.dict("_permanent", Boolean.TRUE, "user_object", Py.dict("userInfo",
                Py.dict("player", player, "world", world, "worldName", worldName)), "quests", new PyList());
    }

    @Test
    void saveEditorEditsAndRestoresBackups() throws Exception {
        String sid = server.importSession(null, newSave("Tester", 10));

        PyDict data = server.withSession(sid, (s, session) -> SaveEditor.editorData());
        assertEquals(Boolean.TRUE, data.get("valid"));
        assertEquals(0, ((PyList) data.get("backups")).size());

        server.withSession(sid, (s, session) -> { SaveEditor.addEmpirePoints(10000); return null; });
        server.withSession(sid, (s, session) -> {
            SaveEditor.patch("user_object/userInfo/world/resources/coins", 100000L);
            return null;
        });
        long[] values = server.withSession(sid, (s, session) -> new long[]{
                Py.asLong(Py.get(Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "player"), "cash")),
                Py.asLong(Py.get(Py.get(Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "world"), "resources"), "coins"))});
        assertArrayEquals(new long[]{10050, 100000}, values);

        data = server.withSession(sid, (s, session) -> SaveEditor.editorData());
        PyList backups = (PyList) data.get("backups");
        assertEquals(2, backups.size());
        assertTrue(Py.str(backups.get(0)).endsWith("patch"));
        assertTrue(Py.str(backups.get(1)).endsWith("gazillionaire cheat"));

        server.withSession(sid, (s, session) -> { SaveEditor.restoreBackup(1); return null; }); // before the gazillionaire cheat
        values = server.withSession(sid, (s, session) -> new long[]{
                Py.asLong(Py.get(Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "player"), "cash")),
                Py.asLong(Py.get(Py.get(Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "world"), "resources"), "coins"))});
        assertArrayEquals(new long[]{50, 1000}, values);
    }

    @Test
    void importKeepsABackupOfTheReplacedSave() throws Exception {
        String sid = server.importSession(null, newSave("First", 10));
        assertEquals(sid, server.importSession(sid, newSave("Second", 20)));
        File[] backups = new File(dataDir, "backups").listFiles();
        assertNotNull(backups);
        assertEquals(1, backups.length);
        assertTrue(new String(java.nio.file.Files.readAllBytes(backups[0].toPath()), StandardCharsets.UTF_8).contains("First"));
        String world = server.withSession(sid, (s, session) ->
                Py.str(Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "worldName")));
        assertEquals("Second", world);
    }

    @Test
    void severalPlayersAtOnceDontDeadlock() throws Exception {
        List<String> sids = new ArrayList<>();
        for (int i = 0; i < 4; i++) sids.add(server.importSession(null, newSave("Player" + i, 10 + i)));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (String sid : sids) {
                results.add(pool.submit(() -> {
                    int seen = 0;
                    for (int k = 0; k < 50; k++) {
                        // every call reads all the other players' saves too (like the neighbor list does)
                        seen = server.withSession(sid, (s, session) -> {
                            int n = server.store().all().size();
                            PyDict player = (PyDict) Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "player");
                            player.put("xp", Py.add(player.get("xp"), 1L));
                            return n;
                        });
                    }
                    return seen;
                }));
            }
            for (Future<Integer> f : results) assertEquals(4, f.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        for (String sid : sids) {
            long xp = server.withSession(sid, (s, session) ->
                    Py.asLong(Py.get(Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "player"), "xp")));
            assertEquals(150, xp);
        }
    }
}
