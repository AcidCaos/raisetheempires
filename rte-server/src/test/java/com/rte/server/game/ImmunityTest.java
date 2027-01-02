package com.rte.server.game;

import com.rte.server.py.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** Port of test/immunity_test.py: the World Embassy, its quests, and the immunity from invasions it gives. */
class ImmunityTest extends WorldTestBase {
    private static final long HOUR = 3600, ENEMY = 5805872924412502L;
    private static final LocalDateTime START = LocalDateTime.of(2027, 1, 15, 8, 0);
    private PyDict enemy;

    @BeforeEach
    void players() {
        Clock.setFixed(START);
        setupWorld();
        userObject().put("pvp", dict("{\"invaders\": {\"pve\": {\"quest\": true}}, \"immunity\": []}"));
        player().put("cash", 10L);
        player().put("level", 20L);
        enemy = (PyDict) Py.deepCopy(userObject());
        Py.setItem(get(enemy, "userInfo", "player"), "uid", ENEMY);
        Py.setItem(enemy.get("userInfo"), "worldName", "Enemy");
        Py.setItem(enemy.get("userInfo"), "titanName", "Titan");
        SaveEngine.savesProvider = () -> Py.list(Py.dict("user_object", enemy));
    }

    @AfterEach
    void reset() {
        Clock.setFixed(null);
        SaveEngine.savesProvider = null;
    }

    private static long now() { return (long) Immunity.now(); }

    private static void hoursLater(long hours) { Clock.setFixed(Clock.now().plusHours(hours)); }

    private PyList contributors() { return (PyList) get(userObject(), "pvp", "immunity", "hIDs"); }

    private void openQuests(Object... names) {
        PyList quests = new PyList();
        for (Object n : names) quests.add(openQuest(n));
        session.put("quests", quests);
    }

    @Test
    void embassyComesEvenWithTooManyOpenQuests() {
        PyList stuck = new PyList();
        for (Object q : (PyList) get(QuestSettings.questSettings, "quests", "quest"))
            if (stuck.size() < 25 && ((String) Py.get(q, "_name")).startsWith("QT0")) stuck.add(Py.get(q, "_name"));
        openQuests(stuck.toArray());
        PyList newQuests = new PyList();
        QuestEngine.activateUnlockedQuests(newQuests, Py.dict("newPVE", 0L));
        QuestEngine.mergeQuestProgress(newQuests, session.get("quests"), "session quest");
        QuestEngine.activateUnlockedQuests(new PyList(), Py.dict("newPVE", 0L)); // the next page load
        assertEquals(2, newQuests.size());
        assertPyEquals(Boolean.TRUE, quests().get("Q1093"));
        assertPyEquals(Boolean.FALSE, quests().get("Q1095"));
        assertPyEquals(1L, items().get("IMM"));
    }

    @Test
    void embassyNeedsLevel7() {
        player().put("level", 6L);
        PyList newQuests = new PyList();
        QuestEngine.activateUnlockedQuests(newQuests, Py.dict("newPVE", 0L));
        for (Object q : newQuests) assertNotEquals("Q1093", Py.get(q, "name"));
    }

    @Test
    void embassyQuestsLeaveAllOtherQuestsAlone() {
        openQuests("Q1095", "QT628", "QW228", "Q0763", "Q7070", "Q0212", "Q0695");
        PyList before = (PyList) Py.deepCopy(session.get("quests"));
        items().put("IMM", 1L);
        action("place", 0, "PVPImmunityBldg", "60,60,0", Py.dict("isGift", true, "referenceItem", null));
        assertPyEquals(Boolean.TRUE, quests().get("Q1095"));
        assertPyEquals(Boolean.FALSE, quests().get("Q0810"));
        Server.immunityStartResponse();
        assertPyEquals(Boolean.TRUE, quests().get("Q0810"));
        for (int i = 1; i < before.size(); i++) assertTrue(Py.contains(session.get("quests"), before.get(i)), Py.repr(before.get(i)));
    }

    @Test
    void startGives18HoursAndGivesUpOccupiedIslands() {
        PyDict invaders = (PyDict) get(enemy, "pvp", "invaders");
        invaders.put("u" + ZID, Py.dict("status", Immunity.STATUS_OCCUPIED));
        Server.immunityStartResponse();
        assertEquals(now() + 18 * HOUR, Immunity.immunityEnd(userObject()));
        assertFalse(invaders.containsKey("u" + ZID));
        Server.immunityStartResponse(); // a second start changes nothing
        assertEquals(1, contributors().size());
    }

    @Test
    void extendingCosts3EmpirePointsAndAdds18Hours() {
        Server.immunityExtendResponse(); // not immune yet
        assertPyEquals(10L, player().get("cash"));
        Server.immunityStartResponse();
        for (int i = 0; i < 5; i++) Server.immunityExtendResponse(); // enough Empire Points for three
        assertPyEquals(1L, player().get("cash"));
        assertEquals(now() + 4 * 18 * HOUR, Immunity.immunityEnd(userObject()));
        player().put("cash", 100L);
        for (int i = 0; i < 9; i++) Server.immunityExtendResponse();
        assertEquals(Immunity.CONTRIBUTORS, contributors().size());
        assertPyEquals(91L, player().get("cash"));
    }

