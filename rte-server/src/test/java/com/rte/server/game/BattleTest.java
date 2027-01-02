package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Ports of Raise The Empires test/battle_test.py (master 5aea88c): the tests added since the Java port's base. */
class BattleTest extends GameTestBase {
    static final String F14 = "fleet14_" + ZID, F15 = "fleet15_" + ZID;

    // ------------------------------------------------------------------ assign_consumable_response

    /** run_assign_consumable_response: a free power-up on the C037 fleets of setup_session(). */
    private void runAssignConsumable(PyDict params, Object battle, String expectedFriendly, String expectedBaddie) {
        setupSession();
        userInfo().put("player", dict("{\"inventory\": {\"items\": {}}, \"tutorialProgress\": \"tut_step_powerUpPowerUsed\","
                + " \"energy\": 35, \"energyMax\": 35, \"lastEnergyCheck\": 0}"));
        session.put("quests", new PyList());
        if (battle != null) session.put("battle", battle);
        BattleEngine.assignConsumableResponse(params);
        Object b = session.get("battle");
        assertPyEquals(json(expectedFriendly), Py.getItem(b, 0));
        assertPyEquals(json(expectedBaddie), Py.getItem(b, 1));
    }

    @Test
    void assignConsumableResponseConsumable() {
        runAssignConsumable(dict("{\"id\": 1, \"ch\": 3207, \"level\": 0, \"name\": \"" + F15 + "\", \"fleet\": null, \"map\": \"C037\", \"code\": \"N04\"}"),
                null, "[300, 300]", "[120, 170, 150]");
    }

    @Test
    void assignConsumableResponseShrapnel() {
        runAssignConsumable(dict("{\"id\": 1, \"ch\": 3207, \"level\": 0, \"name\": \"" + F15 + "\", \"fleet\": null, \"map\": \"C037\", \"code\": \"N80\"}"),
                null, "[300, 300]", "[116, 170, 147]");
    }

    @Test
    void assignConsumableResponseShrapnelRemovedDead() {
        runAssignConsumable(dict("{\"id\": 2, \"ch\": 3207, \"level\": 0, \"name\": \"" + F15 + "\", \"fleet\": null, \"map\": \"C037\", \"code\": \"N80\"}"),
                tuple(list("[300, 300]"), list("[120, 0, 150]"), new PyList(), BattleEngine.newBattleContext(null, null, Boolean.FALSE)),
                "[300, 300]", "[116, 0, 120]");
    }

    @Test
    void assignConsumableResponseShrapnelUnitDead() {
        runAssignConsumable(dict("{\"id\": 1, \"ch\": 3207, \"level\": 0, \"name\": \"" + F15 + "\", \"fleet\": null, \"map\": \"C037\", \"code\": \"N80\"}"),
                tuple(list("[300, 300]"), list("[120, 30, 150]"), new PyList(), BattleEngine.newBattleContext(null, null, Boolean.FALSE)),
                "[300, 300]", "[116, 0, 147]");
    }

    @Test
    void assignConsumableResponseAllyPowerRollsTargetBeforeDamage() {
        // The client rolls the random target of an ally power-up before the power-up does damage, also when it hits
        // every unit and kills some. Skipping that roll leaves the random seeds out of sync with the client.
        List<Object> rolls = new ArrayList<>();
        BattleEngine.testRolls = new BattleEngine.Rolls() {
            public Object between(Object a, Object b) { rolls.add(a + "," + b); return 0L; }
            public Object randomFloat() { rolls.add("float"); return 0L; }
        };
        BattleEngine.testConsumables = () -> Py.list(lookup("N36")); // PoisonGas, 15 damage to every enemy
        setupSession();
        userInfo().put("player", dict("{\"inventory\": {\"items\": {}}, \"tutorialProgress\": \"tut_step_powerUpPowerUsed\","
                + " \"energy\": 35, \"energyMax\": 35, \"lastEnergyCheck\": 0, \"level\": 90}"));
        session.put("quests", new PyList());
        session.put("battle", tuple(list("[300, 300]"), list("[5, 170, 5]"), new PyList(), BattleEngine.newBattleContext(null, null, Boolean.FALSE)));

        BattleEngine.assignConsumableResponse(dict("{\"id\": 0, \"ch\": 3416, \"level\": 95, \"name\": \"-1\", \"fleet\": \"" + F15
                + "\", \"map\": \"C037\", \"code\": \"A0A\"}"));

        Object baddieStrengths = Py.getItem(session.get("battle"), 1);
        assertPyEquals(0L, Py.getItem(baddieStrengths, 0));
        assertPyEquals(0L, Py.getItem(baddieStrengths, 2));
        assertTrue(Py.gt(Py.getItem(baddieStrengths, 1), 0L));
        assertEquals(List.of("0,0", "0,2"), rolls); // pick the power-up, then the target out of the 3 units alive before the gas
    }

