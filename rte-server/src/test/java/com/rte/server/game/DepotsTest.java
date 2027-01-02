package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** Port of test/depots_test.py: storing units, taking them out, upgrades, quests, and depot units in battle. */
class DepotsTest extends WorldTestBase {
    private PyDict depot(long id, String name, String items) {
        PyDict d = object(id, name, "60,60,0", "14");
        if (items != null) d.put("items", dict(items));
        return d;
    }

    private PyDict store(PyDict depot, Object code, Object... params) {
        PyDict order = Py.dict("item", code, "facid", -1L);
        order.putAll(Py.dict(params));
        return action("add", Py.asLong(depot.get("id")), (String) depot.get("itemName"), (String) depot.get("position"), order);
    }

    @Test
    void unitFromTheIslandGoesIntoTheDepot() {
        setupWorld();
        PyDict army = depot(50, ARMY, null);
        object(7, "infantry01", "1,1,0", "0");
        object(8, "infantry01", "2,1,0", "0");
        assertPyEquals(50L, get(store(army, "U01", "itemid", 8L), "data", "id"));
        assertPyEquals(Py.list(50L, 7L), ids());
        assertPyEquals(Py.dict("U01", 1L), army.get("items"));
    }

    @Test
    void unitThatIsGoneOrInABattleIsNotStored() {
        setupWorld();
        PyDict army = depot(50, ARMY, null);
        object(7, "infantry01", "1,1,0", "0").put("data", Py.dict("unit", 1L));
        store(army, "U01", "itemid", 7L);
        store(army, "U01", "itemid", 99L);
        assertPyEquals(Py.list(50L, 7L), ids());
        assertEquals(0, Depots.depotUnitCount(army));
    }

    @ParameterizedTest
    @ValueSource(longs = {Depots.SOURCE_INVENTORY, Depots.SOURCE_BUILDING})
    void unitFromTheInventoryGoesIntoTheDepot(long source) {
        setupWorld();
        PyDict army = depot(50, ARMY, null);
        items().put("U01", 1L);
        store(army, "U01", "itemid", -1L, "source", source);
        assertFalse(items().containsKey("U01"));
        assertPyEquals(Py.dict("U01", 1L), army.get("items"));
    }

    @Test
    void unitBoughtIntoTheDepotIsPaid() {
        setupWorld();
        PyDict army = depot(50, ARMY, null);
        player().put("cash", 1000L);
        for (Object i : (PyList) get(GameSettings.gameSettings, "settings", "items", "item")) {
            Object cost = Py.get(i, "cost", null);
            if (!Py.eq(Py.get(i, "-subtype", null), "army") || !Py.contains(i, "-unitClass")
                    || !(cost instanceof PyDict) || !Py.contains(cost, "-cash")) continue;
            store(army, Py.get(i, "-code"), "itemid", -1L, "source", Depots.SOURCE_STORE);
            assertPyEquals(1000L - Py.asLong(Py.get(cost, "-cash")), player().get("cash"));
            assertEquals(1, Depots.depotUnitCount(army));
            return;
        }
        fail("no such unit");
    }

    @Test
    void fullDepotAndWrongKindOfUnitAreRefused() {
        setupWorld();
        PyDict army = depot(50, ARMY, "{\"U01\": 4}"), navy = depot(51, NAVY, null); // tier 1 holds 4
        object(7, "infantry01", "1,1,0", "0");
        store(army, "U01", "itemid", 7L);
        store(navy, "U01", "itemid", 7L);
        assertPyEquals(Py.list(50L, 51L, 7L), ids());
        assertEquals(4, Depots.depotUnitCount(army));
        assertEquals(0, Depots.depotUnitCount(navy));
    }

    @Test
    void unitMovesBetweenDepotsAndBackIntoItsOwn() {
        setupWorld();
        PyDict first = depot(50, ARMY, "{\"U01\": 4}"), second = depot(51, ARMY, null);
        store(second, "U01", "itemid", -1L, "facid", 50L);
        assertPyEquals(Py.dict("U01", 3L), first.get("items"));
        assertPyEquals(Py.dict("U01", 1L), second.get("items"));
        first.put("items", Py.dict("U01", 4L));
        store(first, "U01", "itemid", -1L, "facid", 50L); // picked up and dropped on the same, full depot
        assertPyEquals(Py.dict("U01", 4L), first.get("items"));
    }

