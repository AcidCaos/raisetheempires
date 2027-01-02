package com.rte.server.game;

import com.rte.server.py.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Port of test/world_objects_test.py: selling, the Titan Lab, the Titan's name and roads. */
class WorldObjectsTest extends WorldTestBase {
    @BeforeEach
    void world_() { setupWorld(); }

    @ParameterizedTest
    @CsvSource({"tree51,3", "rock02,3", "bush 01,3", "Tarmack,0"})
    void sellingRemovesTheSoldObjectNotAnotherOneOnTheSameTile(String hidden, String state) {
        object(3001, hidden, "50,64,0", state);
        object(10170, "Brick House", "50,64,0", "8");
        action("sell", 10170, "Brick House", "50,64,0");
        assertPyEquals(Py.list(3001L), ids());
    }

    @Test
    void sellingOneOfTwoEqualObjectsOnATileRemovesTheRightOne() {
        object(10001, "Hedge 01", "5,5,0", "0");
        object(10002, "Hedge 01", "5,5,0", "0");
        action("sell", 10002, "Hedge 01", "5,5,0");
        assertPyEquals(Py.list(10001L), ids());
    }

    @Test
    void sellingWithAnIdOfAnotherItemUsesThePosition() {
        object(10001, "Brick House", "1,1,0", "8");
        object(10002, "Hedge 01", "5,5,0", "0");
        action("sell", 10001, "Hedge 01", "5,5,0");
        assertPyEquals(Py.list(10001L), ids());
    }

    @Test
    void sellingSomethingThatIsGoneChangesNothing() {
        object(3001, "tree51", "50,64,0", "3");
        action("sell", 10170, "Brick House", "50,64,0");
        assertPyEquals(Py.list(3001L), ids());
        assertPyEquals(1000L, resources().get("coins"));
    }

    @ParameterizedTest
    @CsvSource({"Hedge 01,1", "Brick House,175"})
    void sellingPaysWhatTheClientShows(String itemName, long price) {
        object(10001, itemName, "5,5,0", "8");
        action("sell", 10001, itemName, "5,5,0");
        assertPyEquals(1000L + price, resources().get("coins"));
    }

    @Test
    void sellPriceOfAnItemBoughtWithEmpirePoints() {
        assertEquals(22, GameSettings.sellPrice(dict("{\"cost\": {\"-cash\": \"15\"}}")));
        assertEquals(0, GameSettings.sellPrice(new PyDict()));
    }

    @Test
    void movedObjectIsSoldAtItsNewPlace() {
        object(3001, "tree51", "60,54,0", "3");
        object(10001, "Hedge 01", "5,5,0", "0");
        action("move", 10001, "Hedge 01", "60,54,0", dict("{\"x\": 60, \"y\": 54, \"direction\": 0}"));
        action("sell", 10001, "Hedge 01", "60,54,0");
        assertPyEquals(Py.list(3001L), ids());
    }

    @Test
    void titanLabCanBeBuiltUpToTheActiveTitan() {
        player().put("level", 42L);
        PyDict lab = object(10001, "MechLab", "50,57,0", "1");
        PyDict click = Py.dict("cancel", false);
        for (int i = 0; i < 5; i++) action("setState", 10001, "MechLab", "50,57,0", click);
        assertEquals("11", lab.get("state"));
        assertFalse(lab.containsKey("data"));
        action("setState", 10001, "MechLab", "50,57,0", click);
        assertEquals("14", lab.get("state"));
        assertPyEquals(42L, get(lab, "data", "playerLevel"));
        player().put("level", 43L);
        action("setState", 10001, "MechLab", "50,57,0", click);
        action("setState", 10001, "MechLab", "50,57,0", click);
        assertEquals("20", lab.get("state"));
        assertPyEquals(42L, get(lab, "data", "playerLevel"));
    }

    @Test
    void titanLabBuiltBeforeTheLevelWasStoredGetsItOnLoading() {
        player().put("level", 42L);
        object(10001, "MechLab", "50,57,0", "17");
        object(10002, "Brick House", "1,1,0", "14");
        object(10003, "MechLab", "60,57,0", "11");
        StateMachine.storeMissingTitanLabLevels();
        assertPyEquals(Py.list(Py.dict("playerLevel", 42L), null, null), objectsData(objects()));
    }

    @Test
    void titanNameIsSavedAndAnEmptyOneRefused() {
        assertPyEquals(Py.dict("name", "Iron Duke", "result", 0L), Py.get(Server.titanNameResponse(" Iron Duke "), "data"));
        assertPyEquals(4L, get(Server.titanNameResponse("  "), "data", "result"));
        assertEquals("Iron Duke", userInfo().get("titanName"));
    }

    @Test
    void roadTiles() {
        assertEquals(Set.of(List.of(5L, 5L), List.of(5L, 6L), List.of(5L, 7L), List.of(6L, 5L), List.of(7L, 5L)),
                Server.roadCells(Py.list("5,7|5,5", "5,5|5,5", "6,5|7,5")));
        assertTrue(Server.roadCells(null).isEmpty());
    }

    @Test
    void sellingARoadPaysAndBuyingOneCostsWhatTheClientShows() {
        world().put("roadData", Py.list("5,5|5,7"));
        Server.sellRoadResponse(Py.list("5,5|5,6"));
        assertPyEquals(1001L, resources().get("coins"));
        Server.buyRoadResponse(Py.list("5,5|5,6", "9,9|9,9"));
        assertPyEquals(981L, resources().get("coins"));
        assertPyEquals(Py.list("5,5|5,6", "9,9|9,9"), world().get("roadData"));
    }

    @Test
    void sellingTheMiddleOfARoadPaysOnceAndMovingIsFree() {
        world().put("roadData", Py.list("5,5|5,7"));
        Server.sellRoadResponse(Py.list("5,5|5,5", "5,7|5,7"));
        assertPyEquals(1001L, resources().get("coins"));
        Server.updateRoadsResponse(Py.list("5,5|5,5", "8,8|8,8"));
        Server.sellRoadResponse(Py.list("5,5|5,5", "8,8|8,8"));
        Server.buyRoadResponse(Py.list("5,5|5,5", "8,8|8,8"));
        assertPyEquals(1001L, resources().get("coins"));
    }
}
