package com.rte.server.game;

import com.rte.server.py.*;
import org.junit.jupiter.api.Test;

/** Ports of Raise The Empires test/empires_test.py (master 5aea88c): the tests added since the Java port's base. */
class ServerTest extends GameTestBase {

    private static PyDict minimalUserObject() {
        return dict("{\"userInfo\": {\"player\": {\"inventory\": {\"items\": {}}}, \"world\": {\"objects\": []}}}");
    }

    @Test
    void addFleet() {
        session.put("user_object", minimalUserObject());
        session.put("fleets", new PyDict());
        Server.addFleetResponse(dict("{\"status\": 104, \"allies\": [\"123\"], \"name\": \"fleet14_3398563345700246\", \"type\": \"air\","
                + " \"uid\": \"3398563345700246\", \"ch\": 5921, \"units\": [\"UB96,300,0,0,0\", \"UB96,300,0,1,0\"]}"));

        assertPyEquals(list("[\"UB96,300,0,0,0\", \"UB96,300,0,1,0\"]"), fleets().get("fleet14_3398563345700246"));
        assertPyEquals(list("[\"123\"]"), fleets().get("ally_fleet14_3398563345700246"));
    }

    @Test
    void addFleetMovesCampaignEnemyFleetToTheClientName() {
        session.put("user_object", minimalUserObject());
        session.put("fleets", Py.dict("fleet25_" + ZID, dict("{\"-U58\": \"1\"}")));
        session.put("battle", tuple(null, null, null, battleContext("C037", 2L, "campaign", null, "fleet25_" + ZID)));
        // one more fleet on the client (a survival game) than the server guessed: the client names them 25 and 26
        Server.addFleetResponse(dict("{\"name\": \"fleet25_" + ZID + "\", \"units\": [\"UB96,300,0,0,0\"], \"type\": \"air\", \"status\": 104}"));

        Object context = Py.getItem(session.get("battle"), 3);
        assertPyEquals("fleet25_" + ZID, Py.get(context, "player_fleet"));
        assertPyEquals("fleet26_" + ZID, Py.get(context, "enemy_fleet"));
        assertPyEquals(dict("{\"-U58\": \"1\"}"), fleets().get("fleet26_" + ZID));
        assertPyEquals(list("[\"UB96,300,0,0,0\"]"), fleets().get("fleet25_" + ZID));
    }

    @Test
    void exitBattleOfAPausedCampaignBattleFreesItsUnits() {
        session.put("user_object", minimalUserObject());
        PyDict world = (PyDict) Py.get(Py.get(session.get("user_object"), "userInfo"), "world");
        world.put("campaign", dict("{\"active\": {\"C037\": {\"status\": 2097152, \"fleets\": []}}}"));
        PyDict player = (PyDict) Py.get(Py.get(session.get("user_object"), "userInfo"), "player");
        ((PyDict) player.get("inventory")).put("items", dict("{\"UB96\": 1}"));
        player.putAll(dict("{\"energy\": 35, \"energyMax\": 35, \"lastEnergyCheck\": 0, \"level\": 50}"));
        session.put("quests", new PyList());
        String playerFleet = "fleet14_" + ZID, enemyFleet = "fleet15_" + ZID;
        session.put("fleets", Py.dict(playerFleet, list("[\"UB96,300,0,0,0\"]"), enemyFleet, dict("{\"-U58\": \"1\"}")));
        session.put("battle", tuple(list("[300]"), list("[100]"), new PyList(), battleContext("C037", 2L, "campaign", playerFleet, enemyFleet)));
        Server.genericStringResponse("ExitBattle"); // pause button
        assertPyEquals(0L, Py.get(Py.get(Py.get(Py.get(Py.get(session.get("user_object"), "userInfo"), "player"), "inventory"), "items"), "UB96"));

        Server.exitBattleResponse(Py.dict("fleet", playerFleet, "retreat", Boolean.TRUE)); // retreat from the resumed battle

        assertPyEquals(new PyDict(), session.get("paused_battles"));
        assertPyEquals(1L, Py.get(Py.get(Py.get(Py.get(Py.get(session.get("user_object"), "userInfo"), "player"), "inventory"), "items"), "UB96"));
        assertPyEquals(Py.dict("status", 2097152L, "fleets", new PyList()), Py.get(Py.get(world.get("campaign"), "active"), "C037"));
    }
}