    @Test
    void getRandomLiveUnitIndexPrefersDamagedForHeals() {
        setupSession();
        List<Object> rolls = new ArrayList<>();
        BattleEngine.testRolls = new BattleEngine.Rolls() {
            public Object between(Object a, Object b) { rolls.add(a + "," + b); return b; }
            public Object randomFloat() { throw new AssertionError(); }
        };
        Object ub96 = lookup("UB96"); // max strength 300 (no research upgrades in this save)
        PyList units = Py.list(ub96, ub96, ub96, ub96);
        // one damaged unit: no roll, like the client
        assertPyEquals(2L, BattleEngine.getRandomLiveUnitIndex(list("[300, 0, 250, 300]"), units, true, true, null));
        assertEquals(List.of(), rolls);
        // nobody damaged: random over every live unit
        assertPyEquals(3L, BattleEngine.getRandomLiveUnitIndex(list("[300, 0, 300, 300]"), units, true, true, null));
        assertEquals(List.of("0,2"), rolls);
        // single live unit: no roll
        assertPyEquals(2L, BattleEngine.getRandomLiveUnitIndex(list("[0, 0, 300, 0]"), units, false, false, null));
        assertEquals(List.of("0,2"), rolls);
    }

    @Test
    void jsRoundRoundsHalvesUpLikeTheClient() {
        assertEquals(List.of(1L, 2L, 3L, 0L, 2L), List.of(BattleEngine.jsRound(0.5), BattleEngine.jsRound(1.5),
                BattleEngine.jsRound(2.5), BattleEngine.jsRound(0.499), BattleEngine.jsRound(1.816)));
    }

    @Test
    void aiBestAttackRoundsLikeTheClient() {
        // Survival wave 20: one enemy left, five equal player units, first roll 0.125 -> 0.125 * 4 = 0.5. The client's
        // Math.round picks player unit 1, Python's round() picked unit 0 ("unit IDs out of sync: player(0,1) enemy(2,2)")
        setupSession();
        Iterator<Double> floats = List.of(0.125, 0.476, 0.593).iterator();
        BattleEngine.testRolls = new BattleEngine.Rolls() {
            public Object between(Object a, Object b) { return Py.add(Py.mul(0.454, Py.sub(b, a)), a); }
            public Object randomFloat() { return floats.next(); }
        };
        Object player = lookup("UB96"), baddie = lookup("U01");
        Object grade = BattleEngine.getHitChance(baddie, player); // every pairing has the same grade, like the mocked get_hit_chance
        assertTrue(Py.gt(grade, 0L));
        PyList players = Py.list(player, player, player, player, player);
        PyList baddies = Py.list(baddie, baddie, baddie, baddie);
        assertPyEquals(tuple(2L, grade, 1L),
                BattleEngine.aiBestAttack(players, list("[1251, 693, 900, 900, 900]"), baddies, list("[0, 0, 85, 0]"), new PyList()));
    }

    // ------------------------------------------------------------------ pausing and resuming

    /** A campaign battle on C037 (island 2): three UB96 (one from the inventory, two standing on the island) vs three
     * baddies, the second UB96 and the first baddie dead. */
    private String[] setupPausedCampaignBattle() {
        setupSession();
        String playerFleet = F14, enemyFleet = F15;
        session.put("fleets", dict("{\"" + playerFleet + "\": [\"UB96,300,0,0,0\", \"UB96,300,0,1,0\", \"UB96,300,0,2,0\"],"
                + " \"" + enemyFleet + "\": {\"-U58\": \"1\", \"-SU02\": \"1\", \"-U63\": \"1\"}, \"ally_" + playerFleet + "\": [\"123\"]}"));
        userInfo().put("player", dict("{\"inventory\": {\"items\": {\"UB96\": 1}}, \"level\": 50}"));
        Object name = Py.get(lookup("UB96"), "-name");
        world().put("objects", Py.list(Py.dict("id", 7L, "itemName", name, "position", "1,1,0"),
                Py.dict("id", 8L, "itemName", name, "position", "2,1,0")));
        session.put("battle", tuple(list("[250, 0, 120.5]"), list("[0, 170, 150]"), new PyList(),
                battleContext("C037", 2L, "campaign", playerFleet, enemyFleet)));
        return new String[]{playerFleet, enemyFleet};
    }