    @Test
    void unitIsPlacedFromTheDepot() {
        setupWorld();
        PyDict army = depot(50, ARMY, "{\"U01\": 1}");
        world().put("globalObjectId", 100L);
        assertPyEquals(101L, get(action("placeFromWarehouse", 101, "infantry01", "5,5,0", Py.dict("warehouseIdNum", 50L)), "data", "id"));
        assertPyEquals(new PyDict(), army.get("items"));
        assertPyEquals(Py.list(50L, 101L), ids());
        action("placeFromWarehouse", 102, "infantry01", "6,5,0", Py.dict("warehouseIdNum", 50L)); // nothing left in it
        assertEquals(2, objects().size());
        assertPyEquals(102L, world().get("globalObjectId")); // the client counted it
    }

    @ParameterizedTest
    @CsvSource({ARMY + ",XMD1", NAVY + ",XND1", AIR + ",XAD1"})
    void upgradeUsesThePartsAndAddsSpace(String name, String upgrade) {
        setupWorld();
        PyDict building = depot(50, name, null);
        for (String part : new String[]{"B245", "B246", "B242"}) items().put(part, 3L);
        items().put("B241", 5L);
        action("setState", 50, name, "60,60,0", Py.dict("referenceItem", upgrade));
        assertEquals("14", building.get("state"));
        assertPyEquals(2L, building.get("tier"));
        assertEquals(8, Depots.depotCapacity(building));
        assertPyEquals(2L, Py.get(items(), "B241"));
        for (String part : new String[]{"B245", "B246", "B242"}) assertFalse(items().containsKey(part), part);
        assertNull(building.get("referenceItem"));
    }

    @Test
    void depotIsBuiltByClicking() {
        setupWorld();
        resources().put("coins", 100000L);
        resources().put("wood", 100000L);
        action("place", 0, ARMY, "60,60,0", Py.dict("isGift", false, "referenceItem", null));
        PyDict army = (PyDict) objects().get(0);
        for (int i = 0; i < 10 && !"14".equals(army.get("state")); i++)
            action("setState", Py.asLong(army.get("id")), ARMY, "60,60,0", Py.dict("referenceItem", null));
        assertEquals("14", army.get("state"));
        assertEquals(4, Depots.depotCapacity(army));
    }

    @Test
    void depotQuests() {
        setupWorld();
        PyDict army = depot(50, ARMY, null);
        object(7, "infantry01", "1,1,0", "0");
        ((PyDict) userObject().get("experiments")).putAll(Depots.depotExperiments());
        session.put("quests", Py.list(QuestEngine.newQuest(QuestEngine.lookupQuest("QB134")), QuestEngine.newQuest(QuestEngine.lookupQuest("QB136"))));
        assertPyEquals(Py.list(1L, 1L, 0L), get(session, "quests", 0, "progress")); // the depot was there before the quest
        store(army, "U01", "itemid", 7L);
        action("setState", 50, ARMY, "60,60,0", Py.dict("referenceItem", "XMD1"));
        assertPyEquals(Boolean.TRUE, quests().get("QB134"));
        assertPyEquals(Boolean.TRUE, quests().get("QB136"));
    }

    @Test
    void commandCenterGivesAFreeTier() {
        setupWorld();
        PyDict full = depot(50, ARMY, null), second = depot(51, ARMY, null);
        full.put("tier", 11L);
        assertTrue(Depots.giveDepotBonus(Py.dict("-className", "BuildingPartsCyber")));
        assertFalse(Depots.giveDepotBonus(Py.dict("-className", "SimpleClick")));
        assertPyEquals(11L, full.get("tier"));
        assertPyEquals(2L, second.get("tier"));
    }

    @Test
    void experimentsAreTheOnesTheDepotsNeed() {
        setupWorld();
        for (String name : new String[]{ARMY, NAVY, AIR}) {
            Object needed = Py.get(GameSettings.lookupItemByName(name), "requiredExperiment");
            assertEquals(Py.asLong(Py.get(needed, "-variants")), Depots.depotExperiments().get(Py.get(needed, "-name")));
            assertPyEquals(3L, get(userObject(), "experiments", Py.get(needed, "-name")));
        }
    }

    // ---------------------------------------------------------------- battles

    private static final String FLEET = "fleet14_" + ZID, ENEMY_FLEET = "fleet15_" + ZID;

