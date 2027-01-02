package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Port of battle_engine.py.
 * Notes: print() debug output and logger.report_battle_log (socketio emit) are intentionally dropped.
 * Python lambdas passed to QuestEngine.doRewards (inc_modifier / item_modifier) are PyFn values.
 */
public final class BattleEngine {
    private BattleEngine() {}

    /** py class StaleBattleReference(Exception) */
    public static class StaleBattleReference extends PyException { public StaleBattleReference(String msg) { super("StaleBattleReference", msg); } }

    // ------------------------------------------------------------------ test seams
    /** The Python tests monkeypatch battle_engine.roll_random_between / roll_random_float /
     * lookup_items_by_type_and_subtype. These are the same seams for the JUnit tests; always null in the app. */
    public interface Rolls { Object between(Object a, Object b); Object randomFloat(); }
    public static volatile Rolls testRolls;
    public static volatile java.util.function.Supplier<Object> testConsumables;

    private static Object rollRandomBetween(Object a, Object b) {
        Rolls r = testRolls;
        return r != null ? r.between(a, b) : QuestEngine.rollRandomBetween(a, b);
    }

    private static Object rollRandomFloat() {
        Rolls r = testRolls;
        return r != null ? r.randomFloat() : QuestEngine.rollRandomFloat();
    }

    private static Object consumableItems() {
        java.util.function.Supplier<Object> c = testConsumables;
        return c != null ? c.get() : GameSettings.lookupItemsByTypeAndSubtype("consumable", "consumable");
    }

