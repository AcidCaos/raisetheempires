package com.rte.server.game;

import com.rte.server.py.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Buying and keeping resources (raisetheempires test/resources_test.py): Coins, Lumber (wood), Oil, the five ores,
 * Energy, Element Z and Empire Points.
 */
class ResourcesTest extends GameTestBase {
    static final String[] ORES = {"aluminum", "copper", "gold", "iron", "uranium"};

    /** (item code, resource, amount bought): the per-unit "variable" items of the (+) buttons and the "buy what's
     * missing" popup (coins 0.01 EP, wood/oil 0.1 EP, native ore 1 EP, other ores 1.2 EP), and the fixed packs. */
    static Stream<Arguments> purchases() {
        List<Arguments> a = new ArrayList<>(List.of(Arguments.of("VR00", "coins", 1000L), Arguments.of("VR01", "wood", 30L),
                Arguments.of("VR02", "oil", 30L), Arguments.of("RS08", "coins", 1L), Arguments.of("RS16", "coins", 1L),
                Arguments.of("RS06", "wood", 1L), Arguments.of("RS17", "wood", 1L), Arguments.of("RS07", "oil", 1L),
                Arguments.of("RS18", "oil", 1L)));
        for (int i = 0; i < ORES.length; i++) {
            a.add(Arguments.of("VR0" + (3 + i), ORES[i], 4L));
            a.add(Arguments.of("VR1" + (3 + i), ORES[i], 4L));
            a.add(Arguments.of("RS0" + (1 + i), ORES[i], 1L));
        }
        return a.stream();
    }

    /** A new player (initUser): level 1, 15 Empire Points, 5000 coins. */
    private void newPlayer() {
        session.put("profilePic", "assets/game/GeneralAssetGroup_UI.swf/TheVille_50.png");
        session.put("user_object", Server.initUser());
        session.put("quests", new PyList());
    }

    private PyDict resources() { return (PyDict) get(world(), "resources"); }

    private long resource(String name) { return Py.asLong(resources().get(name)); }

    private long cash() { return Py.asLong(player().get("cash")); }

    private static long bought(String code, long amount) {
        return amount * Py.asLong(Py.get(lookup(code), "resourceYield", "1"));
    }

    private static long epCost(String code, long amount) {
        return (long) Math.ceil(Py.asDouble(get(lookup(code), "cost", "-cash")) * amount);
    }

    @ParameterizedTest
    @MethodSource("purchases")
    void buyResourceWithEmpirePoints(String code, String resource, long amount) {
        newPlayer();
        player().put("cash", 1000L);
        long before = resource(resource);

        Server.buyItem(dict("{\"newPVE\": 0}"), code, amount);

        assertEquals(before + bought(code, amount), resource(resource));
        assertEquals(1000 - epCost(code, amount), cash());
    }

    @ParameterizedTest
    @MethodSource("purchases")
    void buyResourceWhenItRanOut(String code, String resource, long amount) {
        newPlayer();
        player().put("cash", 1000L);
        resources().put(resource, 0L);

        Server.buyItem(dict("{\"newPVE\": 0}"), code, amount);

        assertEquals(bought(code, amount), resource(resource));
    }

    @ParameterizedTest
    @MethodSource("purchases")
    void buyResourceWithoutEnoughEmpirePointsIsRefused(String code, String resource, long amount) {
        newPlayer();
        player().put("cash", epCost(code, amount) - 1);
        long before = resource(resource);

        Server.buyItem(dict("{\"newPVE\": 0}"), code, amount);

        assertEquals(before, resource(resource));
        assertEquals(epCost(code, amount) - 1, cash());
    }

    @Test
    void buyOreWithCoinsNeedsTheCoins() {
        for (int i = 0; i < ORES.length; i++) {
            newPlayer();
            String code = "RS1" + (1 + i); // 10 ore for 4000 coins
            resources().put("coins", 3999L);
            long before = resource(ORES[i]);

            Server.buyItemsResponse(Py.dict("itemData", Py.dict(code, 1L)));
            assertEquals(before, resource(ORES[i]));
            assertEquals(3999L, resource("coins"));

            resources().put("coins", 4000L);
            Server.buyItemsResponse(Py.dict("itemData", Py.dict(code, 1L)));
            assertEquals(before + 10, resource(ORES[i]));
            assertEquals(0L, resource("coins"));
        }
    }

