package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.util.List;
import java.util.Map;

import static com.rte.server.game.SettingsUtil.*;

/**
 * Port of state_machine.py. All print() debug output of the Python module is dropped
 * (including the reward/cost log strings, which are side-effect free).
 */
public final class StateMachine {
    private StateMachine() {}

    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem) {
        return clickNextState(doClick, id, meta, step, referenceItem, Boolean.FALSE, Boolean.FALSE, null, Boolean.FALSE, null, Boolean.TRUE);
    }
    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem, Object speedUp) {
        return clickNextState(doClick, id, meta, step, referenceItem, speedUp, Boolean.FALSE, null, Boolean.FALSE, null, Boolean.TRUE);
    }
    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem, Object speedUp, Object tending) {
        return clickNextState(doClick, id, meta, step, referenceItem, speedUp, tending, null, Boolean.FALSE, null, Boolean.TRUE);
    }
    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem, Object speedUp, Object tending, Object save) {
        return clickNextState(doClick, id, meta, step, referenceItem, speedUp, tending, save, Boolean.FALSE, null, Boolean.TRUE);
    }
    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem, Object speedUp, Object tending, Object save, Object playbackTend) {
        return clickNextState(doClick, id, meta, step, referenceItem, speedUp, tending, save, playbackTend, null, Boolean.TRUE);
    }
    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem, Object speedUp, Object tending, Object save, Object playbackTend, Object tendType) {
        return clickNextState(doClick, id, meta, step, referenceItem, speedUp, tending, save, playbackTend, tendType, Boolean.TRUE);
    }

    // py: state_machine.py:13 click_next_state
    public static Object clickNextState(Object doClick, Object id, Object meta, Object step, Object referenceItem,
                                        Object speedUp, Object tending, Object save, Object playbackTend,
                                        Object tendType, Object cancel) {
        boolean tendingB = Py.truthy(tending);
        boolean speedUpB = Py.truthy(speedUp);
        Object curObject = !tendingB ? SaveEngine.lookupObject(id) : SaveEngine.lookupObjectSave(save, id);
        boolean tend = tendingB || Py.truthy(playbackTend);

        Object gameItem = GameSettings.lookupItemByName(Py.get(curObject, "itemName"));

        double timestamp = Clock.toTimestamp(Clock.now());
        if (Py.contains(gameItem, "stateMachineValues")) {
            Object smv = Py.get(gameItem, "stateMachineValues");
            Object refItem = GameSettings.lookupReferenceItem(curObject);
            Object stateMachine = GameSettings.lookupStateMachine(Py.get(smv, "-stateMachineName"),
                    Py.get(smv, "define", new PyList()),
                    Py.get(Py.get(Py.truthy(refItem) ? refItem : new PyDict(), "referenceValues", new PyDict()), "define", null));

            Object state = lookupState(stateMachine, Py.get(curObject, "state", 0L), curObject, Boolean.TRUE);

            while (Py.contains(state, "-autoNext") && !Py.eq(Py.get(state, "-stateName"), Py.get(state, "-autoNext"))) {
                Object duration = parseDuration(Py.get(state, "-duration", "0"));
                Object lastUpdated = Py.get(curObject, "lastUpdated", 0L);
                if (Py.le(Py.add(Py.truediv(lastUpdated, 1000L), duration), timestamp) || speedUpB || tend) {
                    if (Py.gt(Py.add(Py.truediv(Py.get(curObject, "lastUpdated", 0L), 1000L), duration), timestamp)) {
                        speedUpB = false;   // consumes speed up
                        tend = false;
                    }
                    Object nextStateId = Py.get(state, "-autoNext");
                    Object previousState = state;
                    state = lookupState(stateMachine, nextStateId, curObject, Boolean.TRUE);
                    checkState(stateMachine, state, curObject, tending);
                    if (!tendingB) {
                        doStateRewards(state, Py.get(curObject, "referenceItem", null), meta, playbackTend);
                    }
                    if (!Py.contains(curObject, "lastUpdated")) Py.setItem(curObject, "lastUpdated", 0L);
                    Py.setItem(curObject, "lastUpdated", Py.add(Py.get(curObject, "lastUpdated"), Py.mul(duration, 1000L)));
                    Py.setItem(curObject, "state", nextStateId);
                    if (!tendingB) {
                        QuestEngine.handleWorldStateChange(meta, state, stateMachine, gameItem, step, previousState,
                                Py.get(curObject, "referenceItem", null), Py.get(curObject, "referenceItem", null));
                    }
                } else {
                    break;   // state has autoNext, but not enough time was passed
                }
            }

            if (Py.truthy(doClick) || tend) {
                Object nextStateId;
                try {
                    nextStateId = !Py.truthy(cancel) ? Py.get(state, "-clickNext") : Py.get(state, "-cancelNext");
                } catch (PyException e) {
                    nextStateId = Py.get(state, "-clickNext");
                }
                if (!Py.eq(referenceItem, Py.get(curObject, "referenceItem", null))) {
                    Object ref = Py.truthy(referenceItem) ? GameSettings.lookupItemByCode(splitAt(referenceItem, ':', 0)) : new PyDict();
                    stateMachine = GameSettings.lookupStateMachine(Py.get(smv, "-stateMachineName"),
                            Py.get(smv, "define", new PyList()),
                            Py.get(Py.get(ref, "referenceValues", new PyDict()), "define", null));
                }
                Object nextClickState = lookupState(stateMachine, nextStateId, curObject, Boolean.TRUE);
                checkState(stateMachine, nextClickState, curObject, tending);
                if (!tendingB && !Py.truthy(cancel)) {
                    if (Py.contains(state, "-storeLevel")) storePlayerLevel(curObject);
                    boolean upgrading = Py.eq(Py.get(nextClickState, "-warehouseUpgrade", null), "1") && Depots.isDepot(curObject);
                    if (upgrading ? Depots.upgradeDepot(curObject, referenceItem) : Depots.giveDepotBonus(state))
                        QuestEngine.handleQuestProgress(meta, QuestEngine.progressUpgradedDepots());
                }
                if (!tendingB) {
                    doStateRewards(nextClickState, Py.get(curObject, "referenceItem", null), meta, playbackTend);
                    QuestEngine.handleWorldStateChange(meta, nextClickState, stateMachine, gameItem, step, state,
                            referenceItem, Py.get(curObject, "referenceItem", null));
                } else {
                    if ("mine".equals(tendType)) {
                        PyList standardResources = Py.list("coins", "oil", "wood", "aluminum", "copper", "gold", "iron", "uranium");
                        Object prt = Py.get(Py.get(Py.get(Py.get(save, "user_object"), "userInfo"), "player"), "playerResourceType");
                        tendType = "mine" + Py.str(Py.get(standardResources, prt));
                    } else if ("harvest".equals(tendType)) {
                        String t = "harvest";
                        if (Py.contains(smv, "-referenceType")) t += "_" + Py.get(smv, "-referenceType");
                        if (Py.contains(smv, "-referenceSubtype")) t += "_" + Py.get(smv, "-referenceSubtype");
                        tendType = t;
                    } else if ("clear".equals(tendType)) {
                        tendType = "clear" + Py.get(gameItem, "-subtype");
                    }
                    Object reward = GameSettings.lookupVisitorReward(tendType);
                    doStateRewards(reward, Py.get(curObject, "referenceItem", null), meta);
                }

                while (Py.contains(nextClickState, "-autoNext") && !Py.eq(nextStateId, Py.get(nextClickState, "-autoNext"))
                        && isZeroDuration(Py.get(nextClickState, "-duration", "0"))) {
                    nextStateId = Py.get(nextClickState, "-autoNext");
                    Object previousState = nextClickState;
                    nextClickState = lookupState(stateMachine, nextStateId, curObject, Boolean.TRUE);
                    checkState(stateMachine, nextClickState, curObject, tending);
                    if (!tendingB) {
                        doStateRewards(nextClickState, referenceItem, meta, playbackTend);
                        QuestEngine.handleWorldStateChange(meta, nextClickState, stateMachine, gameItem, step, previousState,
                                referenceItem, referenceItem);
                    }
                }

                Py.setItem(curObject, "state", nextStateId);
                Py.setItem(curObject, "lastUpdated", timestamp * 1000);
            } else {
                // state has no clicknext, click does nothing / not clicking, only autonexts
                Py.setItem(curObject, "lastUpdated", timestamp * 1000);
            }
        } else {
            // object has no statemachine, click does nothing
            Py.setItem(curObject, "lastUpdated", timestamp * 1000);
            if (!tendingB) {
                QuestEngine.handleWorldStateChange(meta, new PyDict(), null, gameItem, step, new PyDict(), referenceItem, referenceItem);
            }
        }
        return null;
    }

    // py: state_machine.py store_player_level
    /** The Titan Lab's activation costs depend on the level the player had when the lab was finished. The client reads it
     *  from the object's data and hangs on a dark screen without it. */
    private static void storePlayerLevel(Object worldObject) {
        Object old = Py.get(worldObject, "data", null);
        PyDict data = Py.truthy(old) ? new PyDict((Map<?, ?>) old) : new PyDict();
        if (!data.containsKey("playerLevel"))
            data.put("playerLevel", Py.get(Py.get(Py.get(Py.get(Ctx.session(), "user_object"), "userInfo"), "player"), "level"));
        Py.setItem(worldObject, "data", data);
    }

    // py: state_machine.py store_missing_titan_lab_levels
    /** For saves with a Titan Lab that was finished (state 12 and up) before the level was stored. */
    public static void storeMissingTitanLabLevels() {
        Object world = Py.get(Py.get(Py.get(Ctx.session(), "user_object"), "userInfo"), "world");
        for (Object o : (List<?>) Py.get(world, "objects")) {
            if (!Py.eq(Py.get(o, "itemName"), "MechLab")) continue;
            Object state = Py.get(o, "state", null);
            if (Py.truthy(state) && Py.asLong(state) >= 12) storePlayerLevel(o);
        }
    }

    /** Error behaviour of one `if int(x.split('|')[0]) != 0` + `int(x)` log element. */
    private static void logIncrement(Object increment) {
        String head = splitAt(increment, '|', 0);
        if (Py.asLong(head) != 0) Py.asLong(increment);
    }

    private static boolean isZeroDuration(Object d) { return "0".equals(d) || "0s".equals(d); }

    // py: state_machine.py:109 lookup_state
    public static Object lookupState(Object stateMachine, Object i, Object curObject, Object checkState) {
        String si = Py.str(i);
        Object found = null;
        int n = 0;
        for (Object e : iter(Py.get(stateMachine, "state"))) {
            if (Py.eq(Py.get(e, "-stateName"), si)) { if (n++ == 0) found = e; }
        }
        if (n != 1) throw unpackError(n);
        Object state = found;
        if (Py.truthy(checkState) && Py.contains(curObject, "check_state") && Py.contains(Py.get(curObject, "check_state"), si)) {
            state = Py.get(Py.get(curObject, "check_state"), si);
        }
        return state;
    }

    // py: state_machine.py:118 check_state
    public static Object checkState(Object stateMachine, Object state, Object curObject, Object tending) {
        if (Py.contains(state, "-checkState")) {
            Object checkState = lookupState(stateMachine, Py.get(state, "-checkState"), curObject, Boolean.FALSE);
            if (!Py.contains(curObject, "check_state")) Py.setItem(curObject, "check_state", new PyDict());
            Py.setItem(Py.get(curObject, "check_state"), Py.get(state, "-checkState"), checkState);
            if (Py.contains(checkState, "-xp") && !Py.truthy(tending)) QuestEngine.rollRewardRandomFloat();   // prison xp
            if (Py.contains(checkState, "-dooberType") && !Py.truthy(tending)) QuestEngine.rollRewardRandomFloat();   // platinum pipes
        }
        return null;
    }

    // py: state_machine.py:131 parse_duration  (returns Long 86400 for 'rand:1d,4d', else Double)
    public static Object parseDuration(Object duration) {
        if (Py.eq(duration, "rand:1d,4d")) return 86400L;
        if (Py.contains(duration, "ms")) return Py.asDouble(cut((String) duration, 2)) / 1000;
        else if (Py.contains(duration, "s")) return Py.asDouble(cut((String) duration, 1));
        else if (Py.contains(duration, "m")) return Py.asDouble(cut((String) duration, 1)) * 60;
        else if (Py.contains(duration, "h")) return Py.asDouble(cut((String) duration, 1)) * 3600;
        else if (Py.contains(duration, "d")) return Py.asDouble(cut((String) duration, 1)) * 86400;
        else return Py.asDouble(duration);
    }

    private static String cut(String s, int n) { return s.substring(0, Math.max(0, s.length() - n)); }

    // py: state_machine.py:149 do_state_rewards
    public static Object doStateRewards(Object state, Object referenceItem, Object meta) {
        return doStateRewards(state, referenceItem, meta, Boolean.FALSE);
    }

    // py: state_machine.py:149 do_state_rewards
    public static Object doStateRewards(Object state, Object referenceItem, Object meta, Object playbackTend) {
        Object session = Ctx.session();
        Object player = Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "player");
        inc(player, "xp", intGet(state, "-xp", 0L));
        long energy = intGet(state, "-energy", 0L);
        if (Py.truthy(playbackTend)) energy = Math.max(energy, 0);
        inc(player, "energy", energy);
        inc(player, "cash", intGet(state, "-cash", 0L));
        inc(player, "socialXpGood", intGet(state, "-socialXpGood", 0L));
        inc(player, "socialXpBad", intGet(state, "-socialXpBad", 0L));

        Object elementZ = Py.get(state, "-elementZ", 0L);
        if (!Py.str(elementZ).equals("0")) {
            Object items = Py.get(Py.get(player, "inventory"), "items");
            if (!Py.contains(items, elementZ)) Py.setItem(items, elementZ, 1L);
            else Py.setItem(items, elementZ, Py.add(Py.get(items, elementZ), 1L));
        }

        Object world = Py.get(Py.get(session, "user_object"), "userInfo");
        world = Py.get(world, "world");
        Object resources = Py.get(world, "resources");
        inc(resources, "coins", intGet(state, "-coins", 0L));
        inc(resources, "energy", energy);
        inc(resources, "oil", pipeInt(state, "-oil"));
        inc(resources, "wood", pipeInt(state, "-wood"));

        Object resourceOrder = Py.get(world, "resourceOrder");
        inc(resources, Py.getItem(resourceOrder, 0), pipeInt(state, "-rare"));
        inc(resources, Py.getItem(resourceOrder, 0), pipeInt(state, "-nrare0"));
        inc(resources, Py.getItem(resourceOrder, 1), pipeInt(state, "-nrare1"));
        inc(resources, Py.getItem(resourceOrder, 2), pipeInt(state, "-nrare2"));
        inc(resources, Py.getItem(resourceOrder, 3), pipeInt(state, "-nrare3"));
        inc(resources, Py.getItem(resourceOrder, 4), pipeInt(state, "-nrare4"));
        inc(resources, "aluminum", pipeInt(state, "-aluminum"));
        inc(resources, "copper", pipeInt(state, "-copper"));
        inc(resources, "gold", pipeInt(state, "-gold"));
        inc(resources, "iron", pipeInt(state, "-iron"));
        inc(resources, "uranium", pipeInt(state, "-uranium"));

        Object itemInventory = Py.get(Py.get(player, "inventory"), "items");
        if (intGet(state, "-buildable", "0") != 0) {
            if (Py.truthy(referenceItem)) {
                Py.setItem(itemInventory, referenceItem, Py.add(Py.get(itemInventory, referenceItem, 0L), 1L));
            }
        }

        Object research = Py.get(world, "research");
        if (intGet(state, "-upgrade", "0") != 0) {
            if (Py.truthy(referenceItem)) {
                String code = splitAt(referenceItem, ':', 0);
                Object cat = splitAt(referenceItem, ':', 1);
                if (!Py.contains(Py.get(research, cat, new PyList()), code)) {
                    Py.setItem(research, splitAt(referenceItem, ':', 1),
                            Py.add(Py.get(research, splitAt(referenceItem, ':', 1), new PyList()), Py.list(code)));
                    QuestEngine.handleQuestProgress(meta, QuestEngine.progressUpgradesCount());
                }
            }
        }

        PyList levels = new PyList();
        Object playerLevel = Py.get(player, "level");
        Object playerXp = Py.get(player, "xp");
        for (Object[] row : levelTable()) {
            Object level = row[0];
            Object num = row[1] != null ? row[1] : Py.asLong(Py.get(level, "-num"));
            if (Py.gt(num, playerLevel)) {
                Object req = row[2] != null ? row[2] : Py.asLong(Py.get(level, "-requiredXP"));
                if (Py.le(req, playerXp)) levels.add(level);
            }
        }
        long levelCash = 0;
        for (Object level : levels) {
            Object energyCap = 46L;
            Object caps = Py.get(Py.get(Py.get(GameSettings.gameSettings, "settings"), "energycaps"), "energycap");
            for (Object e : iter(caps)) {
                if (Py.eq(Py.get(e, "-level"), Py.get(level, "-num"))) { energyCap = Py.get(e, "-cap"); break; }
            }
            Py.setItem(player, "level", Py.asLong(Py.get(level, "-num")));
            Py.setItem(player, "energy", Py.asLong(energyCap));
            Py.setItem(player, "energyMax", Py.asLong(energyCap));
            if (Py.contains(level, "reward") && Py.eq(Py.get(Py.get(level, "reward"), "-type"), "cash")) {
                long c = Py.asLong(Py.get(Py.get(level, "reward"), "-count"));
                inc(player, "cash", c);
                levelCash += c;
            }
            SaveEngine.createBackup("Level " + Py.get(level, "-num"));
        }

        // py: log_rewards = ", ".join([...]) -- only the log text is dropped; its error behaviour is kept
        // (int(increment) raises ValueError for values like "3|2", sum() of the inventory may raise TypeError).
        Object invSum = 0L;
        for (Object v : iter(itemInventory instanceof Map ? new PyList(((Map<?, ?>) itemInventory).values()) : itemInventory)) invSum = Py.add(invSum, v);
        String[] logKeys = {"-xp", null, "-coins", "-oil", "-wood", "-cash", null, null, "-socialXpGood", "-socialXpBad",
                "-buildable", "-rare", "-nrare0", "-nrare1", "-nrare2", "-nrare3", "-nrare4",
                "-aluminum", "-copper", "-gold", "-iron", "-uranium"};
        for (String lk : logKeys) logIncrement(lk == null ? "0" : Py.get(state, lk, "0"));
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressResourceAddedCount(state, "-"));
        if (!levels.isEmpty()) {
            PyList newQuests = new PyList();
            if (!Py.contains(meta, "QuestComponent")) Py.setItem(meta, "QuestComponent", new PyList());
            QuestEngine.activateUnlockedQuests(newQuests, meta);
            QuestEngine.mergeQuestProgress(newQuests, Py.get(meta, "QuestComponent"), "output quest");
            QuestEngine.mergeQuestProgress(newQuests, Py.get(session, "quests"), "session quest");
        }
        return null;
    }

    private static Object levelTableFor;
    private static List<Object[]> levelTable;

    /** Rows {level dict, int(-num) or null, int(-requiredXP) or null (null = unparsable: re-parse to raise like Python)}. */
    private static synchronized List<Object[]> levelTable() {
        Object gs = GameSettings.gameSettings;
        if (levelTable == null || levelTableFor != gs) {
            List<Object[]> t = new java.util.ArrayList<>();
            for (Object level : iter(Py.get(Py.get(Py.get(gs, "settings"), "levels"), "level"))) {
                Object num = null, req = null;
                try { num = Py.asLong(Py.get(level, "-num")); } catch (PyException e) { /* re-raised lazily */ }
                try { req = Py.asLong(Py.get(level, "-requiredXP")); } catch (PyException e) { /* re-raised lazily */ }
                t.add(new Object[]{level, num, req});
            }
            levelTable = t;
            levelTableFor = gs;
        }
        return levelTable;
    }

    // py: state_machine.py:262 do_costs
    public static Object doCosts(Object costs) {
        Object session = Ctx.session();
        Object player = Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "player");
        dec(player, "xp", intGet(costs, "-xp", 0L));
        dec(player, "energy", intGet(costs, "-energy", 0L));
        dec(player, "cash", intGet(costs, "-cash", 0L));
        dec(player, "socialXpGood", intGet(costs, "-socialXpGood", 0L));
        dec(player, "socialXpBad", intGet(costs, "-socialXpBad", 0L));

        Object world = Py.get(Py.get(Py.get(session, "user_object"), "userInfo"), "world");
        Object resources = Py.get(world, "resources");
        dec(resources, "coins", intGet(costs, "-coins", 0L));
        dec(resources, "energy", intGet(costs, "-energy", 0L));
        dec(resources, "oil", pipeInt(costs, "-oil"));
        dec(resources, "wood", pipeInt(costs, "-wood"));

        Object resourceOrder = Py.get(world, "resourceOrder");
        dec(resources, Py.getItem(resourceOrder, 0), pipeInt(costs, "-rare"));
        dec(resources, Py.getItem(resourceOrder, 0), pipeInt(costs, "-nrare0"));
        dec(resources, Py.getItem(resourceOrder, 1), pipeInt(costs, "-nrare1"));
        dec(resources, Py.getItem(resourceOrder, 2), pipeInt(costs, "-nrare2"));
        dec(resources, Py.getItem(resourceOrder, 3), pipeInt(costs, "-nrare3"));
        dec(resources, Py.getItem(resourceOrder, 4), pipeInt(costs, "-nrare4"));
        // py: log_costs -- text dropped, error behaviour kept (int("3|2") raises ValueError)
        for (String lk : new String[]{"-xp", "-energy", "-coins", "-oil", "-wood", "-cash", "-socialXpGood", "-socialXpBad",
                "-rare", "-nrare0", "-nrare1", "-nrare2", "-nrare3", "-nrare4"})
            logIncrement(Py.get(costs, lk, "0"));
        return null;
    }
}
