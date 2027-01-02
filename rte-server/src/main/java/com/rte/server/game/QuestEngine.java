package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Port of quest_engine.py. Python callables ("progress_*" lambdas) are {@link PyFn} values taking
 * (task, progress, i, extra, quest_name, ...) positionally. Debug prints are dropped.
 */
public final class QuestEngine {
    private QuestEngine() {}

    // ------------------------------------------------------------------ helpers
    private static PyDict session() { return Ctx.session(); }

    private static Object userObject() { return Py.get(session(), "user_object"); }
    private static Object userInfo() { return Py.get(userObject(), "userInfo"); }
    private static Object playerObj() { return Py.get(userInfo(), "player"); }
    private static Object worldObj() { return Py.get(userInfo(), "world"); }
    private static Object inventoryItems() { return Py.get(Py.get(playerObj(), "inventory"), "items"); }

    private static Object a(Object[] args, int i) {
        if (args == null || i >= args.length)
            throw PyException.typeError("<lambda>() missing required positional argument");
        return args[i];
    }

    private static Object[] rest(Object[] args, int from) {
        if (args.length <= from) return new Object[0];
        Object[] r = new Object[args.length - from];
        System.arraycopy(args, from, r, 0, r.length);
        return r;
    }

    private static void need(Object[] args, int n) {
        if (args.length < n) throw PyException.typeError("missing required positional arguments");
    }

    private static boolean t(Object o) { return Py.truthy(o); }
    private static boolean eq(Object x, Object y) { return Py.eq(x, y); }
    private static Object g(Object d, Object k) { return Py.get(d, k); }
    private static Object g(Object d, Object k, Object dflt) { return Py.get(d, k, dflt); }
    private static long toInt(Object o) { return Py.asLong(o); }
    private static boolean has(Object d, Object k) { return Py.contains(d, k); }
    private static boolean ltInt(Object progress, Object total) { return Py.lt(progress, (Object) toInt(total)); }

    private static String S(Object o) {
        if (o instanceof String) return (String) o;
        throw new PyException("AttributeError", "'" + Py.typeName(o) + "' object has no attribute 'split'");
    }

    private static String[] split(Object s, String sep) {
        return S(s).split(Pattern.quote(sep), -1);
    }

    private static boolean inArr(String[] arr, Object x) {
        for (String a : arr) if (eq(a, x)) return true;
        return false;
    }

    private static boolean inList(Object v, String... xs) {
        for (String x : xs) if (eq(v, x)) return true;
        return false;
    }

    private static boolean strContains(String hay, Object needle) {
        if (!(needle instanceof String)) throw PyException.typeError("'in <string>' requires string as left operand");
        return hay.contains((String) needle);
    }

    private static Object pyMin(Object x, Object y) { return Py.lt(y, x) ? y : x; }

    private static PyList newList() { return new PyList(); }

    // py: quest_engine.py:12 merge_quest_progress
    public static Object mergeQuestProgress(Object qc, Object outputList, Object label) {
        if (t(qc)) {
            @SuppressWarnings("unchecked")
            List<Object> out = (List<Object>) outputList;
            List<Object> qcl = (List<Object>) qc;
            List<Object> names = new ArrayList<>();
            for (Object q : qcl) names.add(g(q, "name"));
            PyList merged = new PyList();
            merged.addAll(qcl);
            for (Object e : out) {
                if (!Py.contains(names, g(e, "name"))) merged.add(e);
            }
            out.clear();
            out.addAll(merged);
        }
        return null;
    }

    // py: quest_engine.py:20 lookup_quest
    public static Object lookupQuest(Object name) {
        List<?> all = (List<?>) g(g(QuestSettings.questSettings, "quests"), "quest");
        List<Object> quests = new ArrayList<>();
        for (Object r : all) if (eq(g(r, "_name"), name)) quests.add(r);
        return quests.size() == 1 ? quests.get(0) : null;
    }

    // py: quest_engine.py:25 new_quest
    public static Object newQuest(Object quest) {
        List<?> tasks = (List<?>) getTasks(quest);
        PyList progress = new PyList();
        PyList completes = new PyList();
        for (Object e : tasks) {
            List<?> r = (List<?>) prepopulateTask(e);
            progress.add(r.get(0));
            completes.add(r.get(1));
        }
        if (tasks.isEmpty()) throw PyException.valueError("not enough values to unpack (expected 2, got 0)");
        boolean all = true;
        for (Object c : completes) if (!t(c)) { all = false; break; }
        long ct = 0;
        for (int k = completes.size() - 1; k >= 0; k--) ct = (ct << 1) | (t(completes.get(k)) ? 1 : 0);
        return Py.dict("name", g(quest, "_name"), "complete", all, "expired", false, "progress", progress,
                "completedTasks", ct);
    }

