package com.rte.server.http;

import com.rte.server.Ctx;
import com.rte.server.Main;
import com.rte.server.game.SaveEditor;
import com.rte.server.game.Server;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/** Bought resources and added Empire Points are in the stored save, so they survive the game reloading it. */
class ResourcesSaveTest {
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
        sid = server.importSession(null, Py.dict("_permanent", Boolean.TRUE, "user_object", new PyDict(), "quests", new PyList()));
        server.withSession(sid, (s, session) -> { // a new player: level 1, 15 Empire Points, 5000 coins
            session.put("profilePic", "assets/game/GeneralAssetGroup_UI.swf/TheVille_50.png");
            session.put("user_object", Server.initUser());
            session.put("quests", new PyList());
            return null;
        });
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    /** {EP, coins} as stored now. */
    private long[] saved() throws Exception {
        return server.withSession(sid, (s, session) -> {
            Object userInfo = Py.get(Py.get(session, "user_object"), "userInfo");
            return new long[]{Py.asLong(Py.get(Py.get(userInfo, "player"), "cash")),
                    Py.asLong(Py.get(Py.get(Py.get(userInfo, "world"), "resources"), "coins"))};
        });
    }

    private void buy(String code, long amount) throws Exception {
        server.withSession(sid, (s, session) -> Server.buyItem(Py.dict("newPVE", 0L), code, amount));
    }

    @Test
    void boughtCoinsAreSaved() throws Exception {
        buy("RS11", 1L);     // 10 aluminum for 4000 coins: 1000 coins left
        buy("VR00", 1000L);  // (+) on the coin bar at level 1: 1000 coins for 10 EP
        assertArrayEquals(new long[]{5, 2000}, saved());
    }

    @Test
    void empirePointsNeverGoNegative() throws Exception {
        buy("VR00", 1000L);  // 10 of the 15 EP
        buy("VR00", 1000L);  // only 5 EP left: refused
        buy("RS08", 1L);
        assertArrayEquals(new long[]{5, 6000}, saved());
    }

    @Test
    void getEmpirePointsInTheMobileMenuAdds100() throws Exception {
        // GameActivity.getEmpirePoints (game-shell) with EMPIRE_POINTS_PER_CLICK = 100
        server.withSession(sid, (s, session) -> { SaveEditor.addEmpirePoints(100); return null; });
        assertEquals(15 + 100, saved()[0]);
    }
}