    @Test
    void pausedCampaignBattleSurvivesPageLoad() {
        String[] f = setupPausedCampaignBattle();
        String playerFleet = f[0], enemyFleet = f[1];
        PyDict user = userObject();

        BattlePause.pauseCurrentBattle(); // pause button: genericString "ExitBattle"

        assertNull(session.get("battle"));
        Object battle = get(session, "paused_battles", playerFleet, "battle");
        assertPyEquals(Py.list(list("[250, 0, 120.5]"), list("[0, 170, 150]")), Py.slice(battle, 0L, 2L));
        assertPyEquals(Py.dict("status", 2097152L | 5, "fleets", Py.list(playerFleet, enemyFleet)),
                get(user, "userInfo", "world", "campaign", "active", "C037"));
        assertPyEquals(0L, get(user, "userInfo", "player", "inventory", "items", "UB96")); // the live units are held
        assertPyEquals(Py.list(Py.dict("unit", 1L), null), objectsData((PyList) world().get("objects")));

        BattlePause.preparePausedBattlesForPageLoad(user); // page load

        String newPlayer = "fleet9000_" + ZID, newEnemy = "fleet9001_" + ZID;
        assertEquals(List.of(newPlayer), new ArrayList<>(((PyDict) session.get("paused_battles")).keySet()));
        assertPyEquals(Py.list(newPlayer, newEnemy), get(user, "userInfo", "world", "campaign", "active", "C037", "fleets"));
        PyList worldFleets = (PyList) get(user, "userInfo", "world", "fleets");
        assertEquals(2, worldFleets.size());
        Object player = worldFleets.get(0), enemy = worldFleets.get(1);
        assertPyEquals(newPlayer, get(player, "name"));
        assertPyEquals(list("[\"UB96,250,0,0,\", \"UB96,120.5,0,2,\"]"), get(player, "units"));
        assertPyEquals(list("[1, 0]"), get(player, "store"));
        assertPyEquals(list("[{\"uid\": \"123\", \"s\": 0}]"), get(player, "allies"));
        assertPyEquals(newEnemy, get(enemy, "name"));
        assertPyEquals(2L, get(enemy, "status"));
        assertPyEquals(list("[\"SU02,170,0,1,\", \"U63,150,0,2,\"]"), get(enemy, "units"));
        assertPyEquals(list("[{\"uid\": \"123\", \"time\": 0}]"), get(user, "userInfo", "player", "alliesUsed"));

        session.put("battle", null); // user_response
        session.put("fleets", new PyDict());
        BattlePause.activateBattleFor(dict("{\"id\": [0, 1], \"fleet\": \"" + newPlayer + "\", \"target\": \"" + newEnemy + "\"}")); // Continue

        assertPyEquals(Py.list(list("[250, 0, 120.5]"), list("[0, 170, 150]")), Py.slice(session.get("battle"), 0L, 2L));
        assertPyEquals(dict("{\"-U58\": \"1\", \"-SU02\": \"1\", \"-U63\": \"1\"}"), fleets().get(newEnemy));
        assertPyEquals(new PyDict(), session.get("paused_battles"));

        BattlePause.finishBattle(Py.getItem(session.get("battle"), 3)); // won

        assertPyEquals(Py.dict("status", 2097152L, "fleets", new PyList()), get(user, "userInfo", "world", "campaign", "active", "C037"));
        assertPyEquals(1L, get(user, "userInfo", "player", "inventory", "items", "UB96"));
        assertPyEquals(Py.list(null, null), objectsData((PyList) world().get("objects")));
    }

    @Test
    void pausedBattleKeepsItsStateWhenAnotherBattleStarts() {
        String playerFleet = setupPausedCampaignBattle()[0];

        BattlePause.loadSurvivalMode(dict("{\"set\": \"set3\", \"eliteMode\": false}")); // a new survival game meanwhile

        assertPyEquals(Py.list(list("[250, 0, 120.5]"), list("[0, 170, 150]")),
                Py.slice(get(session, "paused_battles", playerFleet, "battle"), 0L, 2L));
        assertNull(session.get("battle"));
    }

