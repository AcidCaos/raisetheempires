package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.Main;
import com.rte.server.py.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Shared setup for the ports of Raise The Empires' Python tests (test/battle_test.py, test/empires_test.py).
 * The game data (gamesettings-converted.json etc.) comes from the Raise The Empires checkout in the system property
 * rte.gameDir (set by build.gradle.kts). Each test runs as one request with its own session, sid "0" like the
 * Python tests (zid 2341959767162880).
 */
abstract class GameTestBase {
    static final String ZID = "2341959767162880";

    static {
        Ctx.gameDir = System.getProperty("rte.gameDir", "../../raisetheempires");
        Main.initGameData();
    }

    PyDict session;

    @BeforeEach
    void newRequest() {
        session = new PyDict();
        Ctx.set(new Ctx(session, "0", null));
        BattleEngine.testRolls = null;
        BattleEngine.testConsumables = null;
    }

    @AfterEach
    void endRequest() {
        Ctx.clear();
        BattleEngine.testRolls = null;
        BattleEngine.testConsumables = null;
    }

    /** JSON literal -> Python value model (dicts, lists, Long, Double, null). */
    static Object json(String s) { return Json.parse(s); }

    static PyDict dict(String s) { return (PyDict) json(s); }

    static PyList list(String s) { return (PyList) json(s); }

    static PyList tuple(Object... items) { return Py.tuple(items); }

    static Object lookup(String code) { return GameSettings.lookupItemByCode(code); }

    static Object get(Object container, Object... keys) {
        Object o = container;
        for (Object k : keys) o = Py.get(o, k instanceof Integer ? (Object) ((Integer) k).longValue() : k);
        return o;
    }

    /** setup_session() of battle_test.py (exported from Python as JSON). */
    void setupSession() {
        try (InputStream in = GameTestBase.class.getResourceAsStream("/setup_session.json")) {
            PyDict s = (PyDict) Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            session.putAll(s);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    PyDict userObject() { return (PyDict) session.get("user_object"); }

    PyDict userInfo() { return (PyDict) userObject().get("userInfo"); }

    PyDict world() { return (PyDict) userInfo().get("world"); }

    PyDict player() { return (PyDict) userInfo().get("player"); }

    PyDict fleets() { return (PyDict) session.get("fleets"); }

    PyDict battleContext(Object mapName, Object island, Object kind, Object playerFleet, Object enemyFleet) {
        return BattlePause.battleContext(mapName, island, Boolean.FALSE, kind, playerFleet, enemyFleet);
    }

    /** Python ==, so 300 == 300.0 and lists/dicts compare deeply. */
    static void assertPyEquals(Object expected, Object actual) {
        if (!Py.eq(expected, actual))
            throw new AssertionError("expected: " + Py.repr(expected) + "\n but was: " + Py.repr(actual));
    }

    static List<Object> objectsData(PyList objects) {
        PyList out = new PyList();
        for (Object o : objects) out.add(Py.get(o, "data", null));
        return out;
    }
}