    @Test
    void buySeveralMissingResourcesAtOnce() {
        newPlayer();
        player().put("cash", 100L);
        resources().put("coins", 0L);
        resources().put("wood", 0L);
        resources().put("oil", 0L);

        // "Buy the missing resources" popup (TBuyItems) for a building that needs 500 coins, 20 wood and 10 oil
        Server.buyItemsResponse(Py.dict("itemData", Py.dict("VR00", 500L, "VR01", 20L, "VR02", 10L),
                "useCash", true, "needResources", true));

        assertArrayEquals(new long[]{500, 20, 10}, new long[]{resource("coins"), resource("wood"), resource("oil")});
        assertEquals(100 - 5 - 2 - 1, cash());
    }

    @Test
    void buyEnergyPack() {
        newPlayer();
        player().put("cash", 100L);

        Server.buyItem(dict("{\"newPVE\": 0}"), "EN5", 1L); // 10 energy for 10 EP, used from the inventory afterwards

        assertPyEquals(1L, get(player(), "inventory", "items", "EN5"));
        assertEquals(90L, cash());
    }

    @Test
    void energyRefillIsFree() {
        newPlayer();
        player().put("energy", 3L);

        Server.purchaseEnergyRefillResponse(new PyDict());

        assertEquals(Py.asLong(player().get("energyMax")), Py.asLong(player().get("energy")));
        assertEquals(15L, cash());
    }

    @ParameterizedTest
    @CsvSource({"1,0", "19,0", "20,5", "23,5", "24,6", "40,10", "60,15", "99,15"})
    void elementZCap(long level, long cap) {
        newPlayer();
        player().put("level", level);

        assertEquals(cap, Server.manaCap());
    }

    @Test
    void elementZRefillIsFreeAndFillsToTheCap() {
        newPlayer();
        player().put("level", 40L);
        Py.setItem(player().get("mana"), "value", 2L);

        Server.purchaseManaRefillResponse();

        assertEquals(10L, Py.asLong(get(player(), "mana", "value")));
        assertEquals(15L, cash());
    }

    @Test
    void elementZRefillKeepsMoreThanTheCap() {
        newPlayer();
        player().put("level", 40L);
        Py.setItem(player().get("mana"), "value", 100L);

        Server.purchaseManaRefillResponse();

        assertEquals(100L, Py.asLong(get(player(), "mana", "value")));
    }

    @Test
    void valuesAreKeptWithin0AndTheGameLimit() {
        newPlayer();
        resources().putAll(Py.dict("coins", -300L, "wood", -1L, "oil", 5L, "energy", -7L, "aluminum", 2147483648L,
                "copper", -5L, "gold", 0L, "iron", 0L, "uranium", 0L));
        player().put("cash", -15L);
        player().put("energy", -2.0);
        Py.setItem(player().get("mana"), "value", -4L);

        Server.keepSaveValuesInRange();

        assertPyEquals(dict("{\"coins\": 0, \"wood\": 0, \"oil\": 5, \"energy\": 0, \"aluminum\": 2147483647, "
                + "\"copper\": 0, \"gold\": 0, \"iron\": 0, \"uranium\": 0}"), resources());
        assertEquals(0L, cash());
        assertEquals(0.0, Py.asDouble(player().get("energy")));
        assertEquals(0L, Py.asLong(get(player(), "mana", "value")));
    }

    @Test
    void getEmpirePointsStaysWithinTheGameLimit() {
        newPlayer();
        SaveEditor.addEmpirePoints(10000);
        assertEquals(15L + 10000, cash());

        player().put("cash", 2147480000L);
        SaveEditor.addEmpirePoints(10000);
        assertEquals(2147483647L, cash());
    }
}