    @Test
    void pageLoadsKeepPausedFleetNumbersApart() {
        setupSession();
        String survivalFleet = "fleet9000_" + ZID, campaignFleet = "fleet28_" + ZID;
        PyDict paused = new PyDict();
        paused.put(survivalFleet, Py.dict("battle", Py.list(null, null, null, battleContext(null, null, "survival", survivalFleet, "FleetName"))));
        paused.put(campaignFleet, Py.dict("battle", Py.list(null, null, null, battleContext("C037", 2L, "campaign", campaignFleet, "fleet29_" + ZID))));
        session.put("paused_battles", paused);
        session.put("fleet_holds", Py.dict(survivalFleet, "survival units", campaignFleet, "campaign units"));
        session.put("survival", Py.dict("player_fleet", survivalFleet));

        BattlePause.renamePausedFleets();

        String newCampaignFleet = "fleet9002_" + ZID;
        List<Object> names = new ArrayList<>(((PyDict) session.get("paused_battles")).keySet());
        names.sort((a, b) -> ((String) a).compareTo((String) b));
        assertEquals(List.of(survivalFleet, newCampaignFleet), names);
        assertPyEquals("fleet9003_" + ZID, get(session, "paused_battles", newCampaignFleet, "battle", 3, "enemy_fleet"));
        assertPyEquals(Py.dict(survivalFleet, "survival units", newCampaignFleet, "campaign units"), session.get("fleet_holds"));
        assertPyEquals(survivalFleet, get(session, "survival", "player_fleet"));
    }

    @Test
    void survivalContinuesAfterPageLoad() {
        setupSession();
        userInfo().put("player", dict("{\"inventory\": {\"items\": {}}, \"level\": 50}"));
        world().put("objects", new PyList());
        String playerFleet = "fleet16_" + ZID;

        assertPyEquals(2L, get(BattlePause.loadSurvivalMode(dict("{\"set\": \"set3\", \"eliteMode\": false}")), "data", "state"));
        BattlePause.loadSurvivalMode(dict("{\"playerFleetName\": \"" + playerFleet + "\", \"set\": null, \"eliteMode\": false, \"playerFleet\": {"
                + "\"name\": \"" + playerFleet + "\", \"type\": \"army\", \"status\": 2152, \"units\": [\"V06,180,0,0,0\", \"UN33,780,0,1,0\"]}}"));
        session.put("battle", tuple(list("[0, 700]"), list("[20]"), new PyList(), Py.getItem(session.get("battle"), 3))); // some turns of wave 1
        BattlePause.pauseCurrentBattle();
        BattlePause.preparePausedBattlesForPageLoad(userObject());
        session.put("battle", null);
        session.put("fleets", new PyDict());

        Object res = get(BattlePause.loadSurvivalMode(dict("{\"set\": \"set3\", \"eliteMode\": false}")), "data"); // Survival Mode screen

        String newPlayerFleet = "fleet9000_" + ZID;
        assertPyEquals(3L, get(res, "state"));
        assertPyEquals(1L, get(res, "storage", "curWave"));
        assertPyEquals(newPlayerFleet, get(res, "playerFleet", "name"));
        assertPyEquals(list("[\"UN33,700,0,1,\"]"), get(res, "playerFleet", "units"));
        assertPyEquals(2152L, get(res, "playerFleet", "status"));
        assertPyEquals(list("[\"U01,20,0,0,\"]"), get(res, "enemyWaveFleet", "units"));
        assertPyEquals(Py.list(list("[0, 700]"), list("[20]")), Py.slice(session.get("battle"), 0L, 2L));

        session.put("last_battle", session.get("battle")); // wave won
        session.put("battle", null);
        ((PyDict) session.get("survival")).put("wave_won", Boolean.TRUE);
        res = get(BattlePause.loadSurvivalMode(dict("{\"set\": null, \"eliteMode\": false}")), "data");

        assertPyEquals(3L, get(res, "state"));
        assertPyEquals(2L, get(res, "storage", "curWave"));
        assertPyEquals(list("[\"UN33,700,0,1,\"]"), get(res, "playerFleet", "units"));
        assertPyEquals(Py.list(list("[0, 700]"), null), Py.slice(session.get("battle"), 0L, 2L));
    }

