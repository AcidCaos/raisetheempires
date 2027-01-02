package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Port of test/titan_test.py: the Titan's parts are saved under another code than they fight with. */
class TitanTest extends GameTestBase {
    private static final String FLEET = "fleet14_" + ZID, ENEMY_FLEET = "fleet15_" + ZID;

    /** A campaign battle with a Titan (left arm, left shoulder, head, right arm) and a spare arm in the inventory. */
    @BeforeEach
    void titan() {
        setupSession();
        session.put("fleets", dict("{\"" + FLEET + "\": [\"PT10,600,0,0,0\", \"PT12,600,0,1,0\", \"PT01,600,0,2,0\", \"PT20,600,0,3,0\"],"
                + " \"" + ENEMY_FLEET + "\": {\"-U58\": \"1\", \"-SU02\": \"1\", \"-U63\": \"1\"}}"));
        userInfo().put("player", dict("{\"inventory\": {\"items\": {\"PT50\": 1, \"PT60\": 3, \"PT62\": 1}}, \"level\": 50}"));
        world().put("objects", new PyList());
        session.put("battle", tuple(list("[600, 600, 600, 600]"), list("[100, 170, 150]"), new PyList(),
                battleContext("C037", 2L, "campaign", FLEET, ENEMY_FLEET)));
        BattlePause.rememberFleetInfo(FLEET, Py.dict("status", 104L, "type", "army", "uid", ZID));
        BattlePause.recordFleetSources(FLEET, fleets().get(FLEET));
        Ctx.g().put("friendly_fleet", FLEET);
    }

    private void assertInventory(String expected) {
        PyDict left = new PyDict();
        ((PyDict) get(player(), "inventory", "items")).forEach((k, v) -> { if (Py.truthy(v)) left.put(k, v); });
        assertPyEquals(dict(expected), left);
    }

    private static void turn(String before, String after) { BattlePause.removeKilledPlayerUnits(list(before), list(after)); }

    private void finish() { BattlePause.finishBattle(Py.getItem(session.get("battle"), 3)); }

    @Test
    void codeOfABattleUnitInTheSave() {
        String[][] codes = {{"PT01", "PT50"}, {"PT10", "PT60"}, {"PT20", "PT60"}, {"PT60", "PT60"}, {"U01", "U01"}};
        for (String[] c : codes) assertEquals(c[1], BattleEngine.saveUnitCode(c[0]));
    }

    @Test
    void titanPartsComeFromTheInventory() {
        assertPyEquals(list("[1, 1, 1, 1]"), get(session, "fleet_info", FLEET, "sources"));
    }

    @Test
    void killedArmsAndShouldersLeaveTheSave() {
        turn("[600, 600, 600, 600]", "[0, 600, 600, 600]");
        assertInventory("{\"PT50\": 1, \"PT60\": 2, \"PT62\": 1}");
        turn("[0, 600, 600, 600]", "[0, 0, 600, 0]");
        assertInventory("{\"PT50\": 1, \"PT60\": 1}");
    }

    @Test
    void killedHeadComesBackWhenTheRestOfTheTitanSurvives() {
        turn("[600, 600, 600, 600]", "[0, 600, 0, 600]");
        finish();
        assertInventory("{\"PT50\": 1, \"PT60\": 2, \"PT62\": 1}");
    }

    @Test
    void theWholeTitanIsLostWithTheBattle() {
        turn("[600, 600, 600, 600]", "[600, 600, 0, 600]"); // the head dies first
        turn("[600, 600, 0, 600]", "[0, 0, 0, 0]");
        finish();
        assertInventory("{\"PT60\": 1}");
    }

    @Test
    void titanPartsKilledAfterAResume() {
        BattlePause.pauseCurrentBattle();
        BattlePause.preparePausedBattlesForPageLoad(userObject());
        session.put("battle", null);
        session.put("fleets", new PyDict());
        assertInventory("{\"PT60\": 1}"); // the Titan is held for the paused battle
        String name = "fleet9000_" + ZID;
        BattlePause.activateBattleFor(dict("{\"id\": [0, 1], \"fleet\": \"" + name + "\", \"target\": \"fleet9001_" + ZID + "\"}"));
        Ctx.g().put("friendly_fleet", name);
        turn("[600, 600, 600, 600]", "[0, 600, 0, 600]");
        finish();
        assertInventory("{\"PT50\": 1, \"PT60\": 2, \"PT62\": 1}");
    }

    @Test
    void survivalContinueBringsTitanPartsBack() {
        turn("[600, 600, 600, 600]", "[0, 0, 0, 0]");
        assertInventory("{\"PT60\": 1}");
        BattlePause.restoreLostUnits(FLEET);
        assertInventory("{\"PT50\": 1, \"PT60\": 3, \"PT62\": 1}");
    }

    @Test
    void researchOfATitanPartCountsForBothSides() {
        world().put("research", dict("{\"PT60\": [\"X1\", \"X2\"]}"));
        assertPyEquals(Py.list("X1", "X2"), BattleEngine.unitResearch("PT10"));
        assertPyEquals(Py.list("X1", "X2"), BattleEngine.unitResearch("PT20"));
        assertPyEquals(Py.dict("PT10", "X1,X2"), BattlePause.researchUpgrades(Py.list("PT10", "PT01"), list("[0, 1]")));
    }
}