    // py: quest_engine.py:31 progress_quest_task
    public static Object progressQuestTask(Object name, Object index) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), i = a(args, 2), extra = a(args, 3), questName = a(args, 4);
            return eq(questName, name) && eq(i, index)
                    && t(progressTotalAmount(g(task, "_total"), g(task, "_total"), extra, progress));
        };
    }

    // py: quest_engine.py:38 progress_quest
    public static Object progressQuest(Object name) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3), questName = a(args, 4);
            a(args, 2);
            return eq(questName, name)
                    && t(progressTotalAmount(g(task, "_total"), g(task, "_total"), extra, progress));
        };
    }

    // py: quest_engine.py:44 progress_feed
    public static Object progressFeed(Object feedName) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2); a(args, 4);
            return eq(g(task, "_action"), "feedReceived") && eq(g(task, "_feed"), feedName)
                    && t(progressTotalAmount(g(task, "_total"), g(task, "_total"), extra, progress));
        };
    }

    private static Object upgradeTotal(Object unit) {
        Object research = g(worldObj(), "research");
        long total = 0;
        for (java.util.Map.Entry<?, ?> en : new ArrayList<>(((java.util.Map<?, ?>) research).entrySet())) {
            Object k = en.getKey(), v = en.getValue();
            if (has(unit, "_item")) {
                if (eq(k, g(unit, "_item"))) total += Py.len(v);
            } else if (has(unit, "_unitClass")) {
                Object item = GameSettings.lookupItemByCode(k);
                if (eq(g(item, "-unitClass"), g(unit, "_unitClass"))) total += Py.len(v);
            } else if (has(unit, "_subtype")) {
                Object item = GameSettings.lookupItemByCode(k);
                if (eq(g(item, "-subtype"), g(unit, "_subtype"))) total += Py.len(v);
            }
        }
        return total;
    }

    private static Object tuple2(Object x, Object y) { return Py.tuple(x, y); }

    // py: quest_engine.py:51 prepopulate_task
    public static Object prepopulateTask(Object task) {
        Object action = g(task, "_action");
        if (eq(action, "countPlaced") && has(task, "_item")) {
            Object item = GameSettings.lookupItemByCode(g(task, "_item"));
            Object stateMachine;
            if (has(item, "stateMachineValues")) {
                Object smv = g(item, "stateMachineValues");
                stateMachine = GameSettings.lookupStateMachine(g(smv, "-stateMachineName"), g(smv, "define", new PyList()));
            } else {
                stateMachine = null;
            }
            List<?> objects = (List<?>) SaveEngine.lookupObjectsByItemName(g(item, "-name"));
            long built = 0;
            for (Object e : objects) {
                long need = t(stateMachine) ? toInt(g(stateMachine, "-builtState")) : 0;
                if (toInt(g(e, "state", 0L)) >= need) built++;
            }
            long total = toInt(g(task, "_total"));
            return tuple2(Math.min(built, total), built >= total);
        } else if (eq(action, "countPlaced") && has(task, "_unitClass")) {
            List<?> items = (List<?>) GameSettings.lookupItemsByUnitClass(g(task, "_unitClass"));
            long placed = 0;
            for (Object item : items) {
                placed += Py.len(SaveEngine.lookupObjectsByItemName(g(item, "-name")));
            }
            long total = toInt(g(task, "_total"));
            return tuple2(Math.min(placed, total), placed >= total);
        } else if (eq(action, "countPlacements")) {
            Object item = GameSettings.lookupItemByCode(g(task, "_item", g(task, "_code", null)));
            long placed = Py.len(SaveEngine.lookupObjectsByItemName(g(item, "-name")));
            long total = toInt(g(task, "_total"));
            return tuple2(Math.min(placed, total), placed >= total);
        } else if (eq(action, "inventoryCount")) {
            Object inv = inventoryItems();
            Object cur = g(inv, g(task, "_item"), 0L);
            Object cur2 = g(inv, g(task, "_item"), 0L);
            long total = toInt(g(task, "_total"));
            return tuple2(pyMin(cur, total), Py.ge(cur2, (Object) total));
        } else if (eq(action, "population")) {
            Object pop = g(session(), "population");
            long total = toInt(g(task, "_total"));
            return tuple2(pyMin(pop, total), Py.ge(pop, (Object) total));
        } else if (eq(action, "neighborsAdded")) {
            if (eq(g(task, "_desc"), "quest_1140_task_01")) {
                return tuple2(0L, false);
            } else {
                long count = 0;
                for (Object ally : ((java.util.Map<?, ?>) GameSettings.allies).values())
                    if (t(g(ally, "friend", null)) && t(g(ally, "neighbor", null))) count++;
                long total = toInt(g(task, "_total"));
                return tuple2(Math.min(count, total), count >= total);
            }
        } else if (eq(action, "countUpgrades")) {
            Object unit = g(task, "unit");
            Object total = upgradeTotal(unit);
            long tt = toInt(g(task, "_total"));
            return tuple2(pyMin(total, tt), Py.ge(total, (Object) tt));
        } else if (eq(action, "autoComplete")) {
            return tuple2(1L, true);
        } else if (eq(action, "countDepotsUpgraded")) {
            long total = upgradedDepotsTotal(task);
            return tuple2(total, total >= toInt(g(task, "_total")));
        } else if (eq(action, "countUnitsPlacedInDepot")) {
            long total = Math.min(Depots.countStoredUnits(g(task, "_item")), toInt(g(task, "_total")));
            return tuple2(total, total >= toInt(g(task, "_total")));
        } else if (eq(action, "countState") && !Depots.depots(g(task, "_item", "")).isEmpty()) { // a depot that was placed before the quest
            return tuple2(toInt(g(task, "_total")), true);
        } else {
            return tuple2(0L, false);
        }
    }

    // py: quest_engine.py:112 handle_world_state_change
    public static Object handleWorldStateChange(Object meta, Object... stateArgs) {
        handleQuestProgress(meta, worldStateChange(stateArgs));
        return null;
    }

    // py: quest_engine.py:116 world_state_change
    public static Object worldStateChange(Object... sa) {
        return (PyFn) args -> {
            need(sa, 7);
            Object[] r5 = rest(sa, 5);
            boolean[] res = new boolean[9];
            res[0] = t(((PyFn) progressFinishBuildingCountPlaced(sa[0], sa[1], sa[2], sa[3], sa[4], r5)).call(args));
            res[1] = t(((PyFn) progressAutoComplete()).call(args));
            res[2] = t(((PyFn) progressPlace(sa[0], sa[1], sa[2], sa[3], rest(sa, 4))).call(args));
            res[3] = t(((PyFn) progressPlaceUnit(sa[0], sa[1], sa[2], sa[3], rest(sa, 4))).call(args));
            res[4] = t(((PyFn) progressBuild(sa[0], sa[1], sa[2], sa[3], sa[4], sa[5], sa[6], rest(sa, 7))).call(args));
            res[5] = t(((PyFn) progressHarvest(sa[0], sa[1], sa[2], sa[3], sa[4], sa[5], sa[6], rest(sa, 7))).call(args));
            res[6] = t(((PyFn) progressState(sa[0], sa[1], sa[2], sa[3], rest(sa, 4))).call(args));
            res[7] = t(((PyFn) progressInventoryCount()).call(args));
            res[8] = t(((PyFn) progressHarvestConsumable(sa[0], sa[1], sa[2], sa[3], sa[4], sa[5], sa[6], rest(sa, 7))).call(args));
            for (boolean b : res) if (b) return true;
            return false;
        };
    }

    // py: quest_engine.py:130 progress_finish_building_count_placed
    public static Object progressFinishBuildingCountPlaced(Object state, Object stateMachine, Object gameItem, Object step, Object previousState, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1);
            a(args, 2);
            return inList(g(task, "_action"), "finishBuilding", "countPlaced")
                    && t(((PyFn) progressMatchFilters(gameItem)).call(args))
                    && ltInt(progress, g(task, "_total"))
                    && eq(g(state, "-stateName"), g(stateMachine, "-builtState"))
                    && Py.lt((Object) toInt(g(previousState, "-stateName")), (Object) toInt(g(state, "-stateName")));
        };
    }

    // py: quest_engine.py:137 progress_match_filters
    public static Object progressMatchFilters(Object gameItem) {
        return allLambda(
                progressParameterImplies("_item", g(gameItem, "-code", "")),
                progressParameterImplies("_type", g(gameItem, "-type", "")),
                progressParameterImplies("_subtype", g(gameItem, "-subtype", "")),
                progressParameterImplies("_unitClass", g(gameItem, "-unitClass", "")),
                progressParameterImplies("_warehouseType", g(gameItem, "-warehouseType", "")),
                progressParameterImplies("_superore", g(gameItem, "-superore", "")),
                progressParameterImplies("_resourceType", g(gameItem, "-resourceType", "")),
                progressParameterImplies("_villain", g(gameItem, "-villain", "")));
    }

    // py: quest_engine.py:150 progress_inventory_count
    public static Object progressInventoryCount() {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            return eq(g(task, "_action"), "inventoryCount")
                    && t(progressInventory(g(task, "_item"), g(task, "_total"), extra, progress))
                    && ltInt(progress, g(task, "_total"));
        };
    }

    // py: quest_engine.py:156 progress_inventory
    public static Object progressInventory(Object item, Object maximumTotal, Object extra, Object progress) {
        Object inv = inventoryItems();
        Object total = pyMin(g(inv, item, 0L), toInt(maximumTotal));
        Py.setItem(extra, "total", total);
        return !eq(total, progress);
    }

    // py: quest_engine.py:163 progress_neighbor_count
    public static Object progressNeighborCount() {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            return eq(g(task, "_action"), "neighborsAdded")
                    && t(progressNeighbors(g(task, "_total"), extra, progress))
                    && ltInt(progress, g(task, "_total"));
        };
    }

    // py: quest_engine.py:169 progress_neighbors
    public static Object progressNeighbors(Object maximumTotal, Object extra, Object progress) {
        PyList l = new PyList();
        for (Object ally : ((java.util.Map<?, ?>) GameSettings.allies).values())
            if (t(g(ally, "friend", null)) && t(g(ally, "neighbor", null))) l.add(ally);
        Object friends = GameSettings.getSessionsFriends(SaveEngine.getSaves());
        long count = Py.len(Py.add(l, friends));
        long total = Math.min(count, toInt(maximumTotal));
        Py.setItem(extra, "total", total);
        return !eq(total, progress);
    }

    // py: quest_engine.py:176 progress_upgrades_count
    public static Object progressUpgradesCount() {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            return eq(g(task, "_action"), "countUpgrades")
                    && t(progressUpgrades(g(task, "unit"), g(task, "_total"), extra, progress))
                    && ltInt(progress, g(task, "_total"));
        };
    }

    // py: quest_engine.py upgraded_depots_total
    private static long upgradedDepotsTotal(Object task) {
        return Math.min(Depots.countUpgradedDepots(g(task, "_item"), g(task, "_warehouseMinTier", 2L)), toInt(g(task, "_total")));
    }

    // py: quest_engine.py progress_upgraded_depots
    public static Object progressUpgradedDepots() {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            return eq(g(task, "_action"), "countDepotsUpgraded") && ltInt(progress, g(task, "_total"))
                    && t(progressTotalAmount(upgradedDepotsTotal(task), g(task, "_total"), extra, progress));
        };
    }

    // py: quest_engine.py progress_stored_units
    public static Object progressStoredUnits(Object depotItem) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1);
            return eq(g(task, "_action"), "countUnitsPlacedInDepot") && ltInt(progress, g(task, "_total"))
                    && t(((PyFn) progressMatchFilters(depotItem)).call(args));
        };
    }

    // py: quest_engine.py:182 progress_upgrades
    public static Object progressUpgrades(Object unit, Object maximumTotal, Object extra, Object progress) {
        Object total = upgradeTotal(unit);
        Py.setItem(extra, "total", pyMin(total, toInt(maximumTotal)));
        return !eq(total, progress);
    }

    // py: quest_engine.py:202 progress_battle_damage_count
    public static Object progressBattleDamageCount(Object action, Object damage, Object allyUnit, Object baddyUnit) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            if (!eq(g(task, "_action"), action)) return false;
            PyFn all = (PyFn) allLambda(
                    progressParameterImplies("_subtype", g(allyUnit, "-subtype", "")),
                    progressParameterImplies("_unitClass", g(allyUnit, "-unitClass", "")),
                    progressParameterImplies("_item", g(allyUnit, "-code", "")),
                    progressNestedParameterImplies("targetInfo", "_unitClass", g(baddyUnit, "-unitClass", "")),
                    progressNestedParameterImpliesContains("targetInfo", "_unitType",
                            g(g(baddyUnit, "unit", new PyDict()), "-type", "")));
            return t(all.call(args))
                    && t(progressBattleDamage(damage, g(task, "_total"), extra, progress))
                    && ltInt(progress, g(task, "_total"));
        };
    }

    // py: quest_engine.py:217 progress_battle_damage
    public static Object progressBattleDamage(Object damage, Object maximumTotal, Object extra, Object progress) {
        Py.setItem(extra, "yield", pyMin(damage, toInt(maximumTotal)));
        return true;
    }

    // py: quest_engine.py:222 progress_resource_added_count
    public static Object progressResourceAddedCount(Object rewards, Object prefix) {
        PyList ores = Py.list("aluminum", "copper", "gold", "iron", "uranium");
        PyDict rares = Py.dict("rare", 0L, "nrare0", 0L, "nrare1", 1L, "nrare2", 2L, "nrare3", 3L, "nrare4", 4L);
        Object resourceType = g(playerObj(), "playerResourceType");
        Object cut = Py.sub(resourceType, 3L);
        long c = toInt(cut);
        PyList sortedOres = (PyList) Py.add(Py.slice(ores, c, null), Py.slice(ores, null, c));
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            if (!eq(g(task, "_action"), "resourceAdded")) return false;
            Object ty = g(task, "_type");
            Object v1 = g(rewards, Py.add(prefix, ty), null);
            if (t(v1) && t(progressYieldAmount(split(Py.str(g(rewards, Py.add(prefix, ty))), "|")[0], g(task, "_total"), extra, progress)))
                return true;
            if (Py.contains(rares, ty)) {
                Object key = Py.add(prefix, Py.getItem(sortedOres, toInt(g(rares, ty))));
                if (t(g(rewards, key, null))
                        && t(progressYieldAmount(split(Py.str(g(rewards, key)), "|")[0], g(task, "_total"), extra, progress)))
                    return true;
            }
            return false;
        };
    }

    // py: quest_engine.py:236 progress_market_added_count
    public static Object progressMarketAddedCount(Object amount) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            // py: progress_parameter_implies("_item", "rare") is never called (a lambda object is always truthy)
            return eq(g(task, "_action"), "marketAdd")
                    && t(progressTotalAmount(amount, g(task, "_total"), extra, progress));
        };
    }

    // py: quest_engine.py:243 progress_total_amount
    public static Object progressTotalAmount(Object amount, Object maximumTotal, Object extra, Object progress) {
        Py.setItem(extra, "total", Math.min(toInt(amount), toInt(maximumTotal)));
        return !eq(amount, progress);
    }

    // py: quest_engine.py:248 progress_yield_amount
    public static Object progressYieldAmount(Object amount, Object maximumTotal, Object extra, Object progress) {
        Py.setItem(extra, "yield", Math.min(toInt(amount), toInt(maximumTotal)));
        return !eq(amount, progress);
    }

    private static Object lookupCode0(Object ref) {
        return GameSettings.lookupItemByCode(split(ref, ":")[0]);
    }

    // py: quest_engine.py:254 progress_build
    public static Object progressBuild(Object state, Object stateMachine, Object gameItem, Object step, Object previousState, Object referenceItem, Object previousReferenceItem, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            a(args, 1); a(args, 2);
            if (!eq(g(task, "_action"), "build")) return false;
            if (referenceItem == null) return false;
            boolean m = inArr(split(g(task, "_item", ""), ","), split(referenceItem, ":")[0]);
            if (!m) {
                m = t(((PyFn) progressParameterEquals("_resourceType", g(lookupCode0(referenceItem), "-resourceType", ""))).call(args));
            }
            if (!m) {
                Object nested = progressNestedParameterImplies("unit", "_subtype",
                        split(referenceItem, ":").length > 1
                                ? g(GameSettings.lookupItemByCode(split(referenceItem, ":")[1]), "-subtype", "") : "");
                PyFn all = (PyFn) allLambda(progressParameterEquals("_isUpgrade", "true"),
                        (PyFn) x -> g(lookupCode0(referenceItem), "-type", "upgrade"),
                        nested);
                m = t(all.call(args));
            }
            return m && previousReferenceItem == null;
        };
    }

    // py: quest_engine.py:270 progress_harvest
    public static Object progressHarvest(Object state, Object stateMachine, Object gameItem, Object step, Object previousState, Object referenceItem, Object previousReferenceItem, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            a(args, 1); a(args, 2);
            if (!eq(g(task, "_action"), "harvest")) return false;
            if (previousReferenceItem == null) return false;
            boolean m = inArr(split(g(task, "_item", ""), ","), split(previousReferenceItem, ":")[0]);
            if (!m) {
                m = t(((PyFn) progressParameterEquals("_subtype", g(lookupCode0(previousReferenceItem), "-subtype", ""))).call(args));
            }
            if (!m) {
                Object nested = progressNestedParameterImplies("unit", "_subtype",
                        split(previousReferenceItem, ":").length > 1
                                ? g(GameSettings.lookupItemByCode(split(previousReferenceItem, ":")[1]), "-subtype", "") : "");
                PyFn all = (PyFn) allLambda(progressParameterEquals("_isUpgrade", "true"),
                        (PyFn) x -> g(lookupCode0(previousReferenceItem), "-type", "upgrade"),
                        nested);
                m = t(all.call(args));
            }
            return m && referenceItem == null;
        };
    }

    // py: quest_engine.py:283 progress_auto_complete
    public static Object progressAutoComplete() {
        return (PyFn) args -> inList(g(a(args, 0), "_action"), "autoComplete", "population");
    }

    // py: quest_engine.py:287 progress_place
    public static Object progressPlace(Object state, Object stateMachine, Object gameItem, Object step, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1);
            a(args, 2);
            return inList(g(task, "_action"), "place", "countPlacements")
                    && eq(g(task, "_item", g(task, "_code", null)), g(gameItem, "-code"))
                    && ltInt(progress, g(task, "_total"))
                    && eq(step, "place");
        };
    }

    // py: quest_engine.py:292 progress_place_unit
    public static Object progressPlaceUnit(Object state, Object stateMachine, Object gameItem, Object step, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1);
            a(args, 2);
            return inList(g(task, "_action"), "countPlaced")
                    && eq(g(task, "_unitClass", "NONE"), g(gameItem, "-unitClass", "OTHER"))
                    && ltInt(progress, g(task, "_total"))
                    && eq(step, "place");
        };
    }

    // py: quest_engine.py:297 progress_state
    public static Object progressState(Object state, Object stateMachine, Object gameItem, Object step, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1);
            a(args, 2);
            return inList(g(task, "_action"), "state", "countState")
                    && has(state, "-stateName")
                    && inArr(split(g(task, "_state"), ","), g(state, "-stateName"))
                    && (!has(task, "_item") || eq(g(task, "_item"), g(gameItem, "-code")))
                    && (!has(task, "_subtype") || eq(g(task, "_subtype"), g(gameItem, "-subtype")))
                    && ltInt(progress, g(task, "_total"));
        };
    }

    // py: quest_engine.py:307 all_lambda
    public static Object allLambda(Object... lambdas) {
        return (PyFn) args -> {
            boolean all = true;
            for (Object l : lambdas) {
                if (!t(((PyFn) l).call(args))) all = false;
            }
            return all;
        };
    }

    // py: quest_engine.py:311 progress_action
    public static Object progressAction(Object action) {
        return (PyFn) args -> eq(g(a(args, 0), "_action"), action);
    }

    // py: quest_engine.py:315 progress_parameter_equals
    public static Object progressParameterEquals(Object key, Object value) {
        return (PyFn) args -> eq(g(a(args, 0), key, "_NO_MATCH_"), value);
    }

    // py: quest_engine.py:319 progress_parameter_implies
    public static Object progressParameterImplies(Object key, Object value) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            return g(task, key, null) == null || eq(g(task, key, "_NO_MATCH_"), value);
        };
    }

    // py: quest_engine.py:323 progress_nested_parameter_implies
    public static Object progressNestedParameterImplies(Object key, Object key2, Object value) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            return eq(g(task, key, null), "")
                    || g(g(task, key, new PyDict()), key2, null) == null
                    || eq(g(g(task, key, new PyDict()), key2, "_NO_MATCH_"), value);
        };
    }

    // py: quest_engine.py:327 progress_nested_parameter_implies_contains
    public static Object progressNestedParameterImpliesContains(Object key, Object key2, Object value) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            if (eq(g(task, key, null), "")) return true;
            if (g(g(task, key, new PyDict()), key2, null) == null) return true;
            for (String i : split(value, ",")) {
                if (inArr(split(g(g(task, key, new PyDict()), key2, "_NO_MATCH_"), ","), i)) return true;
            }
            return false;
        };
    }

    // py: quest_engine.py:331 progress_parameter_implies_contains
    public static Object progressParameterImpliesContains(Object key, Object value) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            if (g(task, key, null) == null) return true;
            for (String i : split(value, ",")) {
                if (inArr(split(g(task, key, "_NO_MATCH_"), ","), i)) return true;
            }
            return false;
        };
    }

    // py: quest_engine.py:337 handle_quest_progress
    public static Object handleQuestProgress(Object meta, Object progressFunction) {
        PyFn pf = (PyFn) progressFunction;
        GameSettings.replenishEnergy();
        List<Object> incomplete = new ArrayList<>();
        for (Object e : (List<?>) g(session(), "quests")) if (eq(g(e, "complete"), Boolean.FALSE)) incomplete.add(e);
        for (Object sessionQuest : incomplete) {
            PyList newQuests = new PyList();
            boolean reportQuest = false;
            List<?> tasks = (List<?>) getTasks(lookupQuest(g(sessionQuest, "name")));
            List<Object> progressList = (List<Object>) g(sessionQuest, "progress");
            int n = Math.min(tasks.size(), progressList.size());
            for (int i = 0; i < n; i++) {
                Object task = tasks.get(i);
                Object progress = progressList.get(i);
                PyDict extra = Py.dict("yield", 1L);
                if (t(pf.call(task, progress, (Long) (long) i, extra, g(sessionQuest, "name")))) {
                    reportQuest = true;
                    if (eq(g(task, "_action"), "population")) {
                        progressList.set(i, pyMin(GameSettings.lookupYield(), toInt(g(task, "_total"))));
                    } else {
                        Object dflt = Py.add(progressList.get(i), g(extra, "yield"));
                        progressList.set(i, g(extra, "total", dflt));
                    }
                    if (Py.ge(progressList.get(i), (Object) toInt(g(task, "_total")))) {
                        long ct = toInt(g(sessionQuest, "completedTasks")) | (1L << i);
                        Py.setItem(sessionQuest, "completedTasks", ct);
                    }
                }
            }
            if (Py.ge(g(sessionQuest, "completedTasks"), (Object) ((1L << tasks.size()) - 1))) {
                Py.setItem(sessionQuest, "complete", true);
                doQuestRewards(lookupQuest(g(sessionQuest, "name")), meta);
                activateSequels(sessionQuest, newQuests, meta);
            }
            if (reportQuest) {
                if (!has(meta, "QuestComponent")) Py.setItem(meta, "QuestComponent", new PyList());
                PyList first = new PyList();
                first.add(sessionQuest);
                first.addAll(newQuests);
                mergeQuestProgress(first, g(meta, "QuestComponent"), "output quest");
                mergeQuestProgress(newQuests, g(session(), "quests"), "session quest");
            }
        }
        return null;
    }

    // py: quest_engine.py:374 get_tasks
    public static Object getTasks(Object quest) {
        Object raw = g(g(quest, "tasks"), "task");
        if (raw instanceof List) return raw;
        return Py.list(raw);
    }

    // py: quest_engine.py:379 simple_list
    public static Object simpleList(Object rawList) {
        if (!eq(rawList, "")) {
            return rawList instanceof List ? rawList : Py.list(rawList);
        }
        return new PyList();
    }

    // py: quest_engine.py:382 activate_sequels
    public static Object activateSequels(Object sessionQuest, Object newQuests, Object meta) {
        Object rawSequels = g(lookupQuest(g(sessionQuest, "name")), "sequels");
        List<?> sequels;
        if (!eq(rawSequels, "") && has(rawSequels, "sequel")) {
            Object s = g(rawSequels, "sequel");
            sequels = s instanceof List ? (List<?>) s : Py.list(s);
        } else {
            sequels = new PyList();
        }
        for (Object sequel : new ArrayList<>(sequels)) {
            newQuestWithSequels(g(sequel, "_name"), newQuests, meta);
        }
        return null;
    }

    // py: quest_engine.py:390 new_quest_with_sequels
    public static Object newQuestWithSequels(Object name, Object newQuests, Object meta) {
        return newQuestWithSequels(name, newQuests, meta, false);
    }

    // py: quest_engine.py:390 new_quest_with_sequels
    public static Object newQuestWithSequels(Object name, Object newQuests, Object meta, Object force) {
        PyList sessionNames = new PyList();
        for (Object e : (List<?>) g(session(), "quests")) sessionNames.add(g(e, "name"));
        if (Py.contains(sessionNames, name)) {
            return null;
        }
        if (newQuests != null) {
            PyList nn = new PyList();
            for (Object e : (List<?>) newQuests) nn.add(g(e, "name"));
            if (Py.contains(nn, name)) return null;
        }
        Object q = lookupQuest(name);
        if (t(matchesRequirement(q)) || t(force)) {
            Object nsq = newQuest(q);
            @SuppressWarnings("unchecked")
            List<Object> nq = (List<Object>) newQuests;
            nq.add(nsq);
            if (t(g(nsq, "complete"))) {
                doQuestRewards(q, meta);
                activateSequels(nsq, newQuests, meta);
                activateUnlockedQuests(newQuests, meta);
            }
        }
        return null;
    }

    /** Started even when there are more open quests than the limit: this one gives the World Embassy (from level 7), which
     *  can't be bought and would never appear in a save whose open quests are all stuck. */
    private static final String[] QUESTS_WITHOUT_LIMIT = {"Q1093"};

    // py: quest_engine.py:410 activate_unlocked_quests
    public static Object activateUnlockedQuests(Object newQuests, Object meta) {
        List<?> sq = (List<?>) g(session(), "quests");
        for (String name : QUESTS_WITHOUT_LIMIT) {
            boolean known = false;
            for (Object e : sq) if (eq(g(e, "name"), name)) { known = true; break; }
            for (Object e : (List<?>) newQuests) if (eq(g(e, "name"), name)) { known = true; break; }
            if (!known && t(matchesRequirement(lookupQuest(name)))) newQuestWithSequels(name, newQuests, meta);
        }
        PyList openQuests = new PyList();
        for (Object e : sq) if (eq(g(e, "complete"), Boolean.FALSE)) openQuests.add(g(e, "name"));
        if (openQuests.size() <= 20) {
            PyList completed = new PyList();
            for (Object e : sq) if (eq(g(e, "complete"), Boolean.TRUE)) completed.add(g(e, "name"));
            PyList quests = new PyList();
            for (Object e : sq) quests.add(g(e, "name"));
            long sc = 0;
            List<Object> selection = new ArrayList<>();
            for (java.util.Map.Entry<?, ?> en : new ArrayList<>(((java.util.Map<?, ?>) QuestSettings.prequels).entrySet())) {
                Object s = en.getKey(), p = en.getValue();
                if (!Py.contains(quests, s)) {
                    boolean ok = !t(p);
                    if (!ok) {
                        for (Object v : (List<?>) p) if (Py.contains(completed, v)) { ok = true; break; }
                    }
                    if (ok) {
                        Object quest = lookupQuest(s);
                        if (t(matchesRequirement(quest))) selection.add(quest);
                    }
                }
            }
            List<Object[]> keyed = new ArrayList<>();
            for (Object q : selection) {
                long k0 = toInt(g(q, "_priority", "1000"));
                PyList parts = toList(split(g(g(q, "requiredDate", new PyDict()), "_start", "0/0/0"), "/"));
                long k1 = toInt(Py.getItem(parts, 2));
                long k2 = toInt(Py.getItem(parts, 0));
                long k3 = toInt(Py.getItem(parts, 1));
                keyed.add(new Object[]{new long[]{k0, k1, k2, k3}, q});
            }
            keyed.sort((x, y) -> {
                long[] a1 = (long[]) x[0], b1 = (long[]) y[0];
                for (int i = 0; i < 4; i++) if (a1[i] != b1[i]) return Long.compare(a1[i], b1[i]);
                return 0;
            });
            for (Object[] kq : keyed) {
                Object quest = kq[1];
                if (openQuests.size() + sc > 20) {
                    // skipping: too many open quests
                } else {
                    newQuestWithSequels(g(quest, "_name"), newQuests, meta);
                    sc += 1;
                }
            }
        }
        return null;
    }

    private static PyList toList(String[] parts) {
        PyList l = new PyList();
        for (String p : parts) l.add(p);
        return l;
    }

    // py: quest_engine.py:439 matches_requirement
    public static Object matchesRequirement(Object quest) {
        if (quest == null) return false;
        if (has(quest, "requires")) {
            Object req = g(quest, "requires");
            if (!eq(g(req, "_type"), "level")) return false;
            if (!(toInt(g(req, "_count")) <= toInt(g(playerObj(), "level")) && Py.le((Object) toInt(g(req, "_count")), g(playerObj(), "level"))))
                return false;
        }
        if (has(quest, "_activateExperimentNeeded")) {
            Object needed = g(quest, "_activateExperimentNeeded");
            Object experiments = g(userObject(), "experiments");
            if (!Py.contains(experiments, needed)) return false;
            if (!inArr(split(g(quest, "_activateExperimentVariants"), ","), Py.str(g(experiments, needed))))
                return false;
        }
        return !S(g(quest, "_name")).startsWith("QFD");
    }

    // py: quest_engine.py:458 do_quest_rewards
    public static Object doQuestRewards(Object quest, Object meta) {
        Object rawRewards = g(quest, "reward");
        doRewards("Quest", rawRewards, meta);
        return null;
    }

    // py: quest_engine.py:464 do_rewards
    public static Object doRewards(Object label, Object rawRewards, Object meta) {
        return doRewards(label, rawRewards, meta, null, null);
    }

    // py: quest_engine.py:464 do_rewards
    public static Object doRewards(Object label, Object rawRewards, Object meta, Object incModifier) {
        return doRewards(label, rawRewards, meta, incModifier, null);
    }

    private static Object applyMod(Object mod, Object v) {
        return mod == null ? v : ((PyFn) mod).call(v);
    }

    private static void addTo(Object d, Object k, Object amount) {
        Py.setItem(d, k, Py.add(g(d, k), amount));
    }

    // py: quest_engine.py:464 do_rewards
    public static Object doRewards(Object label, Object rawRewards, Object meta, Object incModifier, Object itemModifier) {
        List<?> rewards = (List<?>) simpleList(rawRewards);
        PyDict inc = new PyDict();
        for (Object r : rewards) {
            if (!eq(g(r, "_type", null), "item") && !eq(g(r, "-type", null), "item")) {
                inc.put(g(r, "_type", g(r, "-type", null)), applyMod(incModifier, toInt(g(r, "_count", g(r, "-count", 1L)))));
            }
        }
        PyDict items = new PyDict();
        for (Object r : rewards) {
            if (eq(g(r, "_type", null), "item") || eq(g(r, "-type", null), "item")) {
                items.put(g(r, "_item", g(r, "-item", null)), applyMod(itemModifier, toInt(g(r, "_count", g(r, "-count", 1L)))));
            }
        }

        Object player = playerObj();
        addTo(player, "energy", toInt(g(inc, "energy", 0L)));
        addTo(player, "xp", toInt(g(inc, "xp", 0L)));
        addTo(player, "cash", toInt(g(inc, "cash", 0L)));
        addTo(player, "socialXpGood", toInt(g(inc, "socialXpGood", 0L)));
        addTo(player, "socialXpBad", toInt(g(inc, "socialXpBad", 0L)));

        Object world = worldObj();
        Object resources = g(world, "resources");
        addTo(resources, "coins", toInt(g(inc, "coins", 0L)));
        addTo(resources, "energy", toInt(g(inc, "energy", 0L)));
        addTo(resources, "oil", toInt(g(inc, "oil", 0L)));
        addTo(resources, "wood", toInt(g(inc, "wood", 0L)));

        Object order = g(world, "resourceOrder");
        addTo(resources, Py.getItem(order, 0), toInt(g(inc, "rare", 0L)));
        addTo(resources, Py.getItem(order, 0), toInt(g(inc, "nrare0", 0L)));
        addTo(resources, Py.getItem(order, 1), toInt(g(inc, "nrare1", 0L)));
        addTo(resources, Py.getItem(order, 2), toInt(g(inc, "nrare2", 0L)));
        addTo(resources, Py.getItem(order, 3), toInt(g(inc, "nrare3", 0L)));
        addTo(resources, Py.getItem(order, 4), toInt(g(inc, "nrare4", 0L)));

        PyList levels = new PyList();
        for (Object level : (List<?>) g(g(g(GameSettings.gameSettings, "settings"), "levels"), "level")) {
            if (Py.gt((Object) toInt(g(level, "-num")), g(player, "level"))
                    && Py.le((Object) toInt(g(level, "-requiredXP")), g(player, "xp")))
                levels.add(level);
        }
        for (Object level : levels) {
            List<Object> caps = new ArrayList<>();
            for (Object e : (List<?>) g(g(g(GameSettings.gameSettings, "settings"), "energycaps"), "energycap"))
                if (eq(g(e, "-level"), g(level, "-num"))) caps.add(g(e, "-cap"));
            if (caps.size() != 1)
                throw PyException.valueError(caps.size() > 1 ? "too many values to unpack (expected 1)" : "not enough values to unpack (expected 1, got 0)");
            Object energyCap = caps.get(0);
            Py.setItem(player, "level", toInt(g(level, "-num")));
            Py.setItem(player, "energy", toInt(energyCap));
            Py.setItem(resources, "energy", toInt(energyCap));
            Py.setItem(player, "energyMax", toInt(energyCap));
            if (has(level, "reward") && eq(g(g(level, "reward"), "-type"), "cash")) {
                addTo(player, "cash", toInt(g(g(level, "reward"), "-count")));
            }
            SaveEngine.createBackup(Py.add("Level ", g(level, "-num")));
        }

        if (!items.isEmpty()) {
            Object inv = inventoryItems();
            for (java.util.Map.Entry<?, ?> en : items.entrySet()) {
                Py.setItem(inv, en.getKey(), Py.add(g(inv, en.getKey(), 0L), en.getValue()));
            }
        }
        handleQuestProgress(meta, progressResourceAddedCount(inc, ""));
        if (!levels.isEmpty()) {
            PyList newQuests = new PyList();
            if (!has(meta, "QuestComponent")) Py.setItem(meta, "QuestComponent", new PyList());
            activateUnlockedQuests(newQuests, meta);
            mergeQuestProgress(newQuests, g(meta, "QuestComponent"), "output quest");
            mergeQuestProgress(newQuests, g(session(), "quests"), "session quest");
        }
        return null;
    }

    private static long ival(Object o) {
        if (o instanceof Long) return (Long) o;
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        throw PyException.typeError("unsupported operand type(s) for &: '" + Py.typeName(o) + "' and 'int'");
    }

    private static long step(Object z, long mul) {
        long v = ival(z);
        return (mul * (v & 65535L) + ((v >> 16) & 65535L)) & 4294967295L;
    }

    // py: quest_engine.py:547 roll_random
    public static Object rollRandom() {
        Object world = worldObj();
        Object z = step(g(world, "randSeedZ"), 36969L);
        Py.setItem(world, "randSeedZ", z);
        Object w = step(g(world, "randSeedW"), 18000L);
        Py.setItem(world, "randSeedW", w);
        return (((Long) z << 16) + (Long) w) & 4294967295L;
    }

    // py: quest_engine.py:556 roll_random_float
    public static Object rollRandomFloat() {
        double number = ((Long) rollRandom()).doubleValue() / 4294967295.0;
        return (double) (long) Math.floor(number * 1000.0) / 1000.0;
    }

    // py: quest_engine.py:563 roll_random_between
    public static Object rollRandomBetween(Object a, Object b) {
        return Py.add(Py.mul(rollRandomFloat(), Py.sub(b, a)), a);
    }

    // py: quest_engine.py:569 get_seed_w
    public static Object getSeedW() { return g(worldObj(), "randSeedW"); }

    // py: quest_engine.py:573 get_seed_z
    public static Object getSeedZ() { return g(worldObj(), "randSeedZ"); }

    // py: quest_engine.py:578 roll_reward_random
    public static Object rollRewardRandom() {
        Object world = worldObj();
        Object z = step(g(world, "rewardRandSeedZ"), 36969L);
        Py.setItem(world, "rewardRandSeedZ", z);
        Object w = step(g(world, "rewardRandSeedW"), 18000L);
        Py.setItem(world, "rewardRandSeedW", w);
        return (((Long) z << 16) + (Long) w) & 4294967295L;
    }

    // py: quest_engine.py:586 roll_reward_random_float
    public static Object rollRewardRandomFloat() {
        double number = ((Long) rollRewardRandom()).doubleValue() / 4294967295.0;
        return (double) (long) Math.floor(number * 1000.0) / 1000.0;
    }

    // py: quest_engine.py:591 roll_reward_random_between
    public static Object rollRewardRandomBetween(Object a, Object b) {
        return Py.add(Py.mul(rollRewardRandomFloat(), Py.sub(b, a)), a);
    }

    // py: quest_engine.py:596 progress_harvest_consumable
    public static Object progressHarvestConsumable(Object state, Object stateMachine, Object gameItem, Object step, Object previousState, Object referenceItem, Object previousReferenceItem, Object... stateArgs) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            a(args, 1); a(args, 2);
            if (!strContains("inventoryAdded", g(task, "_action"))) return false;
            if (!eq(g(state, "-harvestingState", null), "1")) return false;
            if (referenceItem == null) return false;
            return t(((PyFn) progressParameterImplies("_type", g(lookupCode0(referenceItem), "-type", ""))).call(args))
                    && t(((PyFn) progressParameterImplies("_subtype", g(lookupCode0(referenceItem), "-subtype", ""))).call(args))
                    && t(((PyFn) progressParameterImpliesContains("_item", split(referenceItem, ":")[0])).call(args));
        };
    }

    // py: quest_engine.py:605 progress_buy_consumable
    public static Object progressBuyConsumable(Object item) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            a(args, 1); a(args, 2);
            return eq(g(task, "_action"), "inventoryAdded") && item != null
                    && t(((PyFn) progressParameterImplies("_type", g(item, "-type", ""))).call(args))
                    && t(((PyFn) progressParameterImplies("_subtype", g(item, "-subtype", ""))).call(args))
                    && t(((PyFn) progressParameterImpliesContains("_item", g(item, "-code"))).call(args));
        };
    }

    // py: quest_engine.py:613 progress_gifted_parts
    public static Object progressGiftedParts(Object item, Object count) {
        return (PyFn) args -> {
            Object task = a(args, 0), progress = a(args, 1), extra = a(args, 3);
            a(args, 2);
            return eq(g(task, "_action"), "inventoryAdded") && item != null
                    && t(((PyFn) progressParameterImplies("_type", g(item, "-type", ""))).call(args))
                    && t(((PyFn) progressParameterImplies("_subtype", g(item, "-subtype", ""))).call(args))
                    && t(((PyFn) progressParameterImpliesContains("_item", g(item, "-code"))).call(args))
                    && t(progressYieldAmount(count, g(task, "_total"), extra, progress));
        };
    }

    // py: quest_engine.py:622 progress_useAOA_consumable
    public static Object progressUseAOAConsumable(Object item) {
        return (PyFn) args -> {
            Object task = a(args, 0);
            a(args, 1); a(args, 2);
            return eq(g(task, "_action"), "useConsumable") && eq(g(task, "_neighbor", null), "true") && item != null
                    && t(((PyFn) progressParameterImplies("_type", g(item, "-type", ""))).call(args))
                    && t(((PyFn) progressParameterImplies("_subtype", g(item, "-subtype", ""))).call(args))
                    && t(((PyFn) progressParameterImpliesContains("_item", g(item, "-code"))).call(args));
        };
    }

    // py: quest_engine.py:631 progress_useGeneral_consumable
    public static Object progressUseGeneralConsumable(Object item, Object enemyTurn) {
        if (eq(enemyTurn, Boolean.FALSE) && enemyTurn != null) {
            Object inv = inventoryItems();
            if (eq(g(item, "-subtype"), "secondary")) {
                Object mana = g(playerObj(), "mana");
                Py.setItem(mana, "value", Py.sub(g(mana, "value"), toInt(g(g(item, "consumable"), "-mana"))));
            } else {
                Object tp = g(playerObj(), "tutorialProgress");
                if (!eq(tp, "tut_step_powerUpPowerUsed") && !eq(tp, "tut_step_powerUpPowerSelected")) {
                    Py.setItem(inv, g(item, "-code"), Py.sub(g(inv, g(item, "-code")), 1L));
                }
            }
        }
        return (PyFn) args -> {
            Object task = a(args, 0);
            a(args, 1); a(args, 2);
            return eq(g(task, "_action"), "useConsumable") && item != null
                    && (enemyTurn != null && eq(enemyTurn, Boolean.FALSE))
                    && t(((PyFn) progressParameterImplies("_type", g(item, "-type", ""))).call(args))
                    && t(((PyFn) progressParameterImplies("_subtype", g(item, "-subtype", ""))).call(args))
                    && t(((PyFn) progressParameterImpliesContains("_item", g(item, "-code"))).call(args));
        };
    }
}