    /** The client deployed three UB96: the first from the inventory, the other two from the island. */
    private String[] setupCampaignBattleWithThreeUb96() {
        String[] f = setupPausedCampaignBattle();
        session.put("battle", tuple(list("[300, 300, 300]"), list("[100, 170, 150]"), new PyList(), Py.getItem(session.get("battle"), 3)));
        BattlePause.rememberFleetInfo(f[0], Py.dict("status", 104L, "type", "air", "uid", ZID));
        BattlePause.recordFleetSources(f[0], fleets().get(f[0]));
        Ctx.g().put("friendly_fleet", f[0]);
        return f;
    }

    private static List<Object> objectIds(PyList objects) {
        PyList out = new PyList();
        for (Object o : objects) out.add(Py.get(o, "id"));
        return out;
    }

    @Test
    void killedUnitsLeaveTheSave() {
        setupCampaignBattleWithThreeUb96();

        BattlePause.removeKilledPlayerUnits(list("[300, 300, 300]"), list("[300, 0, 120]")); // unit 1 (on the island) killed

        assertPyEquals(1L, get(player(), "inventory", "items", "UB96"));
        assertPyEquals(list("[8]"), objectIds((PyList) world().get("objects")));

        BattlePause.removeKilledPlayerUnits(list("[300, 0, 120]"), list("[0, 0, 0]")); // the rest: battle lost
        BattlePause.finishBattle(Py.getItem(session.get("battle"), 3));

        assertPyEquals(0L, get(player(), "inventory", "items", "UB96"));
        assertPyEquals(new PyList(), world().get("objects"));
    }

    @Test
    void unitsKilledAfterAResumeDontComeBackWhenTheBattleEnds() {
        setupCampaignBattleWithThreeUb96();
        BattlePause.removeKilledPlayerUnits(list("[300, 300, 300]"), list("[300, 0, 120]")); // unit 1 killed before the pause

        BattlePause.pauseCurrentBattle();
        BattlePause.preparePausedBattlesForPageLoad(userObject());
        session.put("battle", null);
        session.put("fleets", new PyDict());
        String newPlayer = "fleet9000_" + ZID;
        BattlePause.activateBattleFor(dict("{\"id\": [0, 1], \"fleet\": \"" + newPlayer + "\", \"target\": \"fleet9001_" + ZID + "\"}"));

        assertPyEquals(0L, get(player(), "inventory", "items", "UB96")); // unit 0 held
        PyList objects = (PyList) world().get("objects");
        assertEquals(1, objects.size()); // unit 2 held
        assertPyEquals(8L, get(objects.get(0), "id"));
        assertPyEquals(Py.dict("unit", 1L), get(objects.get(0), "data"));

        Ctx.g().put("friendly_fleet", newPlayer);
        BattlePause.removeKilledPlayerUnits(list("[300, 0, 120]"), list("[300, 0, 0]")); // unit 2 killed after the resume
        BattlePause.finishBattle(Py.getItem(session.get("battle"), 3)); // won

        assertPyEquals(1L, get(player(), "inventory", "items", "UB96")); // unit 0 is back
        assertPyEquals(new PyList(), world().get("objects"));
    }

    @Test
    void questFleetUnitsAreNotThePlayers() {
        String playerFleet = setupCampaignBattleWithThreeUb96()[0];
        ((PyDict) get(session, "fleet_info", playerFleet)).put("status", 1L); // Fleet.QUEST

        BattlePause.removeKilledPlayerUnits(list("[300, 300, 300]"), list("[0, 0, 0]"));

        assertPyEquals(1L, get(player(), "inventory", "items", "UB96"));
        assertEquals(2, ((PyList) world().get("objects")).size());
    }

    private PyDict un33() { return Py.dict("id", 5L, "itemName", Py.get(lookup("UN33"), "-name"), "position", "1,1,0"); }