    @Test
    void immunityRunsOut() {
        Server.immunityStartResponse();
        Server.immunityExtendResponse();
        long end = Immunity.immunityEnd(userObject());
        hoursLater(20); // the page is loaded after the first 18 hours
        Immunity.updateImmunity(userObject());
        assertEquals(end, Immunity.immunityEnd(userObject()));
        assertPyEquals(end, get(userObject(), "pvp", "immunity", "expTS"));
        assertPyEquals(Py.list("-1"), contributors());
        hoursLater(16);
        Immunity.updateImmunity(userObject());
        assertPyEquals(new PyList(), get(userObject(), "pvp", "immunity"));
        assertEquals(0, Immunity.immunityEnd(userObject()));
    }

    @Test
    void immunePlayerCannotBeInvaded() {
        Immunity.startImmunity(enemy);
        PyList params = Py.list(ENEMY, 5L, 5L);
        assertPyEquals(106L, Py.get(Server.occupationPlaceResponse(params), "data"));
        PyDict invaders = (PyDict) get(enemy, "pvp", "invaders");
        assertEquals(1, invaders.size());
        hoursLater(19);
        assertPyEquals(new PyList(), Py.get(Server.occupationPlaceResponse(params), "data"));
        assertTrue(invaders.containsKey("u" + ZID));
    }

    private PyDict visit(long mode) { return (PyDict) Py.get(Server.loadWorldResponse(Py.list(Py.str(ENEMY), null, mode)), "data"); }

    @Test
    void visitorsSeeTheImmunity() {
        assertPyEquals(Py.dict("expTS", null), visit(0).get("pvpImmunity"));
        Immunity.startImmunity(enemy);
        assertPyEquals(Py.dict("expTS", now() + 18 * HOUR), visit(0).get("pvpImmunity"));
    }

    @Test
    void attackingEndsTheOwnImmunityAndStartsACooldown() {
        Server.immunityStartResponse();
        assertFalse(visit(0).containsKey("pvpImmunityCooldown")); // a friendly visit
        assertNotEquals(0, Immunity.immunityEnd(userObject()));
        assertPyEquals(now() + 6 * HOUR, visit(Immunity.VISIT_MODE_ATTACK).get("pvpImmunityCooldown"));
        assertEquals(0, Immunity.immunityEnd(userObject()));
        Server.immunityStartResponse();
        assertEquals(0, Immunity.immunityEnd(userObject())); // not during the cooldown
        hoursLater(6);
        Server.immunityStartResponse();
        assertNotEquals(0, Immunity.immunityEnd(userObject()));
        hoursLater(19);
        assertFalse(visit(Immunity.VISIT_MODE_ATTACK).containsKey("pvpImmunityCooldown"));
    }

    @Test
    void embassyOfAPageLoadIsNotGivenTwice() {
        // the client adds the reward of every completed quest it is told about, and the save it gets has it already
        session.put("save_version", Server.version);
        session.put("original_save_version", Server.version);
        SaveEngine.savesProvider = null;
        Object answer = Server.userResponse();
        assertPyEquals(1L, get(answer, "data", "userInfo", "player", "inventory", "items", "IMM"));
        boolean placeIt = false;
        for (Object q : (PyList) get(answer, "metadata", "QuestComponent")) {
            assertNotEquals("Q1093", Py.get(q, "name"));
            if (Py.eq(Py.get(q, "name"), "Q1095")) placeIt = true;
            if (Py.truthy(Py.get(q, "complete")))
                assertNotEquals("false", Py.get(QuestEngine.lookupQuest(Py.get(q, "name")), "_visible", null));
        }
        assertTrue(placeIt);
        assertTrue(Py.contains(get(answer, "data", "completedQuests"), "Q1093"));
    }

    @Test
    void neighborListShowsTheImmunity() {
        PyDict save = (PyDict) Py.deepCopy(session);
        save.put("user_object", enemy);
        save.put("save_version", Server.version);
        PyList before = (PyList) Server.getSessionsInfo(Py.list(save));
        assertEquals(1, before.size());
        assertPyEquals(Boolean.FALSE, get(before, 0, "PVPIsImmune"));
        assertNull(get(before, 0, "pvpImmunityTimestamp"));
        Immunity.startImmunity(enemy);
        Object after = Py.getItem(Server.getSessionsInfo(Py.list(save)), 0);
        assertPyEquals(Boolean.TRUE, Py.get(after, "PVPIsImmune"));
        assertPyEquals(now() + 18 * HOUR, Py.get(after, "pvpImmunityTimestamp"));
    }
}