    // ------------------------------------------------------------------ small helpers
    private static PyDict sess() { return Ctx.session(); }
    private static Object g(Object c, Object k) { return Py.get(c, k); }
    private static Object g(Object c, Object k, Object d) { return Py.get(c, k, d); }
    private static void set(Object c, Object k, Object v) { Py.setItem(c, k, v); }
    private static boolean t(Object o) { return Py.truthy(o); }
    private static boolean eq(Object a, Object b) { return Py.eq(a, b); }
    private static PyList tup(Object... items) { return Py.tuple(items); }
    private static Object fleets() { return g(sess(), "fleets"); }
    private static Object userObject() { return g(sess(), "user_object"); }
    private static Object world() { return g(g(userObject(), "userInfo"), "world"); }
    private static Object player() { return g(g(userObject(), "userInfo"), "player"); }
    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        if (o instanceof List) return (List<Object>) o;
        throw PyException.typeError("'" + Py.typeName(o) + "' object is not iterable");
    }
    /** x.split(',')[0] */
    private static String splitFirst(Object s) { return ((String) s).split(",", -1)[0]; }
    /** x.split(',')[i] */
    private static String splitAt(Object s, int i) {
        String[] p = ((String) s).split(",", -1);
        if (i >= p.length) throw PyException.indexError("list index out of range");
        return p[i];
    }
    private static Object sum(Object list) {
        Object s = 0L;
        for (Object o : asList(list)) s = Py.add(s, o);
        return s;
    }
    private static void del(Object map, Object key) {
        if (!(map instanceof Map)) throw PyException.typeError("object doesn't support item deletion");
        Map<?, ?> m = (Map<?, ?>) map;
        if (!m.containsKey(key)) throw PyException.keyError(key);
        m.remove(key);
    }
    /** a, b = seq  (exact length) */
    private static List<Object> unpack(Object seq, int n) {
        List<Object> l = asList(seq);
        if (l.size() < n) throw PyException.valueError("not enough values to unpack (expected " + n + ", got " + l.size() + ")");
        if (l.size() > n) throw PyException.valueError("too many values to unpack (expected " + n + ")");
        return l;
    }
    private static Object ceil(Object o) {
        if (o instanceof Double) return (long) Math.ceil((Double) o);
        return Py.asLong(o);
    }
    private static boolean isStr(Object o) { return o instanceof String; }
    private static Object lookup(Object code) { return GameSettings.lookupItemByCode(code); }
    private static Object simpleList(Object o) { return QuestEngine.simpleList(o); }

    /** [lookup(f.split(',')[0]) for f in strings] */
    private static PyList unitsFromStrings(Object strings) {
        PyList out = new PyList();
        for (Object f : asList(strings)) out.add(lookup(splitFirst(f)));
        return out;
    }
    /** [lookup(code[1:]) for sub in simple_list(raw) for code, count in sub.items() for i in range(int(count))] */
    private static PyList unitsFromCounts(Object rawFleet) {
        PyList out = new PyList();
        for (Object sub : asList(simpleList(rawFleet))) {
            for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) sub).entrySet())) {
                long n = Py.asLong(e.getValue());
                for (long i = 0; i < n; i++) out.add(lookup(Py.slice(e.getKey(), 1L, null)));
            }
        }
        return out;
    }
    /** [lookup(unit.split(',')[0]) for sub in simple_list(raw) for unit in sub["units"]] */
    private static PyList unitsFromSubFleetUnits(Object rawFleet) {
        PyList out = new PyList();
        for (Object sub : asList(simpleList(rawFleet)))
            for (Object u : asList(g(sub, "units"))) out.add(lookup(splitFirst(u)));
        return out;
    }
    /** [(k, v) for k, v in session['fleets'].items() if isinstance(v, dict) and v.get('name') == "FleetName"] unpacked as exactly one. */
    private static List<Object> findNamedFleet() {
        PyList found = new PyList();
        for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) fleets()).entrySet()))
            if (e.getValue() instanceof Map && eq(g(e.getValue(), "name", null), "FleetName"))
                found.add(tup(e.getKey(), e.getValue()));
        List<Object> one = unpack(found, 1);
        return asList(one.get(0));
    }

    // py: battle_engine.py:21 battle_complete_response
    public static Object battleCompleteResponse(Object params) {
        BattlePause.activateBattleFor(params);
        List<Object> init = asList(initBattle(params));
        Object friendlies = init.get(0), friendlyStrengths = init.get(1), baddies = init.get(2),
                baddieStrengths = init.get(3), activeConsumables = init.get(4);
        PyList strengthsBefore = new PyList(asList(friendlyStrengths));
        Object context = BattlePause.currentBattleContext();
        if (context != null && t(g(context, "kind", null)) && !t(g(context, "player_fleet", null)) && t(g(params, "fleet", null))) {
            ((PyDict) context).put("player_fleet", g(params, "fleet"));
        }
        PyDict meta = Py.dict("newPVE", 0L);
        boolean playerTurn;
        Object playerUnitId, enemyUnitId;

        if (Py.contains(params, "id")) {
            List<Object> ids = unpack(g(params, "id"), 2);
            playerUnitId = ids.get(0);
            enemyUnitId = ids.get(1);
            playerTurn = true;
        } else {
            playerTurn = false;
            List<Object> best = asList(aiBestAttack(friendlies, friendlyStrengths, baddies, baddieStrengths, activeConsumables));
            enemyUnitId = best.get(0);
            playerUnitId = best.get(2);
        }

        Object roll;
        PyList allyTarget;
        if (enemyUnitId != null && playerUnitId != null) {
            allyTarget = tup("ally", playerUnitId);
            PyList enemyTarget = tup("enemy", enemyUnitId);
            PyList firstTarget = playerTurn ? allyTarget : enemyTarget;
            PyList secondTarget = playerTurn ? enemyTarget : allyTarget;

            Object baddieMaxStrength = getUnitMaxStrength(g(baddies, enemyUnitId), false, params);
            Object baddieWeak = getUnitWeak(g(baddies, enemyUnitId));
            Object baddieUnitType = getUnitType(g(baddies, enemyUnitId));

            Object friendlyMaxStrength = getUnitMaxStrength(g(friendlies, playerUnitId), true);
            Object friendlyWeak = getUnitWeak(g(friendlies, playerUnitId));
            Object friendlyUnitType = getUnitType(g(friendlies, playerUnitId));

            Object friendlyStrength = g(friendlyStrengths, playerUnitId);
            Object baddieStrength = g(baddieStrengths, enemyUnitId);

            // init_seed = ["init seed", get_seed_w(), get_seed_z()] (only used by print)
            roll = unitRoll(playerTurn ? friendlyWeak : baddieWeak, playerTurn ? baddieWeak : friendlyWeak);

            List<Object> hv = asList(getHitValue(playerTurn ? friendlyUnitType : baddieUnitType, playerTurn ? baddieUnitType : friendlyUnitType));
            double crit = Py.asDouble(hv.get(0)), direct = Py.asDouble(hv.get(1));
            if (playerTurn) {
                List<Object> up = asList(handleAccurancyUpgrades(crit, direct, friendlies, playerUnitId));
                crit = Py.asDouble(up.get(0));
                direct = Py.asDouble(up.get(1));
            }

            double accuracy = Py.asLong(Py.sub(getConsumableAccuracy(firstTarget, activeConsumables), getConsumableEvasion(secondTarget, activeConsumables))) * 0.01;
            crit -= accuracy;
            direct -= accuracy;

            boolean hit = Py.ge(roll, direct);

            Object baseDamage = playerTurn ? getCombatDamageBase(g(friendlies, playerUnitId), g(baddies, enemyUnitId))
                    : getCombatDamageBase(g(baddies, enemyUnitId), g(friendlies, playerUnitId));

            Object dmg;
            if (playerTurn) {
                dmg = Py.truediv(Py.mul(baseDamage, Py.add(Py.mul(3L, friendlyMaxStrength), baddieStrength)),
                        Py.add(Py.mul(3L, baddieStrength), friendlyMaxStrength));
                dmg = Py.mul(Py.truediv(dmg, 100L), baddieMaxStrength);
            } else {
                dmg = Py.truediv(Py.mul(baseDamage, Py.add(Py.mul(3L, baddieMaxStrength), friendlyStrength)),
                        Py.add(Py.mul(3L, friendlyStrength), baddieMaxStrength));
                dmg = Py.mul(Py.truediv(dmg, 100L), friendlyMaxStrength);
            }
            double damage = Py.asDouble(dmg);

            long consumableExtraDamage = Py.asLong(Py.sub(getConsumableDamage(firstTarget, activeConsumables), getConsumableShield(secondTarget, activeConsumables)));
            // damage += max(consumable_extra_damage, -damage)
            double negD = -damage;
            double m = (negD > (double) consumableExtraDamage) ? negD : (double) consumableExtraDamage;
            damage += m;

            if (playerTurn) {
                damage = Py.asDouble(handleDamageUpgrades(damage, friendlies, playerUnitId));
            }

            damage = Math.floor(damage * 1000.0) / 1000.0;

            double glance = 0.10;
            double critter = 1.5;

            String hitType = "directhit";

            if (!hit) {
                damage *= glance;
                hitType = "glancinghit";
            } else if (!eq(roll, 2L) && Py.ge(roll, crit)) {
                damage *= critter;
                hitType = "criticalhit";
            }

            long dam = (long) Math.ceil(damage);

            if (playerTurn) {
                set(baddieStrengths, enemyUnitId, Py.sub(g(baddieStrengths, enemyUnitId), dam));
                if (eq(g(baddieStrengths, enemyUnitId), 1L)) {
                    dam += 1;
                    set(baddieStrengths, enemyUnitId, Py.sub(g(baddieStrengths, enemyUnitId), 1L));
                }
                if (Py.le(g(baddieStrengths, enemyUnitId), 0L)) {
                    set(baddieStrengths, enemyUnitId, 0L);
                    hitType = !hitType.equals("criticalhit") ? "kill" : "criticalkill";
                    QuestEngine.handleQuestProgress(meta, QuestEngine.progressBattleDamageCount("battleKill", 1L, g(friendlies, playerUnitId), g(baddies, enemyUnitId)));
                }
                doBattleRewards(hitType, baddieMaxStrength, dam, friendlyMaxStrength);
                QuestEngine.handleQuestProgress(meta, QuestEngine.progressBattleDamageCount("battleDamage", dam, g(friendlies, playerUnitId), g(baddies, enemyUnitId)));
            } else if (dam > 0 && Boolean.TRUE.equals(isShielded(allyTarget, activeConsumables))) {
                consumeShield(allyTarget, activeConsumables);
            } else {
                set(friendlyStrengths, playerUnitId, Py.sub(g(friendlyStrengths, playerUnitId), dam));
                if (Py.le(g(friendlyStrengths, playerUnitId), 0L)) {
                    set(friendlyStrengths, playerUnitId, 0L);
                }
            }
        } else {
            playerUnitId = null;
            enemyUnitId = null;
            for (int i = 0; i < Py.len(friendlyStrengths); i++)
                if (Py.gt(g(friendlyStrengths, (long) i), 0L)) { playerUnitId = (long) i; break; }
            for (int i = 0; i < Py.len(baddieStrengths); i++)
                if (Py.gt(g(baddieStrengths, (long) i), 0L)) { enemyUnitId = (long) i; break; }
            allyTarget = tup("ally", playerUnitId);
            roll = 0L;
        }

        PyDict result = Py.dict(
                "attackerStunned", null,
                "psh", Boolean.TRUE.equals(isShielded(allyTarget, activeConsumables)) ? 1L : 0L,
                "esh", 0L,
                "ps", g(friendlyStrengths, playerUnitId),
                "es", g(baddieStrengths, enemyUnitId),
                "hv", null,
                "ur", roll,
                "playerUnit", playerUnitId,
                "enemyUnit", enemyUnitId,
                "seeds", Py.dict("w", QuestEngine.getSeedW(), "z", QuestEngine.getSeedZ()),
                "energy", null);

        processConsumableEndTurn(activeConsumables, baddieStrengths, friendlyStrengths, playerTurn);
        BattlePause.removeKilledPlayerUnits(strengthsBefore, friendlyStrengths);
        handleWin(baddieStrengths, meta, params, friendlies, friendlyStrengths);
        handleLoss(friendlyStrengths);

        // report_battle_log(...) -> socketio emit only; dropped
        if (!playerTurn) {
            consumeConsumables(activeConsumables);
        }
        return Py.dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", result);
    }

    // py: battle_engine.py:154 process_consumable_end_turn
    public static Object processConsumableEndTurn(Object activeConsumables, Object baddieStrengths, Object friendlyStrengths, Object playerTurn) {
        boolean pt = t(playerTurn);
        for (Object consumableTuple : asList(activeConsumables)) {
            List<Object> u = unpack(consumableTuple, 3);
            Object consumable = u.get(0), target = u.get(1);
            if (!pt) { // enemy dot after enemy turn
                if (eq(g(target, 0L), "enemy") && g(target, 1L) == null) {
                    for (long sel = 0; sel < Py.len(baddieStrengths); sel++)
                        applyDotDamage(consumable, sel, baddieStrengths, "Baddie");
                } else if (eq(g(target, 0L), "enemy")) {
                    applyDotDamage(consumable, g(target, 1L), baddieStrengths, "Baddie");
                }
            } else { // player dot after player turn
                if (eq(g(target, 0L), "ally") && g(target, 1L) == null) {
                    for (long sel = 0; sel < Py.len(friendlyStrengths); sel++)
                        applyDotDamage(consumable, sel, friendlyStrengths, "Friendly");
                } else if (eq(g(target, 0L), "ally")) {
                    applyDotDamage(consumable, g(target, 1L), friendlyStrengths, "Friendly");
                }
            }
        }
        return null;
    }

    // py: battle_engine.py:177 consume_consumables
    public static Object consumeConsumables(Object activeConsumables) {
        List<Object> ac = asList(activeConsumables);
        List<Object> nw = new ArrayList<>();
        for (Object e : ac) {
            List<Object> u = unpack(e, 3);
            if (Py.gt(u.get(2), 1L)) nw.add(tup(u.get(0), u.get(1), Py.sub(u.get(2), 1L)));
        }
        ac.clear();
        ac.addAll(nw);
        return null;
    }

    // py: battle_engine.py:183 is_consumable_for_turn
    public static Object isConsumableForTurn(Object target, Object playerTurn) {
        boolean a = eq(g(target, 0L), "ally") && t(playerTurn);
        if (a) return Boolean.TRUE;
        boolean b = Py.contains(Py.list("enemy", "AI"), g(target, 0L)) && !t(playerTurn);
        return b;
    }

    // py: battle_engine.py:187 apply_dot_damage
    public static Object applyDotDamage(Object consumable, Object selectedUnit, Object strengths, Object targetDescription) {
        long dotDamage = Py.asLong(g(g(consumable, "consumable"), "-dot", "0"));
        if (dotDamage != 0) {
            if (Py.gt(g(strengths, selectedUnit), 0L)) {
                set(strengths, selectedUnit, Py.sub(g(strengths, selectedUnit), dotDamage));
                if (Py.le(g(strengths, selectedUnit), 0L)) {
                    set(strengths, selectedUnit, 0L);
                }
            }
        }
        return null;
    }

    // py: battle_engine.py:200 handle_loss
    public static Object handleLoss(Object friendlyStrengths) {
        if (eq(sum(friendlyStrengths), 0L)) {
            Object context = BattlePause.currentBattleContext();
            boolean survival = context != null && eq(g(context, "kind", null), "survival");
            // a lost survival wave can still be continued (continueGame): keep what the continue needs
            BattlePause.finishBattle(context, survival);
            if (survival && t(g(sess(), "survival", null))) {
                set(g(sess(), "survival"), "lost", Boolean.TRUE); // the client can still pay to continue the wave (continueGame)
            }
            sess().put("battle", null);
        }
        return null;
    }

    // py: battle_engine.py:206 handle_win
    public static Object handleWin(Object baddieStrengths, Object meta, Object params, Object friendlies, Object friendlyStrengths) {
        if (eq(sum(baddieStrengths), 0L)) {
            PyDict session = sess();
            session.put("last_battle", g(session, "battle"));

            Object replayingObj = g(g(g(session, "battle"), 3L), "replaying");
            boolean replaying = t(replayingObj);
            Object battleIsland = g(g(g(session, "battle"), 3L), "island");

            QuestEngine.handleQuestProgress(meta, QuestEngine.allLambda(QuestEngine.progressAction("fight"),
                    QuestEngine.progressParameterImplies("_fleetname", g(params, "target", null))));
            List<Object> ci = asList(getCurrentIsland(params));
            Object mapName = ci.get(0), currentIsland = ci.get(1), mapItem = ci.get(2);

            if (replaying) currentIsland = battleIsland;
            if (currentIsland != null) {
                QuestEngine.handleQuestProgress(meta, QuestEngine.allLambda(QuestEngine.progressAction("islandWin"),
                        QuestEngine.progressParameterEquals("_island", Py.str(currentIsland))));
                final Object rewardMultiplier = getRewardMultiplier();
                final long combatReplayRewardMinimum = 100;

                PyFn modifier;
                if (replaying) {
                    modifier = args -> {
                        Object a = args[0];
                        Object v;
                        if (Py.le(a, combatReplayRewardMinimum)) v = Py.mul(a, rewardMultiplier);
                        else {
                            Object x = Py.mul(a, rewardMultiplier);
                            v = Py.gt(combatReplayRewardMinimum, x) ? (Object) combatReplayRewardMinimum : x;
                        }
                        return ceil(v);
                    };
                } else {
                    modifier = args -> args[0];
                }
                PyFn itemModifier = replaying ? (args -> (Object) 0L) : (args -> args[0]);
                Object island = g(g(mapItem, "island"), currentIsland);
                QuestEngine.doRewards("Campaign", g(island, "reward", null), meta, modifier, itemModifier);
                if (!replaying) {
                    QuestEngine.doRewards("Liberty Bond", Py.dict("_type", "item", "_item", "xk01", "_count", "1"), meta);
                }

                if (!replaying) {
                    Object nextIslandId = g(g(g(mapItem, "island"), currentIsland), "-unlocks", null);
                    if (nextIslandId != null) {
                        setActiveIslandByMap(mapName, Py.asLong(nextIslandId));
                    } else {
                        setActiveIslandByMap(mapName, Py.len(g(mapItem, "island")));
                    }
                }
                Object tokensBefore = getMinIslandMasteryFromBattle();
                incrementMastery();
                Object tokensAfter = getMinIslandMasteryFromBattle();
                if (Py.gt(tokensAfter, tokensBefore)) {
                    QuestEngine.doRewards("Mastery Token", Py.dict("_type", "item", "_item", "VTK", "_count", "1"), meta);
                }

            } else if (Py.contains(params, "attackHostId")) {
                invasionComplete(g(params, "attackHostId"), params, friendlies, friendlyStrengths);
            } else if (eq(g(params, "target", null), "FleetName")) {
                Object fn = g(fleets(), "FleetName");
                if (t(g(fn, "invaded_uid", null))) {
                    neighborRepelled(g(fleets(), "FleetName"));
                } else if (eq(g(g(fleets(), "FleetName"), "status"), 4096L)) {
                    // survival won
                } else {
                    del(g(g(userObject(), "pvp"), "invaders"), Py.add("u", g(g(fleets(), "FleetName"), "uid")));
                }
            } else if (eq(g(params, "name", null), "FleetName")) {
                List<Object> fe = findNamedFleet();
                Object enemyFleet = fe.get(1);
                if (t(g(enemyFleet, "invader"))) {
                    if (t(g(enemyFleet, "invaded_uid", null))) {
                        neighborRepelled(enemyFleet);
                    } else if (eq(g(g(fleets(), "FleetName"), "status"), 4096L)) {
                        // survival with consumable won
                    } else {
                        del(g(g(userObject(), "pvp"), "invaders"), Py.add("u", g(enemyFleet, "uid")));
                    }
                } else {
                    invasionComplete(g(enemyFleet, "uid"), params, friendlies, friendlyStrengths);
                }
            }
            Object context = BattlePause.currentBattleContext();
            Object survival = g(session, "survival", null);
            if (context != null && eq(g(context, "kind", null), "survival") && t(survival)) {
                set(survival, "wave_won", Boolean.TRUE); // the client asks for the next wave (loadSurvivalMode without a set)
                if (Py.ge(g(survival, "wave"), BattlePause.survivalLastWave())) {
                    BattlePause.finishBattle(context);
                    session.put("survival", null);
                }
            } else {
                BattlePause.finishBattle(context);
            }
            session.put("battle", null);
        }
        return null;
    }

    // py: battle_engine.py:280 neighbor_repelled
    public static Object neighborRepelled(Object enemyFleet) {
        PyList matches = new PyList();
        for (Object save : asList(SaveEngine.getSaves()))
            if (Py.str(g(g(g(g(save, "user_object"), "userInfo"), "player"), "uid")).equals(Py.str(g(enemyFleet, "invaded_uid", null))))
                matches.add(save);
        Object save = unpack(matches, 1).get(0);
        Object invader = g(g(g(g(save, "user_object"), "pvp"), "invaders"), "u" + Py.str(g(enemyFleet, "uid", null)));
        set(invader, "dID", GameSettings.getZid());
        SaveEngine.storeSession(save);
        return null;
    }

    // py: battle_engine.py:287 invasion_complete
    public static Object invasionComplete(Object enemyFleetUid, Object params, Object friendlies, Object friendlyStrengths) {
        PyList matches = new PyList();
        for (Object save : asList(SaveEngine.getSaves()))
            if (Py.str(g(g(g(g(save, "user_object"), "userInfo"), "player"), "uid")).equals(Py.str(enemyFleetUid)))
                matches.add(save);
        Object save = unpack(matches, 1).get(0);
        Object invaders = g(g(g(save, "user_object"), "pvp"), "invaders");
        set(g(invaders, "u" + Py.str(GameSettings.getZid())), "status", 2L);
        PyList fleet = new PyList();
        for (Object i : asList(getAliveUnitIndex(friendlyStrengths)))
            fleet.add(formatPlayerFleet(g(g(friendlies, i), "-code")));
        set(g(invaders, "u" + Py.str(GameSettings.getZid())), "attacker_fleet", fleet);
        SaveEngine.storeSession(save);
        return null;
    }

    // py: battle_engine.py:295 cancel_unstarted_invasions
    public static Object cancelUnstartedInvasions() {
        for (Object save : asList(SaveEngine.getSaves())) {
            Object invaders = g(g(g(save, "user_object"), "pvp"), "invaders");
            Object entry = g(invaders, "u" + Py.str(GameSettings.getZid()), new PyDict());
            if (eq(g(entry, "status", null), 1L)) {
                del(invaders, "u" + Py.str(GameSettings.getZid()));
                SaveEngine.storeSession(save);
            }
        }
        return null;
    }

    // py: battle_engine.py:302 get_next_fleet
    public static Object getNextFleet(Object fleetName) {
        return g(fleets(), getNextFleetName(fleetName));
    }

    // py: battle_engine.py save_unit_code
    /** The code a battle unit has in the save. The parts of the player's Titan fight under a code for the side they are on
     *  (left arm PT10, right arm PT20) and are both the same part in the inventory and the research (PT60), which the
     *  settings call their template (MegaUnitUtils.getMegaUnitTemplateCode). */
    public static Object saveUnitCode(Object code) {
        Object item = lookup(code);
        Object unit = item == null ? null : g(item, "unit", null);
        return t(unit) ? g(unit, "template", code) : code;
    }

    // py: battle_engine.py unit_research
    public static Object unitResearch(Object code) {
        Object upgrades = g(g(g(g(userObject(), "userInfo"), "world"), "research"), saveUnitCode(code), null);
        return t(upgrades) ? upgrades : new PyList();
    }

    private static Object researchUpgrades(Object friendlies, Object playerUnitId) {
        return unitResearch(g(g(friendlies, playerUnitId), "-code"));
    }

    // py: battle_engine.py:306 handle_damage_upgrades
    public static Object handleDamageUpgrades(Object damage, Object friendlies, Object playerUnitId) {
        Object upgrades = researchUpgrades(friendlies, playerUnitId);
        for (Object upgrade : asList(upgrades)) {
            Object upgradeItem = lookup(upgrade);
            Object modDamage = g(g(upgradeItem, "modifier"), "-damage", null);
            if (t(modDamage)) {
                if (t(g(g(upgradeItem, "modifier"), "-percent", null))) {
                    damage = Py.mul(damage, Py.add(1L, Py.asDouble(modDamage) / 100));
                } else {
                    damage = Py.add(damage, Py.asLong(modDamage));
                }
            }
        }
        return damage;
    }

    // py: battle_engine.py:322 handle_accurancy_upgrades
    public static Object handleAccurancyUpgrades(Object crit, Object direct, Object friendlies, Object playerUnitId) {
        Object upgrades = researchUpgrades(friendlies, playerUnitId);
        for (Object upgrade : asList(upgrades)) {
            Object upgradeItem = lookup(upgrade);
            Object modAccuracy = g(g(upgradeItem, "modifier"), "-accuracy", null);
            if (t(modAccuracy)) {
                crit = Py.sub(crit, Py.asDouble(modAccuracy) / 100);
                direct = Py.sub(direct, Py.asDouble(modAccuracy) / 100);
            }
        }
        return tup(crit, direct);
    }

    // py: battle_engine.py:336 handle_strength_upgrades
    public static Object handleStrengthUpgrades(Object strength, Object unit) {
        Object upgrades = unitResearch(g(unit, "-code"));
        for (Object upgrade : asList(upgrades)) {
            Object upgradeItem = lookup(upgrade);
            Object modDamage = g(g(upgradeItem, "modifier"), "-strength", null);
            if (t(modDamage)) {
                if (t(g(g(upgradeItem, "modifier"), "-percent", null))) {
                    strength = Py.mul(strength, Py.add(1L, Py.asDouble(modDamage) / 100));
                } else {
                    strength = Py.add(strength, Py.asLong(modDamage));
                }
            }
        }
        return strength;
    }

    // py: battle_engine.py:352 handle_shield_upgrades
    public static Object handleShieldUpgrades(Object friendlies, Object playerUnitId) {
        Object upgrades = researchUpgrades(friendlies, playerUnitId);
        for (Object upgrade : asList(upgrades)) {
            Object upgradeItem = lookup(upgrade);
            Object modShield = g(g(upgradeItem, "modifier"), "-shields", null);
            if (t(modShield)) return Boolean.TRUE;
        }
        return Boolean.FALSE;
    }

    // py: battle_engine.py:363 init_battle
    public static Object initBattle(Object params) {
        PyDict session = sess();
        PyDict gctx = Ctx.g();
        gctx.put("friendly_fleet", null); // the session fleet the friendlies come from (None: a quest's own units)
        Object friendlies = null, baddies = null;
        if (!Py.contains(params, "target")) {
            Object fleetOrName = t(g(params, "fleet")) ? g(params, "fleet") : g(params, "name");
            if (eq(g(params, "name", null), "AI")) {
                if (g(params, "map") != null) {
                    Object context = BattlePause.currentBattleContext();
                    Object friendliesFleetName, baddiesFleetName;
                    if (context != null && Py.contains(fleets(), g(context, "player_fleet", null)) && Py.contains(fleets(), g(context, "enemy_fleet", null))) {
                        friendliesFleetName = g(context, "player_fleet");
                        baddiesFleetName = g(context, "enemy_fleet");
                    } else {
                        Object futureEnemyFleet = getNewEnemyFleetName();
                        friendliesFleetName = getPreviousFleetName(getPreviousFleetName(getPreviousFleetName(futureEnemyFleet)));
                        baddiesFleetName = getPreviousFleetName(getPreviousFleetName(futureEnemyFleet));
                    }
                    if (!Py.contains(fleets(), friendliesFleetName) || !Py.contains(fleets(), baddiesFleetName)) {
                        throw new StaleBattleReference(
                                "AI consumable cast: computed fleet names " + Py.repr(friendliesFleetName) + "/"
                                + Py.repr(baddiesFleetName) + " not in session (fleet-numbering mismatch, "
                                + "e.g. battle fleet " + Py.repr(g(params, "fleet", null)) + " uses a different sequence)");
                    }
                    gctx.put("friendly_fleet", friendliesFleetName);
                    friendlies = unitsFromStrings(g(fleets(), friendliesFleetName));
                    baddies = unitsFromCounts(g(fleets(), baddiesFleetName));
                } else {
                    Object enemyFleet = findNamedFleet().get(1);
                    eq(g(enemyFleet, "status"), 4096L);
                    PyList b = new PyList();
                    for (Object baddy : asList(g(enemyFleet, "units"))) b.add(lookup(splitFirst(baddy)));
                    baddies = b;
                    gctx.put("friendly_fleet", battlePlayerFleetName());
                    friendlies = unitsFromStrings(g(fleets(), gctx.get("friendly_fleet")));
                }
            } else if (eq(g(params, "name"), "FleetName")) {
                Object enemyFleet = findNamedFleet().get(1);
                PyList b = new PyList();
                for (Object baddy : asList(g(enemyFleet, "units"))) b.add(lookup(splitFirst(baddy)));
                baddies = b;
                gctx.put("friendly_fleet", battlePlayerFleetName());
                friendlies = unitsFromStrings(g(fleets(), gctx.get("friendly_fleet")));
            } else if (Py.contains(fleets(), fleetOrName) && isStr(g(simpleList(g(fleets(), fleetOrName)), 0L))) {
                gctx.put("friendly_fleet", fleetOrName);
                friendlies = unitsFromStrings(g(fleets(), fleetOrName));
                if (!Py.contains(fleets(), getNextFleetName(fleetOrName))) {
                    baddies = unitsFromSubFleetUnits(g(fleets(), "FleetName"));
                } else {
                    baddies = unitsFromCounts(g(fleets(), getNextFleetName(fleetOrName)));
                }
            } else if (Py.contains(fleets(), fleetOrName)) {
                baddies = unitsFromCounts(g(fleets(), fleetOrName));
                gctx.put("friendly_fleet", getPreviousFleetName(fleetOrName));
                friendlies = unitsFromStrings(g(fleets(), gctx.get("friendly_fleet")));
            } else {
                PyList openQuests = new PyList();
                for (Object e : asList(g(session, "quests")))
                    if (eq(g(e, "complete"), Boolean.FALSE)) openQuests.add(g(e, "name"));
                Object task = null;
                friendlies = null;
                for (Object q : openQuests) {
                    Object quest = QuestEngine.lookupQuest(q);
                    Object tasks = QuestEngine.getTasks(quest);
                    PyList matching = new PyList();
                    for (Object tk : asList(tasks))
                        if (eq(g(tk, "_action"), "fight") && eq(g(tk, "_fleetname", null), g(params, "fleet")))
                            matching.add(tk);
                    if (!matching.isEmpty()) {
                        task = matching.get(0);
                        gctx.put("friendly_fleet", getFriendlyByAllyFleet(g(params, "name")));
                        friendlies = unitsFromStrings(g(fleets(), gctx.get("friendly_fleet")));
                        break;
                    }
                }

                if (task == null) {
                    throw new StaleBattleReference(
                            "No open quest fight-task matches fleet " + Py.repr(g(params, "fleet", null)));
                }

                Object enemyFleet = lookup(g(task, "_item"));
                PyList b = new PyList();
                for (Object slot : asList(simpleList(g(enemyFleet, "baddie")))) b.add(lookup(g(slot, "-item")));
                baddies = b;
                if (!t(friendlies)) {
                    friendlies = unitsFromTaskFleet(task);
                }
            }
        } else if (((String) g(params, "target")).startsWith("fleet")) {
            if (!Py.contains(fleets(), g(params, "target")) || !Py.contains(fleets(), g(params, "fleet"))) {
                throw new StaleBattleReference(
                        "Fleet " + Py.repr(g(params, "target", null)) + " or " + Py.repr(g(params, "fleet", null)) + " no longer in session");
            }
            baddies = unitsFromCounts(g(fleets(), g(params, "target")));
            gctx.put("friendly_fleet", g(params, "fleet"));
            friendlies = unitsFromStrings(g(fleets(), g(params, "fleet")));
        } else if (eq(g(params, "target"), "FleetName")) {
            baddies = unitsFromSubFleetUnits(g(fleets(), "FleetName"));
            gctx.put("friendly_fleet", g(params, "fleet"));
            friendlies = unitsFromStrings(g(fleets(), g(params, "fleet")));
        } else {
            PyList openQuests = new PyList();
            for (Object e : asList(g(session, "quests")))
                if (eq(g(e, "complete"), Boolean.FALSE)) openQuests.add(g(e, "name"));
            Object task = null;
            friendlies = null;
            for (Object q : openQuests) {
                Object quest = QuestEngine.lookupQuest(q);
                Object tasks = QuestEngine.getTasks(quest);
                PyList tl = new PyList();
                for (Object tk : asList(tasks))
                    if (eq(g(tk, "_action"), "fight") && eq(g(tk, "_fleetname", null), g(params, "target")))
                        tl.add(tk);
                task = tl;
                if (!tl.isEmpty()) {
                    task = tl.get(0);
                    gctx.put("friendly_fleet", g(params, "fleet"));
                    friendlies = unitsFromStrings(g(fleets(), g(params, "fleet")));
                    break;
                }
            }

            if (!t(task)) {
                Object quest = QuestEngine.lookupQuest(g(params, "target"));
                Object tasks = QuestEngine.getTasks(quest);
                PyList tl = new PyList();
                for (Object tk : asList(tasks)) if (eq(g(tk, "_action"), "fight")) tl.add(tk);
                task = unpack(tl, 1).get(0);
            }

            Object enemyFleet = lookup(g(task, "_item"));
            PyList b = new PyList();
            for (Object slot : asList(simpleList(g(enemyFleet, "baddie")))) b.add(lookup(g(slot, "-item")));
            baddies = b;
            if (!t(friendlies)) {
                friendlies = unitsFromTaskFleet(task);
            }
        }

        Object friendlyStrengths, baddieStrengths, activeConsumables;
        if (!hasBattle().equals(Boolean.TRUE) || (g(g(session, "battle"), 0L) == null && g(g(session, "battle"), 1L) == null && g(g(session, "battle"), 2L) == null)) {
            PyList bs = new PyList();
            for (Object baddie : asList(baddies)) bs.add(getUnitMaxStrength(baddie, false, params));
            baddieStrengths = bs;
            PyList fs = new PyList();
            for (Object friendly : asList(friendlies)) fs.add(getUnitMaxStrength(friendly, true));
            friendlyStrengths = fs;
            activeConsumables = new PyList();
            defenseshieldUpgradeActivate(friendlies, activeConsumables);
            Object ctx = !hasBattle().equals(Boolean.TRUE) ? newBattleContext(null, null, Boolean.FALSE) : g(g(session, "battle"), 3L);
            session.put("battle", tup(friendlyStrengths, baddieStrengths, activeConsumables, ctx));
        } else {
            List<Object> u = unpack(g(session, "battle"), 4);
            friendlyStrengths = u.get(0);
            baddieStrengths = u.get(1);
            activeConsumables = u.get(2);
            Object battleContext = u.get(3);
            if (baddieStrengths == null) { // survival mode
                PyList bs = new PyList();
                for (Object baddie : asList(baddies)) bs.add(getUnitMaxStrength(baddie, false, params));
                baddieStrengths = bs;
                List<Object> ac = asList(activeConsumables);
                List<Object> nw = new ArrayList<>();
                for (Object e : ac) {
                    List<Object> x = unpack(e, 3);
                    if (eq(g(x.get(1), 0L), "ally")) nw.add(tup(x.get(0), x.get(1), x.get(2)));
                }
                ac.clear();
                ac.addAll(nw);
                session.put("battle", tup(friendlyStrengths, baddieStrengths, activeConsumables, battleContext));
            }
        }
        return Py.list(friendlies, friendlyStrengths, baddies, baddieStrengths, activeConsumables);
    }

    /** [lookup(friendly[1:]) for friendly, count in task["fleet"].items() for i in range(int(count))] */
    private static PyList unitsFromTaskFleet(Object task) {
        PyList out = new PyList();
        for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) g(task, "fleet")).entrySet())) {
            long n = Py.asLong(e.getValue());
            for (long i = 0; i < n; i++) out.add(lookup(Py.slice(e.getKey(), 1L, null)));
        }
        return out;
    }

    /** BattleContext(map_name=..., island=..., replaying=...) as PyDict (msgspec Struct, tag=True). */
    public static PyDict newBattleContext(Object mapName, Object island, Object replaying) {
        return BattlePause.battleContext(mapName, island, replaying, null, null, null);
    }

    // py: battle_engine.py battle_player_fleet_name
    public static Object battlePlayerFleetName() {
        Object context = BattlePause.currentBattleContext();
        if (context != null && Py.contains(fleets(), g(context, "player_fleet", null))) return g(context, "player_fleet");
        return getLastFleetName();
    }

    private static Object shiftFleetName(Object name, long delta) {
        String n = (String) name;
        int u = n.indexOf('_');
        if (u < 0) throw PyException.valueError("substring not found");
        String head = n.length() >= 5 ? n.substring(0, 5) : n;
        String num = u > 5 ? n.substring(5, u) : "";
        return head + Py.str(Py.asLong(num) + delta) + n.substring(u);
    }

    // py: battle_engine.py:507 get_previous_fleet_name
    public static Object getPreviousFleetName(Object name) { return shiftFleetName(name, -1); }

    // py: battle_engine.py:512 get_next_fleet_name
    public static Object getNextFleetName(Object name) { return shiftFleetName(name, 1); }

    // py: battle_engine.py:517 get_last_fleet_name
    public static Object getLastFleetName() {
        long i = 0;
        String fleetName = "fleet1_" + Py.str(GameSettings.getZid());
        while (Py.contains(fleets(), fleetName) || Py.contains(fleets(), "fleet" + (i + 1) + "_" + Py.str(GameSettings.getZid()))) {
            i += 1;
            fleetName = "fleet" + i + "_" + Py.str(GameSettings.getZid());
        }
        return "fleet" + (i - 1) + "_" + Py.str(GameSettings.getZid());
    }

    // py: battle_engine.py:526 get_friendly_by_ally_fleet
    public static Object getFriendlyByAllyFleet(Object name) {
        PyList out = new PyList();
        for (Object fleet : new ArrayList<>(((Map<?, ?>) fleets()).keySet()))
            if (((String) fleet).startsWith("ally_") && Py.contains(g(fleets(), fleet), name))
                out.add(Py.slice(fleet, 5L, null));
        return Py.getItem(out, 0);
    }

    // py: battle_engine.py:531 decode_unit_count_list
    public static Object decodeUnitCountList(Object rawUnits) {
        PyList out = new PyList();
        for (Object sub : asList(simpleList(rawUnits)))
            for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) sub).entrySet())) {
                long n = Py.asLong(e.getValue());
                for (long i = 0; i < n; i++) out.add(Py.slice(e.getKey(), 1L, null));
            }
        return out;
    }

    // py: battle_engine.py:538 encode_unit_string
    public static Object encodeUnitString(Object code) { return encodeUnitString(code, "", ""); }
    public static Object encodeUnitString(Object code, Object hp) { return encodeUnitString(code, hp, ""); }
    public static Object encodeUnitString(Object code, Object hp, Object shield) {
        return Py.str(code) + "," + Py.str(hp) + "," + Py.str(shield) + ",,";
    }

    // py: battle_engine.py:542 encode_unit_strings
    public static Object encodeUnitStrings(Object codes) {
        PyList out = new PyList();
        for (Object c : asList(codes)) out.add(encodeUnitString(c));
        return out;
    }

    // py: battle_engine.py:546 decode_unit_string
    public static Object decodeUnitString(Object unitString) { return splitFirst(unitString); }

    // py: battle_engine.py:550 decode_unit_strings
    public static Object decodeUnitStrings(Object unitStrings) {
        PyList out = new PyList();
        for (Object s : asList(unitStrings)) out.add(decodeUnitString(s));
        return out;
    }

    // py: battle_engine.py:554 unit_roll
    public static Object unitRoll(Object attackerWeak, Object defenderWeak) {
        if (t(attackerWeak)) return -2L;
        else if (t(defenderWeak)) return 2L;
        else return rollRandomBetween(0L, 1L);
    }

    // py: battle_engine.py:563 get_hit_value
    public static Object getHitValue(Object type, Object defenderType) {
        Object grade = getCombatChainGrade(type, defenderType);
        PyList matches = new PyList();
        for (Object e : asList(g(g(g(GameSettings.gameSettings, "settings"), "combatHitValues"), "value")))
            if (eq(g(e, "-type"), grade)) matches.add(e);
        Object value = unpack(matches, 1).get(0);
        return tup(Py.asDouble(g(value, "-critical")), Py.asDouble(g(value, "-direct")));
    }

    // py: battle_engine.py:571 get_combat_chain_grade
    public static Object getCombatChainGrade(Object type, Object defenderType) {
        PyList matches = new PyList();
        for (Object e : asList(g(g(g(GameSettings.gameSettings, "settings"), "combatChain"), "chain")))
            if (eq(g(e, "-type"), type)) matches.add(e);
        Object chain = unpack(matches, 1).get(0);
        String grade;
        if (Py.contains(Py.list((Object[]) ((String) g(chain, "-great", "")).split(",", -1)), defenderType)) grade = "great";
        else if (Py.contains(Py.list((Object[]) ((String) g(chain, "-poor", "")).split(",", -1)), defenderType)) grade = "poor";
        else grade = "good";
        return grade;
    }

    // py: battle_engine.py:583 get_hit_chance
    public static Object getHitChance(Object attacker, Object defender) {
        String grade = (String) getCombatChainGrade(getUnitType(attacker), getUnitType(defender));
        switch (grade) {
            case "poor": return 0L;
            case "good": return 1L;
            default: return 2L;
        }
    }

    // py: battle_engine.py:591 spawn_fleet
    public static Object spawnFleet(Object params) {
        PyDict meta = new PyDict();
        Object quest = QuestEngine.lookupQuest(g(params, "code"));
        Object tasks = QuestEngine.getTasks(quest);
        PyList matches = new PyList();
        for (Object tk : asList(tasks))
            if (eq(g(tk, "_action"), "fight") && (!Py.contains(tk, "_fleetname") || eq(g(tk, "_fleetname"), g(params, "fleet"))))
                matches.add(tk);
        Object task = unpack(matches, 1).get(0);

        Object location = g(task, "_spawnLocation", null);
        if (!t(location)) {
            registerRandomFleet(null); // reserves fleet names
        } else {
            meta.put("newPVE", Py.dict("status", 2L, "pos", location, "villain", g(task, "_pveVillain"), "quest", g(params, "code")));
        }
        return Py.dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: battle_engine.py:625 next_campaign_response
    public static Object nextCampaignResponse(Object params) {
        PyDict session = sess();
        PyDict meta = Py.dict("newPVE", 0L);

        List<Object> ci = asList(getCurrentIsland(params));
        Object mapName = ci.get(0), island = ci.get(1), mapItem = ci.get(2);

        if (island == null) island = 0L;

        PyDict resp = Py.dict("errorType", 0L, "userId", 1L, "metadata", meta,
                "data", Py.dict("map", g(params, "map"), "island", island));

        if (!session.containsKey("fleets")) session.put("fleets", new PyDict());

        Object enemyFleet = g(g(g(mapItem, "island"), island), "fleet");
        Object fleetName = getNewEnemyFleetName();

        boolean replaying = Py.contains(params, "index") && Py.gt(g(params, "index"), -1L);

        Object mastery = getIslandMastery(g(params, "map"), island);
        if (Py.gt(mastery, 0L)) {
            enemyFleet = getMasteryUnits(enemyFleet, mastery);
        }

        set(g(session, "fleets"), fleetName, enemyFleet);

        PyDict battleContext = BattlePause.battleContext(g(params, "map"), island, replaying, "campaign", null, fleetName);

        BattlePause.pauseCurrentBattle(); // an unfinished battle keeps its own state instead of lending it to this one
        session.put("battle", tup(null, null, null, battleContext));
        return resp;
    }

    // py: battle_engine.py:674 get_mastery_units
    public static Object getMasteryUnits(Object enemyFleet, Object mastery) {
        PyList initialUnits = unitsFromCounts(enemyFleet);

        PyList newUnits = new PyList();
        for (Object unit : initialUnits) {
            PyList proposed = new PyList();
            long top = Py.asLong(g(g(unit, "unit"), "-tier", "1")) + Py.asLong(Py.lt(mastery, 2L) ? mastery : (Object) 2L);
            for (long i = top; i > 0; i--) {
                for (Object e : asList(GameSettings.lookupItemsByTypeAndSubtype("Buildable", g(unit, "-subtype")))) {
                    if (Py.contains(e, "unit")
                            && !Py.contains(g(g(e, "unit"), "-type"), "villain")
                            && !Py.contains(g(g(e, "unit"), "-type"), "mega")
                            && Py.asLong(g(g(e, "unit"), "-tier", "1")) == i
                            && eq(g(unit, "-unitClass"), g(e, "-unitClass"))) {
                        proposed.add(e);
                    }
                }
            }
            proposed.sort((a, b) -> {
                long ta = -Py.asLong(g(g(a, "unit"), "-tier", "1")), tb = -Py.asLong(g(g(b, "unit"), "-tier", "1"));
                if (ta != tb) return ta < tb ? -1 : 1;
                return Py.compare(g(a, "-code"), g(b, "-code"));
            });
            newUnits.add(g(proposed, 0L));
        }
        return recompressUnitFleet(newUnits);
    }

    // py: battle_engine.py:708 increment_mastery
    public static Object incrementMastery() {
        Object campaign = g(g(g(userObject(), "userInfo"), "world"), "campaign");
        if (!Boolean.TRUE.equals(hasBattleContext())) return null;
        Object battleContext = g(g(sess(), "battle"), 3L);
        Object mn = g(battleContext, "map_name");
        if (!Py.contains(g(campaign, "mastery"), mn)) set(g(campaign, "mastery"), mn, 0L);
        long island = Py.asLong(g(battleContext, "island"));
        long cur = Py.asLong(g(g(campaign, "mastery"), mn));
        if (((cur >> (island * 2)) & 3L) != 3L) {
            set(g(campaign, "mastery"), mn, cur + (1L << (island * 2)));
        }
        return null;
    }

    // py: battle_engine.py:721 get_island_mastery_from_battle
    public static Object getIslandMasteryFromBattle() {
        if (!Boolean.TRUE.equals(hasBattleContext()) || !t(g(g(g(sess(), "battle"), 3L), "replaying"))) return 0L;
        Object battleContext = g(g(sess(), "battle"), 3L);
        return getIslandMastery(g(battleContext, "map_name"), g(battleContext, "island"));
    }

    // py: battle_engine.py:729 get_island_mastery
    public static Object getIslandMastery(Object mapName, Object island) {
        long islandMastery = Py.asLong(g(g(g(g(g(userObject(), "userInfo"), "world"), "campaign"), "mastery"), mapName, 0L));
        return (islandMastery >> (Py.asLong(island) * 2)) & 3L;
    }

    // py: battle_engine.py:737 get_min_island_mastery_from_battle
    public static Object getMinIslandMasteryFromBattle() {
        if (!Boolean.TRUE.equals(hasBattleContext()) || !t(g(g(g(sess(), "battle"), 3L), "replaying"))) return 0L;
        Object battleContext = g(g(sess(), "battle"), 3L);
        return getMinIslandMastery(g(battleContext, "map_name"));
    }

    // py: battle_engine.py:745 get_min_island_mastery
    public static Object getMinIslandMastery(Object mapName) {
        long n = Py.len(g(lookup(mapName), "island", new PyList()));
        if (n == 0) throw PyException.valueError("min() arg is an empty sequence");
        long min = Long.MAX_VALUE;
        for (long i = 0; i < n; i++) min = Math.min(min, Py.asLong(getIslandMastery(mapName, i)));
        return min;
    }

    // py: battle_engine.py:749 get_mastery_scalar
    public static Object getMasteryScalar() {
        Object mastery = getIslandMasteryFromBattle();
        return Py.gt(mastery, 0L) ? (Object) Py.add(1L, Py.mul(0.5, Py.sub(mastery, 1L))) : (Object) 1L;
    }

    // py: battle_engine.py:755 recompress_unit_fleet
    public static Object recompressUnitFleet(Object units) {
        PyList unitCodes = new PyList();
        for (Object e : asList(units)) unitCodes.add(g(e, "-code"));
        Object prevUnit = null;
        PyList fleet = Py.list(new PyDict());
        for (Object e : unitCodes) {
            Object last = fleet.get(fleet.size() - 1);
            String key = "-" + Py.str(e);
            if (Py.contains(last, key) && !eq(e, prevUnit)) fleet.add(new PyDict());
            last = fleet.get(fleet.size() - 1);
            set(last, key, Py.str(Py.asLong(g(last, key, "0")) + 1));
            prevUnit = e;
        }
        if (fleet.size() > 1) return fleet;
        return Py.len(fleet.get(0)) > 0 ? fleet.get(0) : "";
    }

    // py: battle_engine.py:767 get_reward_multiplier
    public static Object getRewardMultiplier() {
        if (!Boolean.TRUE.equals(hasBattleContext()) || !t(g(g(g(sess(), "battle"), 3L), "replaying"))) return 1L;

        long combatReplayRewardSpan = 10;

        Object battleContext = g(g(sess(), "battle"), 3L);

        Object leadMap = getLeadMap();
        Object leadMapItem = lookup(leadMap);
        Object leadIslandId = asList(getActiveIslandByMap(leadMap)).get(1);

        Object currentMapItem = lookup(g(battleContext, "map_name"));

        if (!eq(leadMap, g(battleContext, "map_name")) || !eq(leadIslandId, g(battleContext, "island"))) {
            long diff = Py.asLong(g(g(g(leadMapItem, "island"), leadIslandId), "-globalIslandIndex"))
                    - Py.asLong(g(g(g(currentMapItem, "island"), g(battleContext, "island")), "-globalIslandIndex"));
            long factor = combatReplayRewardSpan - Math.min(diff, combatReplayRewardSpan);
            return factor > 0 ? (Object) (factor * (1.0 / combatReplayRewardSpan)) : (Object) 0.01;
        } else {
            return 1L;
        }
    }

    // py: battle_engine.py:789 get_lead_map
    public static Object getLeadMap() {
        String initialMap = "C001";
        Object campaign = g(g(g(userObject(), "userInfo"), "world"), "campaign");
        Object leadMap = initialMap;
        while (true) {
            Object mapItem = lookup(leadMap);
            Object island;
            if (Py.contains(g(campaign, "active"), leadMap)) island = asList(getActiveIslandByMap(leadMap)).get(1);
            else island = 0L;
            if (Py.lt(island, Py.len(g(mapItem, "island", new PyList())))) return leadMap;
            if (!Py.contains(mapItem, "-unlocks")) return initialMap;
            leadMap = g(mapItem, "-unlocks");
        }
    }

    // py: battle_engine.py:805 register_fleetname_fleet
    public static Object registerFleetnameFleet(Object enemyFleet) {
        set(fleets(), "FleetName", enemyFleet);
        return null;
    }

    // py: battle_engine.py:810 register_random_fleet
    public static Object registerRandomFleet(Object fleet) {
        PyDict session = sess();
        if (!session.containsKey("fleets")) session.put("fleets", new PyDict());
        Object enemyFleet = fleet;
        Object fleetName = getNewEnemyFleetName();
        set(g(session, "fleets"), fleetName, enemyFleet);
        return null;
    }

    // py: battle_engine.py:821 get_new_enemy_fleet_name
    public static Object getNewEnemyFleetName() {
        long i = 1;
        String fleetName = "fleet1_" + Py.str(GameSettings.getZid());
        while (Py.contains(fleets(), fleetName)) {
            i += 2;
            fleetName = "fleet" + i + "_" + Py.str(GameSettings.getZid());
        }
        return fleetName;
    }

    /** float(x): numbers and numeric strings */
    private static double pyFloat(Object o) {
        if (o instanceof String) return Double.parseDouble(((String) o).trim());
        return Py.asDouble(o);
    }

    // py: battle_engine.py:869 assign_consumable_response
    public static Object assignConsumableResponse(Object params) {
        BattlePause.activateBattleFor(params);
        List<Object> init = asList(initBattle(params));
        Object friendlies = init.get(0), friendlyStrengths = init.get(1), baddies = init.get(2),
                baddieStrengths = init.get(3), activeConsumables = init.get(4);
        PyList strengthsBefore = new PyList(asList(friendlyStrengths));
        PyDict meta = Py.dict("newPVE", 0L);
        boolean targeted = false;
        boolean enemyTurn = false;
        boolean castingAi = false;

        Object consumables = consumableItems();
        Object selectedConsumable;
        if (eq(g(params, "code"), "A0A")) {   // Ally / merc
            Object playerFleet = g(Ctx.g(), "friendly_fleet", null); // params['fleet'] is the fleet the power-up targets
            if (t(playerFleet) && t(g(params, "name", null))) { // a page load must not give the ally's power-up back
                PyDict fleetInfo = (PyDict) sess().computeIfAbsent("fleet_info", k -> new PyDict());
                PyDict info = (PyDict) fleetInfo.computeIfAbsent(playerFleet, k -> new PyDict());
                PyList usedAllies = (PyList) info.computeIfAbsent("used_allies", k -> new PyList());
                if (!Py.contains(usedAllies, g(params, "name"))) usedAllies.add(g(params, "name"));
            }
            boolean damaged = false;
            {
                List<Object> fl = asList(friendlies), fsl = asList(friendlyStrengths);
                int n = Math.min(fl.size(), fsl.size());
                for (int i = 0; i < n; i++) {
                    boolean d = Py.lt(fsl.get(i), getUnitMaxStrength(fl.get(i), true));
                    damaged = damaged || d;
                }
            }
            Object level;
            if (eq(g(params, "name", null), "-1")) {
                level = Py.add(g(player(), "level"), 5L);  // steele = player level + 5
            } else {
                level = 6L;
                Object nm = g(params, "name", "0");
                if (Character.isLetter(((String) Py.getItem(nm, 0)).codePointAt(0))) {
                    Object merc = lookup(g(params, "name"));
                    level = Py.asLong(g(merc, "level"));
                } else {
                    for (Object neighbor : asList(g(userObject(), "neighbors"))) {
                        if (eq(g(neighbor, "uid"), Py.asLong(g(params, "name", "0")))) {
                            level = g(neighbor, "level");
                        }
                    }
                }
            }
            PyList validConsumables = new PyList();
            for (Object c : asList(consumables)) {
                Object cc;
                if (Py.contains(c, "-secondary")) continue;
                if (!Py.le(Py.asLong(g(c, "requiredLevel", "0")), level)) continue;
                cc = g(c, "consumable");
                boolean ok = damaged || eq(g(cc, "-target", null), "enemy") || eq(g(cc, "-target", null), "enemy")
                        || Py.asLong(g(cc, "-di", "0")) >= 0;
                if (!ok) continue;
                if (Py.contains(c, "requiredDate")) continue;
                if (eq(g(cc, "-allypower", "true"), "false")) continue;
                validConsumables.add(c);
            }

            if (eq(g(player(), "tutorialProgress"), "tut_step_krunsch1AllyUsed")) {
                // only one occurrence of fixed allyConsumable uses an N04
                validConsumables = Py.list(lookup("N04"));
            }
            Object selectedRandomConsumableRoll = rollRandomBetween(0L, Py.len(validConsumables) - 1);

            long selectedRandomConsumable = jsRound(selectedRandomConsumableRoll); // required roll fixed allyconsumable in tutorialstep
            selectedConsumable = Py.getItem(validConsumables, selectedRandomConsumable);
            QuestEngine.handleQuestProgress(meta, QuestEngine.progressUseAOAConsumable(selectedConsumable));
        } else if (eq(g(params, "name", null), "AI")) {
            PyList secondaries = new PyList();
            List<Object> bl = asList(baddies);
            for (int i = 0; i < bl.size(); i++) {
                Object sec = getUnitSecondary(bl.get(i));
                if (sec != null && !Boolean.TRUE.equals(isStunned(tup("enemy", (long) i), activeConsumables))) secondaries.add(sec);
            }
            if (secondaries.isEmpty()) {
                throw new PyException("Exception", "('ERROR: no secondary', " + Py.repr(secondaries) + ")");
            }

            selectedConsumable = lookup(secondaries.get(0));
            enemyTurn = true;

            Object castChance = rollRandomFloat();
            double castPercent = Py.asDouble(g(g(selectedConsumable, "consumable"), "-castpercent"));

            selectedConsumable = null; // second targeted call will be made

            castingAi = Py.lt(castChance, castPercent);
        } else {
            selectedConsumable = lookup(g(params, "code"));
            targeted = true;
            enemyTurn = Boolean.TRUE.equals(isAffectedByConsumable(tup("AI", null), Py.dict("consumable", new PyDict()), activeConsumables));
            QuestEngine.handleQuestProgress(meta, QuestEngine.progressUseGeneralConsumable(selectedConsumable, enemyTurn));
        }

        if (selectedConsumable != null) {
            Object cons = g(selectedConsumable, "consumable");
            Object target;
            Object allyTarget = null;
            if (eq(g(params, "code"), "A0A")) {
                // The client picks the random target of an ally/merc power-up before the power-up does any damage, also
                // for powers that hit every unit (BattleAllyConsumable.createEffect). Rolling it later, or not at all
                // when the power-up killed every unit, leaves the server's random seeds one roll behind the client's,
                // and the next battle goes out of sync ("TResolveBattle: unit strength out of sync").
                boolean targetsEnemy = eq(g(cons, "-target", null), "enemy");
                boolean heals = !targetsEnemy && pyFloat(g(cons, "-di", "0")) < 0;
                if (targetsEnemy) {
                    allyTarget = getRandomLiveUnitIndex(baddieStrengths, baddies, false, false, params);
                } else {
                    allyTarget = getRandomLiveUnitIndex(friendlyStrengths, friendlies, true, heals, params);
                }
            }
            if (!eq(g(cons, "-type", null), "all")) {
                if (eq(g(cons, "-target", null), "enemy") ^ enemyTurn) {
                    List<Object> liveBaddiesIndex = asList(getAliveUnitIndex(baddieStrengths));
                    Object targetedBaddie;
                    if (targeted) {
                        targetedBaddie = Py.asLong(g(params, "id"));
                    } else if (allyTarget != null) {
                        targetedBaddie = allyTarget;
                    } else {
                        targetedBaddie = liveBaddiesIndex.size() > 1
                                ? Py.getItem(liveBaddiesIndex, jsRound(rollRandomBetween(0L, (long) (liveBaddiesIndex.size() - 1))))
                                : Py.getItem(liveBaddiesIndex, 0);
                    }
                    applyConsumableDirectImpact(meta, selectedConsumable, targetedBaddie, baddies, baddieStrengths, params, Boolean.FALSE, activeConsumables);
                    target = tup("enemy", targetedBaddie);
                } else {
                    List<Object> liveFriendlyIndex = asList(getAliveUnitIndex(friendlyStrengths));
                    Object targetedFriendly;
                    if (targeted) {
                        targetedFriendly = Py.asLong(g(params, "id"));
                    } else if (enemyTurn) {
                        targetedFriendly = null;
                        boolean found = false;
                        List<Object> fsl = asList(friendlyStrengths);
                        for (int i = 0; i < fsl.size(); i++) {
                            if (Py.gt(fsl.get(i), 0L) && !Boolean.TRUE.equals(isAffectedByConsumable(tup("ally", (long) i), selectedConsumable, activeConsumables))) {
                                targetedFriendly = (long) i;
                                found = true;
                                break;
                            }
                        }
                        if (!found) throw new PyException("StopIteration");
                    } else if (allyTarget != null) {
                        targetedFriendly = allyTarget;
                    } else {
                        targetedFriendly = liveFriendlyIndex.size() > 1
                                ? Py.getItem(liveFriendlyIndex, jsRound(rollRandomBetween(0L, (long) (liveFriendlyIndex.size() - 1))))
                                : Py.getItem(liveFriendlyIndex, 0);
                    }
                    applyConsumableDirectImpact(meta, selectedConsumable, targetedFriendly, friendlies, friendlyStrengths, params, Boolean.TRUE, activeConsumables);
                    target = tup("ally", targetedFriendly);
                }
            } else {
                if (eq(g(cons, "-target", null), "enemy") ^ enemyTurn) {
                    for (int i = 0; i < Py.len(baddies); i++)
                        applyConsumableDirectImpact(meta, selectedConsumable, (long) i, baddies, baddieStrengths, params, Boolean.FALSE, activeConsumables);
                    target = tup("enemy", null);
                } else {
                    for (int i = 0; i < Py.len(friendlies); i++)
                        applyConsumableDirectImpact(meta, selectedConsumable, (long) i, friendlies, friendlyStrengths, params, Boolean.TRUE, activeConsumables);
                    target = tup("ally", null);
                }
            }

            if (Py.asLong(g(cons, "-duration", "0")) > 0) {
                asList(activeConsumables).add(tup(selectedConsumable, target, Py.asLong(g(cons, "-duration", "0"))));
            }

            if (eq(g(selectedConsumable, "-name"), "consumable75")) {
                defenseshieldActivate(friendlies, activeConsumables, selectedConsumable);
            }

            if (targeted && enemyTurn) {
                processConsumableEndTurn(activeConsumables, baddieStrengths, friendlyStrengths, Boolean.FALSE);
            } else if (!enemyTurn) {
                processConsumableEndTurn(activeConsumables, baddieStrengths, friendlyStrengths, Boolean.TRUE);
            }

            BattlePause.removeKilledPlayerUnits(strengthsBefore, friendlyStrengths);
            handleWin(baddieStrengths, meta, params, friendlies, friendlyStrengths);
            handleLoss(friendlyStrengths);

            // report_battle_log(...) dropped (socketio)

            if (targeted && enemyTurn) {
                consumeConsumables(activeConsumables);
            }
        }
        if (castingAi) {
            asList(activeConsumables).add(tup(Py.dict("consumable", new PyDict()), tup("AI", null), -1L));
        }

        return Py.dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    /** py global COMBAT_DAMAGE_VARIANT: experiment "empire_combat_damage": +5 base damage per tier of difference, minimum base 10 */
    public static final long COMBAT_DAMAGE_VARIANT = 2L;

    // py: battle_engine.py get_unit_tier
    public static long getUnitTier(Object unit) {
        return Py.asLong(Long.valueOf(Py.str(g(g(unit, "unit", new PyDict()), "-tier", "1")).trim())); // UnitItem.tier
    }

    // py: battle_engine.py get_combat_damage_value
    /** GameSettingsInit.getCombatDamageValue: settings combatDamage hold one value per variant of the
     * "empire_combat_damage" experiment, the variant the client got in its experiments. */
    public static Object getCombatDamageValue(String name, Object dflt) {
        Object values = g(g(g(GameSettings.gameSettings, "settings"), "combatDamage", new PyDict()), "-" + name, null);
        long variant = Py.asLong(g(g(userObject(), "experiments", new PyDict()), "empire_combat_damage", 0L));
        if (!t(values)) return dflt;
        String[] parts = ((String) values).split(",", -1);
        return 0 <= variant && variant < parts.length ? (Object) Double.valueOf(parts[(int) variant].trim()) : dflt;
    }

    // py: battle_engine.py get_combat_damage_base
    /** BattleAI.GetDamageBase: higher-tier attackers hit harder, lower-tier ones softer. */
    public static Object getCombatDamageBase(Object attacker, Object defender) {
        Object damageBase = getCombatDamageValue("combatDamageBase", 25L);
        long tierDifference = getUnitTier(attacker) - getUnitTier(defender);
        if (tierDifference != 0) {
            damageBase = Py.add(damageBase, Py.mul(tierDifference, getCombatDamageValue("combatDamageTierIncrement", 0L)));
            Object min = getCombatDamageValue("combatDamageBaseMin", 25L);
            if (Py.gt(min, damageBase)) damageBase = min; // max(min, damage_base): the first one wins a tie
        }
        return damageBase;
    }

    // py: battle_engine.py js_round
    /** The client's Math.round: halves go up. Python's round() sends halves to the even number (round(0.5) == 0), so
     * a roll like 0.125 * 4 picked a different unit than the client did ("TResolveBattle: unit IDs out of sync"). */
    public static long jsRound(Object number) {
        return (long) Math.floor(Py.asDouble(number) + 0.5);
    }

    // py: battle_engine.py get_random_live_unit_index
    /** Same pick and same rolls as the client's Fleet.getRandomLiveUnitIndexFromFleet: heals go to a damaged unit
     * if there is one, and there's only a roll when there is more than one candidate. */
    public static Object getRandomLiveUnitIndex(Object strengths, Object units, boolean ally, boolean preferDamaged, Object params) {
        List<Object> candidates = asList(getAliveUnitIndex(strengths));
        if (preferDamaged) {
            PyList damaged = new PyList();
            for (Object i : candidates)
                if (Py.lt(g(strengths, i), getUnitMaxStrength(g(units, i), ally, params))) damaged.add(i);
            if (!damaged.isEmpty()) candidates = damaged;
        }
        if (candidates.isEmpty()) return 0L;
        if (candidates.size() == 1) return candidates.get(0);
        return Py.getItem(candidates, jsRound(rollRandomBetween(0L, (long) (candidates.size() - 1))));
    }

    // py: battle_engine.py:1025 get_alive_unit_index
    public static Object getAliveUnitIndex(Object strengths) {
        PyList out = new PyList();
        List<Object> l = asList(strengths);
        for (int i = 0; i < l.size(); i++) if (Py.gt(l.get(i), 0L)) out.add((long) i);
        return out;
    }

    // py: battle_engine.py:1029 apply_consumable_direct_impact
    public static Object applyConsumableDirectImpact(Object meta, Object selectedConsumable, Object targetedUnit, Object units, Object unitsStrengths, Object params, Object ally, Object activeConsumables) {
        boolean isAlly = t(ally);
        Object unitCurrentStrength = g(unitsStrengths, targetedUnit);
        Object cons = g(selectedConsumable, "consumable");
        long directImpact = Py.asLong(g(cons, "-di", 0L));
        Object damage = directImpact;
        Object against = simpleList(g(cons, "against", ""));
        List<Object> liveIndex = asList(getAliveUnitIndex(unitsStrengths));
        for (Object a : asList(against)) {
            Object u = g(units, targetedUnit);
            if (Py.contains(Py.list(getUnitType(u), getUnitTerrain(u)), g(a, "-type"))) {
                damage = Py.mul(damage, Py.asDouble(g(a, "-mod")));
            }
        }
        PyList hitTarget = tup(isAlly ? "ally" : "enemy", targetedUnit);
        if (Py.gt(damage, 0L) && Boolean.TRUE.equals(isShielded(hitTarget, activeConsumables))) {
            consumeShield(hitTarget, activeConsumables);

        } else if (Py.gt(g(unitsStrengths, targetedUnit), 0L)) { // can't damage/heal dead units

            if (eq(g(cons, "-type", null), "all") && eq(g(selectedConsumable, "-subtype"), "secondary")) {
                if (Py.contains(cons, "-percent")) {
                    if (Py.gt(rollRandomFloat(), Py.truediv(Py.asLong(g(cons, "-percent")), 100L))) {
                        damage = 0L;
                    }
                }
            }

            set(unitsStrengths, targetedUnit, Py.sub(g(unitsStrengths, targetedUnit), damage));
            if (!isAlly && Py.ge(1L, g(unitsStrengths, targetedUnit)) && Py.gt(g(unitsStrengths, targetedUnit), 0L)) {
                set(unitsStrengths, targetedUnit, 0L);
            }
            if (Py.le(g(unitsStrengths, targetedUnit), 0L)) {
                set(unitsStrengths, targetedUnit, 0L); // dead
                if (isAlly) {
                    QuestEngine.handleQuestProgress(meta, QuestEngine.progressBattleDamageCount("battleKill", 1L, new PyDict(), g(units, targetedUnit)));
                    doBattleRewards("kill", unitCurrentStrength, unitCurrentStrength, 0L);
                }
            }

            if (Py.gt(g(unitsStrengths, targetedUnit), getUnitMaxStrength(g(units, targetedUnit), isAlly, params))) {
                set(unitsStrengths, targetedUnit, getUnitMaxStrength(g(units, targetedUnit), isAlly, params));
            }
        }

        if (Py.contains(cons, "-chipFactor")) {
            // dead units are removed from battle side so units adjacent to the dead unit are now counted as adjacent to
            // each other for collateral damage
            for (int i = 0; i < liveIndex.size(); i++) {
                Object li = liveIndex.get(i);
                Object collateralUnitCurrentStrength = g(unitsStrengths, li);
                int idx = -1;
                for (int k = 0; k < liveIndex.size(); k++) if (eq(liveIndex.get(k), targetedUnit)) { idx = k; break; }
                if (idx < 0) throw PyException.valueError(Py.repr(targetedUnit) + " is not in list");
                Object colateralDamage = ceil(Py.truediv(
                        Py.mul(Py.mul(getAdjacentFactor((long) idx, (long) i, (long) liveIndex.size()), Py.asLong(g(cons, "-chipFactor"))),
                                Py.asLong(g(cons, "-di", 0L))), 100L));
                for (Object a : asList(against)) {
                    Object u = g(units, li);
                    if (Py.contains(Py.list(getUnitType(u), getUnitTerrain(u)), g(a, "-type"))) {
                        colateralDamage = Py.mul(colateralDamage, Py.asDouble(g(a, "-mod")));
                    }
                }
                set(unitsStrengths, li, Py.sub(g(unitsStrengths, li), colateralDamage));
                if (!isAlly && Py.ge(1L, g(unitsStrengths, li)) && Py.gt(g(unitsStrengths, li), 0L)) {
                    set(unitsStrengths, li, 0L);
                }
                if (Py.le(g(unitsStrengths, li), 0L)) {
                    set(unitsStrengths, li, 0L); // dead
                    if (isAlly) {
                        QuestEngine.handleQuestProgress(meta, QuestEngine.progressBattleDamageCount("battleKill", 1L, new PyDict(), g(units, li)));
                        doBattleRewards("kill", collateralUnitCurrentStrength, collateralUnitCurrentStrength, 0L);
                    }
                }
            }
        }
        return null;
    }

    private static final long[][] ADJ3 = {{0, 4, 3}, {4, 0, 3}, {3, 4, 0}};
    private static final long[][] ADJ4 = {{0, 4, 0, 0}, {4, 0, 3, 0}, {0, 4, 0, 3}, {0, 0, 4, 0}};
    private static final long[][] ADJ5 = {{0, 4, 3, 0, 0}, {4, 0, 3, 2, 0}, {4, 3, 0, 2, 1}, {0, 4, 3, 0, 2}, {0, 0, 4, 3, 0}};

    // py: battle_engine.py:1096 get_adjacent_factor
    public static Object getAdjacentFactor(Object unit1, Object unit2, Object count) {
        if (eq(unit1, unit2) || eq(count, 1L)) return 0L;
        else if (eq(count, 2L)) return 4L;
        long[][] tbl = null;
        if (eq(count, 3L)) tbl = ADJ3;
        else if (eq(count, 4L)) tbl = ADJ4;
        else if (eq(count, 5L)) tbl = ADJ5;
        if (tbl == null) return null;
        long a = Py.asLong(unit1), b = Py.asLong(unit2);
        if (a < 0) a += tbl.length;
        if (a < 0 || a >= tbl.length) throw PyException.indexError("list index out of range");
        if (b < 0) b += tbl[(int) a].length;
        if (b < 0 || b >= tbl[(int) a].length) throw PyException.indexError("list index out of range");
        return tbl[(int) a][(int) b];
    }

    // py: battle_engine.py:1111 consumable_target_matches
    public static Object consumableTargetMatches(Object consumableTarget, Object target) {
        return eq(g(consumableTarget, 0L), g(target, 0L))
                && (eq(g(consumableTarget, 1L), g(target, 1L)) || g(consumableTarget, 1L) == null);
    }
    private static boolean ctm(Object a, Object b) { return Boolean.TRUE.equals(consumableTargetMatches(a, b)); }

    // py: battle_engine.py:1120 is_stunned
    public static Object isStunned(Object target, Object activeConsumables) {
        for (Object e : asList(activeConsumables)) {
            List<Object> u = unpack(e, 3);
            if (ctm(u.get(1), target) && eq(g(g(u.get(0), "consumable"), "-disable", null), "stun")) return Boolean.TRUE;
        }
        return Boolean.FALSE;
    }

    // py: battle_engine.py:1126 is_affected_by_consumable
    public static Object isAffectedByConsumable(Object target, Object usedConsumable, Object activeConsumables) {
        for (Object e : asList(activeConsumables)) {
            List<Object> u = unpack(e, 3);
            if (ctm(u.get(1), target) && eq(u.get(0), usedConsumable)) return Boolean.TRUE;
        }
        return Boolean.FALSE;
    }

    // py: battle_engine.py:1132 get_consumable_damage
    public static Object getConsumableDamage(Object target, Object activeConsumables) { return getConsumableInt(target, activeConsumables, "-damage"); }

    // py: battle_engine.py:1136 get_consumable_shield
    public static Object getConsumableShield(Object target, Object activeConsumables) { return getConsumableInt(target, activeConsumables, "-shield"); }

    // py: battle_engine.py:1140 get_consumable_accuracy
    public static Object getConsumableAccuracy(Object target, Object activeConsumables) { return getConsumableInt(target, activeConsumables, "-attack"); }

    // py: battle_engine.py:1144 get_consumable_evasion
    public static Object getConsumableEvasion(Object target, Object activeConsumables) { return getConsumableInt(target, activeConsumables, "-defend"); }

    // py: battle_engine.py:1148 get_consumable_int
    public static Object getConsumableInt(Object target, Object activeConsumables, Object field) {
        long damage = 0;
        for (Object e : asList(activeConsumables)) {
            List<Object> u = unpack(e, 3);
            if (ctm(u.get(1), target)) damage += Py.asLong(g(g(u.get(0), "consumable"), field, "0"));
        }
        return damage;
    }

    // py: battle_engine.py:1166 ai_best_attack
    public static Object aiBestAttack(Object playerUnits, Object playerUnitsStrengths, Object baddies, Object baddiesStrengths, Object activeConsumables) {
        Object firstRandom = rollRandomFloat();

        List<Object> pu = asList(playerUnits), pus = asList(playerUnitsStrengths);
        int n = Math.min(pu.size(), pus.size());
        PyList bestUnits = new PyList();
        for (int i = 0; i < n; i++) {
            if (Py.gt(pus.get(i), 0L)) {
                List<Object> r = asList(aiBestUnit(baddies, baddiesStrengths, pu.get(i), firstRandom, activeConsumables, "enemy"));
                bestUnits.add(tup(r.get(0), r.get(1), (long) i));
            }
        }
        Object maxGrade = maxOf(bestUnits, 1);
        PyList bestPairings = new PyList();
        for (Object b : bestUnits) {
            Object grade = g(b, 1L);
            if (eq(grade, maxGrade) && Py.ge(grade, 0L)) bestPairings.add(tup(g(b, 0L), grade, g(b, 2L)));
        }
        PyList bestPairing;
        if (!bestPairings.isEmpty()) {
            Object chosen = bestPairings.get(bestPairings.size() > 1
                    ? (int) jsRound(rollRandomBetween(0L, (long) (bestPairings.size() - 1))) : 0); // optional roll
            // (negative / out of range indices cannot occur: roll in [0, len-1])
            bestPairing = tup(g(bestPairings.get(0), 0L), g(chosen, 1L), g(chosen, 2L)); // bugged pairings
        } else {
            bestPairing = tup(null, 0L, null);
        }

        List<Object> bl = asList(baddies), bls = asList(baddiesStrengths);
        int n2 = Math.min(bl.size(), bls.size());
        PyList bestUnits2 = new PyList();
        for (int i = 0; i < n2; i++) {
            if (Py.gt(bls.get(i), 0L)) {
                List<Object> r = asList(aiBestUnit(playerUnits, playerUnitsStrengths, bl.get(i), firstRandom, activeConsumables, "ally"));
                bestUnits2.add(tup(r.get(0), r.get(1), (long) i));
            }
        }
        Object maxGrade2 = maxOf(bestUnits2, 1);
        PyList bestPlayers = new PyList();
        for (Object b : bestUnits2) if (eq(g(b, 1L), maxGrade2)) bestPlayers.add(g(b, 0L));
        PyList bestPairing2;
        if (!bestPlayers.isEmpty()) {
            Object bestPlayer = bestPlayers.get(0);
            Object secondRandom = rollRandomFloat();
            List<Object> r = asList(aiBestUnit(baddies, baddiesStrengths, g(playerUnits, bestPlayer), secondRandom, activeConsumables, "enemy"));
            bestPairing2 = tup(r.get(0), r.get(1), bestPlayer);
        } else {
            bestPairing2 = tup(null, 0L, null);
        }

        Object ratio = Py.gt(maxGrade, 0L) ? Py.truediv(bestPairing2.get(1), maxGrade) : (Object) 0L;
        Object thirdRandom = rollRandomFloat();
        boolean oppositeDay = Py.lt(thirdRandom, 0.2);
        if (Py.lt(ratio, 0.5) ^ oppositeDay) {
            return bestPairing;
        } else {
            return bestPairing2;
        }
    }

    /** max([row[col] for row in rows]) with Python's ValueError on empty */
    private static Object maxOf(List<Object> rows, long col) {
        if (rows.isEmpty()) throw PyException.valueError("max() arg is an empty sequence");
        Object best = g(rows.get(0), col);
        for (int i = 1; i < rows.size(); i++) {
            Object v = g(rows.get(i), col);
            if (Py.gt(v, best)) best = v;
        }
        return best;
    }

    // py: battle_engine.py:1206 ai_best_unit
    public static Object aiBestUnit(Object firstUnits, Object firstUnitsStrengths, Object secondUnit, Object random, Object activeConsumables, Object targetGroup) {
        List<Object> fu = asList(firstUnits), fus = asList(firstUnitsStrengths);
        int n = Math.min(fu.size(), fus.size());
        long bestGrade = -1;
        for (int i = 0; i < n; i++) {
            if (Py.gt(fus.get(i), 0L) && !Boolean.TRUE.equals(isStunned(tup(targetGroup, (long) i), activeConsumables))) {
                bestGrade = Math.max(bestGrade, Py.asLong(getHitChance(fu.get(i), secondUnit)));
            }
        }
        PyList bestUnits = new PyList();
        for (int i = 0; i < n; i++) {
            if (Py.gt(fus.get(i), 0L) && !Boolean.TRUE.equals(isStunned(tup(targetGroup, (long) i), activeConsumables))
                    && Py.asLong(getHitChance(fu.get(i), secondUnit)) == bestGrade) {
                bestUnits.add((long) i);
            }
        }
        if (!bestUnits.isEmpty()) {
            long randomRoll = jsRound(Py.mul(random, (long) (bestUnits.size() - 1)));
            return tup(Py.getItem(bestUnits, randomRoll), bestGrade);
        } else {
            return tup(null, -1L);
        }
    }

    // py: battle_engine.py:1219 get_unit_type
    public static Object getUnitType(Object unit) {
        return splitFirst(g(g(unit, "unit"), "-type", ","));
    }

    // py: battle_engine.py:1223 get_unit_terrain
    public static Object getUnitTerrain(Object unit) {
        return splitAt(g(g(unit, "unit"), "-type", ","), 1);
    }

    // py: battle_engine.py:1227 get_unit_secondary
    public static Object getUnitSecondary(Object unit) {
        return g(g(unit, "unit"), "-secondary", null);
    }

    // py: battle_engine.py:1231 get_unit_max_strength
    public static Object getUnitMaxStrength(Object unit, Object ally) { return getUnitMaxStrength(unit, ally, null); }
    public static Object getUnitMaxStrength(Object unit, Object ally, Object params) {
        Object strength = Py.asLong(g(g(unit, "unit"), "-strength", "0"));
        List<Object> ci = asList(getCurrentIsland(params));
        Object island = ci.get(1), mapItem = ci.get(2);
        if (Boolean.TRUE.equals(hasBattleContext()) && t(g(g(g(sess(), "battle"), 3L), "replaying"))) {
            island = g(g(g(sess(), "battle"), 3L), "island");
        }
        if (!t(ally) && island != null && Py.contains(g(g(mapItem, "island"), island), "strength")) {
            Object strengths = simpleList(g(g(g(mapItem, "island"), island), "strength"));
            strength = applyMapModStrength(unit, strength, strengths);
        } else if (t(ally)) {
            strength = handleStrengthUpgrades(strength, unit);
        }
        return strength;
    }

    // py: battle_engine.py:1252 get_current_island
    public static Object getCurrentIsland(Object params) {
        for (String prefix : new String[]{"C", "D"}) { // Campaign 01 / Campaign 02
            if (t(params) && Py.contains(params, "map") && t(g(params, "map")) && eq(Py.getItem(g(params, "map"), 0), prefix)) {
                Object mapItem = lookup(g(params, "map"));
                List<Object> r = asList(getActiveIslandByMap(g(params, "map"), g(params, "index", null)));
                return tup(r.get(0), r.get(1), mapItem);
            }
        }
        return tup(null, null, null);
    }

    // py: battle_engine.py:1264 get_active_island_by_map
    public static Object getActiveIslandByMap(Object mapName) { return getActiveIslandByMap(mapName, -1L); }
    public static Object getActiveIslandByMap(Object mapName, Object index) {
        Object campaign = g(g(g(userObject(), "userInfo"), "world"), "campaign");
        if (!Py.contains(g(campaign, "active"), mapName)) {
            set(g(campaign, "active"), mapName, Py.dict("status", 0L, "fleets", new PyList()));
        }
        long status = Py.asLong(g(g(g(campaign, "active"), mapName), "status"));
        long islandId = (status & 4293918720L) >> 20;
        return tup(mapName, (index == null || Py.lt(index, 0L)) ? (Object) islandId : index);
    }

    // py: battle_engine.py:1273 set_active_island_by_map
    public static Object setActiveIslandByMap(Object mapName, Object islandId) {
        Object campaign = g(g(g(userObject(), "userInfo"), "world"), "campaign");
        long id = Py.asLong(islandId);
        if (!Py.contains(g(campaign, "active"), mapName)) {
            set(g(campaign, "active"), mapName, Py.dict("status", id << 20, "fleets", new PyList()));
        } else {
            long status = Py.asLong(g(g(g(campaign, "active"), mapName), "status"));
            status = (status & 1048575L) | (id << 20);
            set(g(g(campaign, "active"), mapName), "status", status);
        }
        return null;
    }

    // py: battle_engine.py:1291 apply_map_mod_strength
    public static Object applyMapModStrength(Object unit, Object strength, Object strengths) {
        for (Object e : asList(strengths)) {
            if (eq(g(e, "-code"), g(unit, "-code"))) {
                strength = Py.mul(strength, Py.asDouble(g(e, "-mult")));
            }
        }
        return strength;
    }

    // py: battle_engine.py:1299 get_unit_weak
    public static Object getUnitWeak(Object unit) {
        return Py.asLong(g(g(unit, "unit"), "-weak", "0"));
    }

    // py: battle_engine.py:1320 doBattleRewards
    public static Object doBattleRewards(Object hitType, Object maxStrength, Object damage, Object friendlyMaxStrength) {
        Object coinAmount = ceil(Py.mul(Py.mul(maxStrength, damage), 0.01));
        Object rareAmount = ceil(Py.mul(Py.mul(maxStrength, damage), 0.0001));
        long rareCount = 0;
        Object xp = 1L;
        long energy = 0;

        long rareType = Py.asLong(Py.mod(friendlyMaxStrength, 5L));

        if (eq(hitType, "glancinghit")) {
            coinAmount = 0L;
        } else if (eq(hitType, "criticalkill")) {
            coinAmount = Py.mul(coinAmount, 3L);
            rareCount = 3;
            xp = 3L;
            energy = Py.le(QuestEngine.rollRewardRandomFloat(), 0.8) ? 1 : 0;
            energy += Py.le(QuestEngine.rollRewardRandomFloat(), 0.2) ? 1 : 0;
        } else if (eq(hitType, "criticalhit")) {
            rareCount = 1;
            energy = Py.le(QuestEngine.rollRewardRandomFloat(), 0.25) ? 1 : 0;
        }

        rareAmount = Py.mul(rareAmount, rareCount);

        Object masteryScalar = getMasteryScalar();
        coinAmount = Py.mul(coinAmount, masteryScalar);
        xp = Py.mul(xp, masteryScalar);
        rareAmount = Py.mul(rareAmount, masteryScalar);

        if (!eq(masteryScalar, 1L)) {
            energy = 0;
        }

        Object world = world();
        Object resources = g(world, "resources");
        set(resources, "coins", Py.add(g(resources, "coins"), coinAmount));

        Object player = player();
        set(player, "xp", Py.add(g(player, "xp"), xp));

        if (t(rareAmount)) {
            Object resourceOrder = g(world, "resourceOrder");
            Object key = g(resourceOrder, rareType);
            set(resources, key, Py.add(g(resources, key), rareAmount));
        }

        if (energy != 0) {
            set(player, "energy", Py.add(g(player, "energy"), energy));
            set(resources, "energy", Py.add(g(resources, "energy"), energy)); // needed?
        }
        return null;
    }

    // py: battle_engine.py:1378 defenseshield_activate
    public static Object defenseshieldActivate(Object friendlies, Object activeConsumables, Object selectedConsumable) {
        for (long i = 0; i < Py.len(friendlies); i++) {
            asList(activeConsumables).add(tup(selectedConsumable, tup("ally", i), 9999999L));
        }
        return null;
    }

    // py: battle_engine.py:1384 defenseshield_upgrade_activate
    public static Object defenseshieldUpgradeActivate(Object friendlies, Object activeConsumables) {
        for (long i = 0; i < Py.len(friendlies); i++) {
            if (t(handleShieldUpgrades(friendlies, i))) {
                Object selectedConsumable = lookup("N75");
                asList(activeConsumables).add(tup(selectedConsumable, tup("ally", i), 9999999L));
            }
        }
        return null;
    }

    // py: battle_engine.py:1393 consume_shield
    public static Object consumeShield(Object hitTarget, Object activeConsumables) {
        List<Object> ac = asList(activeConsumables);
        List<Object> nw = new ArrayList<>();
        for (Object e : ac) {
            List<Object> u = unpack(e, 3);
            if (!eq(g(g(u.get(0), "consumable", new PyDict()), "-givesAbility", null), "shield") || !ctm(u.get(1), hitTarget))
                nw.add(tup(u.get(0), u.get(1), u.get(2)));
        }
        ac.clear();
        ac.addAll(nw);
        return null;
    }

    // py: battle_engine.py:1399 is_shielded
    public static Object isShielded(Object target, Object activeConsumables) {
        for (Object e : asList(activeConsumables)) {
            List<Object> u = unpack(e, 3);
            if (ctm(u.get(1), target) && eq(g(g(u.get(0), "consumable", new PyDict()), "-givesAbility", null), "shield")) return Boolean.TRUE;
        }
        return Boolean.FALSE;
    }

    // py: battle_engine.py:1406 format_player_fleet
    public static Object formatPlayerFleet(Object code) {
        return Py.add(code, ",,,,");
    }

    // py: battle_engine.py:1410 has_battle_context
    public static Object hasBattleContext() {
        if (!Boolean.TRUE.equals(hasBattle())) return Boolean.FALSE;
        Object battle = g(sess(), "battle");
        if (!(Py.len(battle) > 3)) return Boolean.FALSE;
        Object ctx = g(battle, 3L);
        return ctx != null && ctx instanceof Map && eq(g(ctx, "type", null), "BattleContext");
    }

    // py: battle_engine.py:1415 has_battle
    public static Object hasBattle() {
        return sess().containsKey("battle") && sess().get("battle") != null;
    }
    // BattleContext(msgspec.Struct, tag=True): PyDict {"type":"BattleContext","map_name":..,"island":..,"replaying":..}, see newBattleContext()
}