    private void startSurvivalWithV06AndUn33(String playerFleet) {
        setupSession();
        userInfo().put("player", dict("{\"inventory\": {\"items\": {\"V06\": 1}}, \"level\": 50}"));
        world().put("objects", Py.list(un33()));
        BattlePause.loadSurvivalMode(dict("{\"set\": \"set3\", \"eliteMode\": false}"));
        BattlePause.loadSurvivalMode(dict("{\"playerFleetName\": \"" + playerFleet + "\", \"set\": null, \"eliteMode\": false, \"playerFleet\": {"
                + "\"name\": \"" + playerFleet + "\", \"type\": \"army\", \"status\": 2152, \"uid\": \"" + ZID + "\","
                + " \"units\": [\"V06,180,0,0,0\", \"UN33,780,0,1,0\"]}}"));
        Ctx.g().put("friendly_fleet", playerFleet);
    }

    @Test
    void survivalContinueBringsBackTheUnitsOfTheLostWave() {
        String playerFleet = "fleet16_" + ZID;
        startSurvivalWithV06AndUn33(playerFleet);
        session.put("battle", tuple(list("[0, 700]"), list("[20]"), new PyList(), Py.getItem(session.get("battle"), 3)));
        BattlePause.removeKilledPlayerUnits(list("[180, 780]"), list("[0, 700]")); // wave 1: the V06 died
        session.put("last_battle", session.get("battle"));
        session.put("battle", null);
        ((PyDict) session.get("survival")).put("wave_won", Boolean.TRUE);
        BattlePause.loadSurvivalMode(dict("{\"set\": null, \"eliteMode\": false}")); // wave 2
        BattlePause.removeKilledPlayerUnits(list("[0, 700]"), list("[0, 0]")); // the UN33 died: wave 2 lost
        BattleEngine.handleLoss(list("[0, 0]"));

        assertPyEquals(0L, get(player(), "inventory", "items", "V06"));
        assertPyEquals(new PyList(), world().get("objects"));

        Object res = get(BattlePause.loadSurvivalMode(dict("{\"set\": null, \"eliteMode\": false, \"continueGame\": true}")), "data");

        assertPyEquals(list("[\"UN33,700,0,1,\"]"), get(res, "playerFleet", "units"));
        assertPyEquals(Py.list(un33()), world().get("objects")); // wave 2's loss undone
        assertPyEquals(0L, get(player(), "inventory", "items", "V06")); // died in wave 1

        BattlePause.removeKilledPlayerUnits(list("[0, 700]"), list("[0, 0]")); // the continued wave is lost too

        assertPyEquals(new PyList(), world().get("objects"));
    }

    @Test
    void survivalContinueAfterAPageLoadBringsBackTheWholeWave() {
        String playerFleet = "fleet16_" + ZID;
        startSurvivalWithV06AndUn33(playerFleet);
        session.put("battle", tuple(list("[180, 780]"), list("[20]"), new PyList(), Py.getItem(session.get("battle"), 3)));
        BattlePause.removeKilledPlayerUnits(list("[180, 780]"), list("[0, 700]")); // the V06 died
        BattlePause.preparePausedBattlesForPageLoad(userObject()); // page load mid-wave
        session.put("battle", null);
        session.put("fleets", new PyDict());
        BattlePause.loadSurvivalMode(dict("{\"set\": \"set3\", \"eliteMode\": false}")); // continue the paused wave
        Ctx.g().put("friendly_fleet", get(session, "survival", "player_fleet"));
        BattlePause.removeKilledPlayerUnits(list("[0, 700]"), list("[0, 0]")); // the UN33 died: wave lost
        BattleEngine.handleLoss(list("[0, 0]"));

        Object res = get(BattlePause.loadSurvivalMode(dict("{\"set\": null, \"eliteMode\": false, \"continueGame\": true}")), "data");

        assertPyEquals(list("[\"V06,,0,0,\", \"UN33,,0,1,\"]"), get(res, "playerFleet", "units")); // as wave 1 started: full strength
        assertPyEquals(1L, get(player(), "inventory", "items", "V06"));
        assertPyEquals(Py.list(un33()), world().get("objects"));
    }