    /** Three UB96: one in the inventory, none on the island, two in the air depot. */
    private PyDict battleWithTwoDepotUnits() {
        setupSession();
        session.put("fleets", dict("{\"" + FLEET + "\": [\"UB96,300,0,0,0\", \"UB96,300,0,1,0\", \"UB96,300,0,2,0\"],"
                + " \"" + ENEMY_FLEET + "\": {\"-U58\": \"1\", \"-SU02\": \"1\", \"-U63\": \"1\"}}"));
        userInfo().put("player", dict("{\"inventory\": {\"items\": {\"UB96\": 1}}, \"level\": 50}"));
        world().put("objects", new PyList());
        PyDict air = object(90, AIR, "1,1,0", "14");
        air.put("items", Py.dict("UB96", 2L));
        session.put("battle", tuple(list("[300, 300, 300]"), list("[100, 170, 150]"), new PyList(),
                battleContext("C037", 2L, "campaign", FLEET, ENEMY_FLEET)));
        BattlePause.rememberFleetInfo(FLEET, Py.dict("status", 104L, "type", "air", "uid", ZID));
        BattlePause.recordFleetSources(FLEET, fleets().get(FLEET));
        Ctx.g().put("friendly_fleet", FLEET);
        return air;
    }

    @Test
    void unitsKilledInBattleLeaveTheDepot() {
        PyDict air = battleWithTwoDepotUnits();
        assertPyEquals(list("[1, 2, 2]"), get(session, "fleet_info", FLEET, "sources"));
        BattlePause.removeKilledPlayerUnits(list("[300, 300, 300]"), list("[300, 0, 300]"));
        assertPyEquals(Py.dict("UB96", 1L), air.get("items"));
        assertPyEquals(1L, items().get("UB96"));
    }

    @Test
    void islandUnitsFightBeforeDepotUnits() {
        battleWithTwoDepotUnits();
        object(8, (String) Py.get(lookup("UB96"), "-name"), "3,3,0", "0");
        assertPyEquals(list("[1, 0, 2]"), BattlePause.unitSources(null, Py.list("UB96", "UB96", "UB96"), list("[0, 1, 2]")));
    }

    @Test
    void depotUnitsOfAPausedBattleStayHeldAndDieAfterTheResume() {
        PyDict air = battleWithTwoDepotUnits();
        BattlePause.pauseCurrentBattle();
        BattlePause.preparePausedBattlesForPageLoad(userObject());
        session.put("battle", null);
        session.put("fleets", new PyDict());
        String resumed = "fleet9000_" + ZID;
        assertPyEquals(Py.dict("UB96", 2L), air.get("items")); // the client takes the held ones off itself ("store" 2)
        assertPyEquals(Py.dict("UB96", 0L), BattlePause.freeDepotUnits());
        assertPyEquals(dict("{\"0\": 1, \"1\": 2, \"2\": 2}"), get(session, "fleet_holds", resumed, "store"));

        BattlePause.activateBattleFor(dict("{\"id\": [0, 1], \"fleet\": \"" + resumed + "\", \"target\": \"fleet9001_" + ZID + "\"}"));
        Ctx.g().put("friendly_fleet", resumed);
        BattlePause.removeKilledPlayerUnits(list("[300, 300, 300]"), list("[300, 0, 300]"));
        BattlePause.finishBattle(Py.getItem(session.get("battle"), 3));
        assertPyEquals(Py.dict("UB96", 1L), air.get("items"));
        assertPyEquals(Py.dict("UB96", 1L), BattlePause.freeDepotUnits());
        assertPyEquals(1L, items().get("UB96"));
    }

    @Test
    void survivalContinuePutsLostUnitsBackIntoTheDepot() {
        PyDict air = battleWithTwoDepotUnits();
        BattlePause.removeKilledPlayerUnits(list("[300, 300, 300]"), list("[300, 0, 0]"));
        assertPyEquals(new PyDict(), air.get("items"));
        BattlePause.restoreLostUnits(FLEET);
        assertPyEquals(Py.dict("UB96", 2L), air.get("items"));
    }

    @Test
    void unitsKilledInAnInvasionLeaveTheSave() {
        setupWorld();
        PyDict army = depot(50, ARMY, "{\"U01\": 1}");
        object(7, "infantry01", "1,1,0", "0");
        session.put("fleets", new PyDict());
        items().put("U01", 1L);
        String name = "fleet24_" + ZID;
        Server.loadChallengeResponse(dict("{\"challengeFleetName\": \"FleetName\", \"challengeeFleet\": {\"name\": \"" + name
                + "\", \"type\": \"army\", \"uid\": \"" + ZID + "\", \"status\": 8, \"units\": [\"U01,30,0,0,0\", \"U01,30,0,1,0\", \"U01,30,0,2,0\"]}}"));
        Ctx.g().put("friendly_fleet", name);
        BattlePause.removeKilledPlayerUnits(list("[30, 30, 30]"), list("[0, 0, 0]"));
        assertPyEquals(0L, Py.get(items(), "U01", 0L));
        assertPyEquals(Py.list(50L), ids());
        assertPyEquals(new PyDict(), army.get("items"));
    }
}
