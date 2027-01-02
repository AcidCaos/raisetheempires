package com.rte.server.game;

import com.rte.server.py.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Molten Terror part II and the Bombing Run mini-game (raisetheempires 44b6676): the new-user experiments
 * (test_init_user's fixture) and the MiniGameService calls.
 */
class BombingRunTest extends GameTestBase {

    /** A new player (initUser) at level 20 with 100 Empire Points, coins counted from 0. */
    private PyDict bomberSession() {
        session.put("profilePic", "assets/game/GeneralAssetGroup_UI.swf/TheVille_50.png");
        session.put("user_object", Server.initUser());
        session.put("quests", new PyList());
        player().put("level", 20L);
        player().put("cash", 100L);
        Py.setItem(get(world(), "resources"), "coins", 0L);
        return player();
    }

    private PyDict items() { return (PyDict) get(player(), "inventory", "items"); }

    private static PyDict data(Object response) { return (PyDict) Py.get(response, "data"); }

    @Test
    void initUserTurnsOnMoltenTerrorIIAndTheBombingRun() {
        session.put("profilePic", "assets/game/GeneralAssetGroup_UI.swf/TheVille_50.png");
        Object experiments = get(Server.initUser(), "experiments");
        assertPyEquals(3L, Py.get(experiments, "empire_campaign_2_5"));
        assertPyEquals(1L, Py.get(experiments, "empire_bombingrun_master"));
    }

    @Test
    void initUserShowsTier8UnitsInOlderSaves() {
        // py 12bfb26: older saves lack empire_tier_8, so Venom and the other tier 8/9 units stayed out of the inventory
        bomberSession();
        PyDict experiments = (PyDict) get(session, "user_object", "experiments");
        experiments.remove("empire_tier_8");
        Server.userResponse();
        assertPyEquals(4L, experiments.get("empire_tier_8"));
    }

    @Test
    void olderSavesGetTheMiniGameFields() {
        PyDict player = bomberSession();
        for (String k : new String[]{"miniGamePlayedTS", "bomberFuel", "miniGameTotalFuel", "miniGameRewards", "mgrsData"})
            player.remove(k);
        Server.bomberPlayer();
        assertPyEquals(0L, player.get("miniGamePlayedTS"));
        assertPyEquals(1000L, player.get("bomberFuel"));
        assertPyEquals(1500L, player.get("miniGameTotalFuel"));
        assertPyEquals(new PyList(), player.get("miniGameRewards"));
        String key = Py.str(player.get("mgrsData"));
        assertTrue(key.matches("\\d{4}"), key);
        Server.bomberPlayer();
        assertEquals(key, player.get("mgrsData"), "an existing prize key is kept");
    }

    @Test
    void loadGameResetsAfter24HoursAndSendsTheEncodedNextPrize() {
        PyDict player = bomberSession();
        player.put("miniGamePlayedTS", 0L);
        player.put("bomberFuel", 10L);
        PyDict d = data(Server.miniGameLoadResponse());
        assertPyEquals(2L, items().get(Server.BOMBER_FREE_BOMB));
        assertPyEquals(1500L, d.get("fuel"));
        double sc = Py.asDouble(d.get("sc"));
        assertTrue(sc > 0 && sc < 1);
        Object next = session.get("bomber_next");
        assertPyEquals(sc, Py.get(next, "sc"));
        // the client decodes sr with the same key (BomberGameManager.doXOR)
        long key = Math.floorMod(Py.asLong(GameSettings.getZid()), 10000L) ^ Py.asLong(player.get("mgrsData")) ^ 0x1EE3;
        StringBuilder code = new StringBuilder();
        for (Object c : (List<?>) d.get("sr")) code.append((char) (Py.asLong(c) ^ key));
        assertEquals(Py.get(next, "code"), code.toString());
        // the prize belongs to the crate the client's sc lands on at bomb tier 1
        assertPyEquals(Server.bomberCrateFor(sc, 1), Py.get(next, "crate"));
        assertNotNull(Server.BOMBER_LOOT.get(Py.str(Py.get(next, "crate"))));
    }

    @Test
    void loadGameWithin24HoursKeepsFuelAndBombs() {
        PyDict player = bomberSession();
        Server.bomberPlayer();
        player.put("miniGamePlayedTS", (long) Math.floor(com.rte.server.py.Clock.toTimestamp(com.rte.server.py.Clock.now())));
        player.put("bomberFuel", 321L);
        items().put(Server.BOMBER_FREE_BOMB, 1L);
        assertPyEquals(321L, data(Server.miniGameLoadResponse()).get("fuel"));
        assertPyEquals(1L, items().get(Server.BOMBER_FREE_BOMB));
    }

    @Test
    void crateFollowsTheTiersHitChances() {
        // tier 1: MCR0 0.30, MCR1 0.25, MCR2 0.25, MCR3 0.15, MCR4 0.05 (gameSettings miniGames MIG0)
        assertEquals("MCR0", Server.bomberCrateFor(0.0001, 1));
        assertEquals("MCR0", Server.bomberCrateFor(0.30, 1));
        assertEquals("MCR1", Server.bomberCrateFor(0.3001, 1));
        assertEquals("MCR4", Server.bomberCrateFor(0.9999, 1));
        assertEquals("MCR1", Server.bomberCrateFor(0.0001, 2));
    }

    @Test
    void bombTiersWrapAtResetTierAndRewardTierStopsAtNumBombTiers() {
        PyDict player = bomberSession();
        player.put("bombTierReached", 0L);
        assertArrayEquals(new long[]{1, 1}, Server.bomberNextTiers(player));
        player.put("bombTierReached", 6L);
        assertArrayEquals(new long[]{7, 5}, Server.bomberNextTiers(player));
        player.put("bombTierReached", 8L);   // resetTier = 8
        assertArrayEquals(new long[]{1, 1}, Server.bomberNextTiers(player));
    }

    @Test
    void dropBombUsesAFreeBombFirstAndDeliversThePreparedPrize() {
        PyDict player = bomberSession();
        Server.bomberPlayer();
        items().put(Server.BOMBER_FREE_BOMB, 2L);
        items().put(Server.BOMBER_PAID_BOMB, 3L);
        session.put("bomber_next", Py.dict("sc", 0.5, "crate", "MCR2", "code", "N23", "amount", 1L));
        PyDict d = data(Server.miniGameDropBombResponse());
        assertPyEquals(1L, items().get(Server.BOMBER_FREE_BOMB));
        assertPyEquals(3L, items().get(Server.BOMBER_PAID_BOMB));
        assertPyEquals(1L, items().get("N23"));
        assertPyEquals(Py.dict("itemCode", "N23", "amount", 1L, "handler", "addLootToInventory"), d.get("reward"));
        assertPyEquals(Py.list("2,N23,1"), player.get("miniGameRewards"));
        assertPyEquals(1L, player.get("bombTierReached"));
        assertPyEquals(1L, player.get("miniGameRewardTier"));
        assertNotNull(d.get("sr"), "the next prize comes with the response");
    }

    @Test
    void dropBombPaysOutGenericPrizesAndKeepsTheLastFiveRewards() {
        PyDict player = bomberSession();
        Server.bomberPlayer();
        player.put("miniGameRewards", Py.list("0,xp,50", "0,xp,50", "0,xp,50", "0,xp,50", "0,xp,100"));
        items().put(Server.BOMBER_PAID_BOMB, 1L);   // no free bombs left: a bought one is used
        session.put("bomber_next", Py.dict("sc", 0.5, "crate", "MCR1", "code", "coins", "amount", 2500L));
        PyDict d = data(Server.miniGameDropBombResponse());
        assertPyEquals(0L, items().get(Server.BOMBER_PAID_BOMB));
        assertPyEquals(2500L, get(world(), "resources", "coins"));
        assertPyEquals(Py.dict("itemCode", "coins", "amount", 2500L, "handler", "addResource"), d.get("reward"));
        assertPyEquals(Py.list("0,xp,50", "0,xp,50", "0,xp,50", "0,xp,100", "1,coins,2500"), player.get("miniGameRewards"));
    }

    @Test
    void dropBombWithoutABombGivesNothing() {
        bomberSession();
        Server.bomberPlayer();
        session.put("bomber_next", Py.dict("sc", 0.5, "crate", "MCR0", "code", "xp", "amount", 50L));
        PyDict d = data(Server.miniGameDropBombResponse());
        assertPyEquals("0", d.get("reward"));
        assertPyEquals(0L, player().get("xp"));
    }

    @Test
    void stopStoresTheClientsFuelWithinLimits() {
        PyDict player = bomberSession();
        Server.bomberPlayer();
        Server.miniGameStopResponse(700.5);
        assertPyEquals(700.5, player.get("bomberFuel"));
        Server.miniGameStopResponse("2000");
        assertPyEquals(1500.0, player.get("bomberFuel"));
        Server.miniGameStopResponse(-5L);
        assertPyEquals(0.0, player.get("bomberFuel"));
        assertPyEquals(0.0, data(Server.miniGameStopResponse(null)).get("fuel"));
    }

    @Test
    void buyFuelChargesEmpirePointsAndRefillsWithoutResettingTiers() {
        PyDict player = bomberSession();
        Server.bomberPlayer();
        player.put("bomberFuel", 0L);
        player.put("bombTierReached", 4L);
        items().put(Server.BOMBER_FREE_BOMB, 0L);
        long cost = Py.asLong(Server.getCashCost(lookup(Server.BOMBER_FUEL), 1L));
        Server.miniGameBuyFuelResponse();
        assertPyEquals(100L - cost, player.get("cash"));
        assertPyEquals(1500L, player.get("bomberFuel"));
        assertPyEquals(2L, items().get(Server.BOMBER_FREE_BOMB));
        assertPyEquals(4L, player.get("bombTierReached"));
    }
}