    @Test
    void usedAllyStaysUsedAfterAPageLoad() {
        String[] f = setupPausedCampaignBattle();
        String playerFleet = f[0], enemyFleet = f[1];
        player().put("tutorialProgress", "tut_step_powerUpPowerUsed");
        player().put("energy", 35L);
        player().put("energyMax", 35L);
        player().put("lastEnergyCheck", 0L);
        world().put("randSeedW", 1234567L);
        world().put("randSeedZ", 7654321L);
        session.put("quests", new PyList());
        fleets().put("ally_" + playerFleet, Py.list("M14")); // a mercenary
        // the client names the fleet the power-up targets: the enemy fleet
        BattleEngine.assignConsumableResponse(dict("{\"id\": 1, \"ch\": 3474, \"level\": 50, \"name\": \"M14\", \"fleet\": \"" + enemyFleet
                + "\", \"map\": \"C037\", \"code\": \"A0A\"}"));
        BattlePause.pauseCurrentBattle();
        BattlePause.preparePausedBattlesForPageLoad(userObject());

        Object player = Py.getItem(world().get("fleets"), 0);
        assertPyEquals(list("[{\"uid\": \"M14\", \"s\": 1}]"), get(player, "allies"));
    }

    @Test
    void pageLoadOnThePreBattleScreenKeepsNoBattle() {
        setupSession();
        userInfo().put("player", dict("{\"inventory\": {\"items\": {}}, \"level\": 50}"));
        world().put("objects", new PyList());
        String enemyFleet = "fleet25_" + ZID;
        session.put("fleets", Py.dict(enemyFleet, dict("{\"-U58\": \"1\"}")));
        session.put("battle", tuple(null, null, null, battleContext("C037", 2L, "campaign", null, enemyFleet))); // beginNextCampaign
        // an older version stashed such a battle without units; the client then hung while loading
        String old = "fleet9000_" + ZID;
        PyDict record = Py.dict("battle", Py.list(null, null, null, battleContext("C037", 2L, "campaign", old, "fleet9001_" + ZID)),
                "player_units", new PyList(), "enemy_fleet", dict("{\"-U58\": \"1\"}"), "allies", null, "info", new PyDict());
        session.put("paused_battles", Py.dict(old, record));

        BattlePause.preparePausedBattlesForPageLoad(userObject());

        assertPyEquals(new PyDict(), session.get("paused_battles"));
        assertPyEquals(new PyList(), world().get("fleets"));
        assertPyEquals(new PyList(), get(world(), "campaign", "active", "C037", "fleets"));
    }

    // ------------------------------------------------------------------ tier damage

    @Test
    void combatDamageBaseFollowsUnitTiers() {
        setupSession();
        Object nimitzern = lookup("UM71"), vintageBomber = lookup("U72");
        assertEquals(8, BattleEngine.getUnitTier(nimitzern));
        assertEquals(1, BattleEngine.getUnitTier(vintageBomber));

        userObject().put("experiments", new PyDict()); // variant 0: tiers don't matter
        assertPyEquals(25L, BattleEngine.getCombatDamageBase(nimitzern, vintageBomber));
        assertPyEquals(25L, BattleEngine.getCombatDamageBase(vintageBomber, nimitzern));

        userObject().put("experiments", Py.dict("empire_combat_damage", BattleEngine.COMBAT_DAMAGE_VARIANT));
        assertPyEquals(25L + 7 * 5, BattleEngine.getCombatDamageBase(nimitzern, vintageBomber));
        assertPyEquals(10L, BattleEngine.getCombatDamageBase(vintageBomber, nimitzern)); // 25 - 7 * 5, at least 10
        assertPyEquals(25L, BattleEngine.getCombatDamageBase(nimitzern, nimitzern));
    }

    @Test
    void sameTierUnitsDealTheSameDamageBothWays() {
        setupSession();
        userObject().put("experiments", Py.dict("empire_combat_damage", BattleEngine.COMBAT_DAMAGE_VARIANT));
        Object cadets = lookup("U01"), vintageBomber = lookup("U72");
        assertEquals(1, BattleEngine.getUnitTier(cadets));
        assertEquals(1, BattleEngine.getUnitTier(vintageBomber));
        assertPyEquals(25L, BattleEngine.getCombatDamageBase(cadets, vintageBomber));
        assertPyEquals(25L, BattleEngine.getCombatDamageBase(vintageBomber, cadets));
    }

    // ------------------------------------------------------------------ unit strings

    @Test
    void unitStrings() {
        assertPyEquals(list("[\"U43\", \"U43\", \"PCK\", \"U43\", \"U43\"]"),
                BattleEngine.decodeUnitStrings(list("[\"U43,,,,\", \"U43,,,,\", \"PCK,,,,\", \"U43,,,,\", \"U43,,,,\"]")));
        assertPyEquals("U43,,,,", BattleEngine.encodeUnitString("U43"));
    }
}
