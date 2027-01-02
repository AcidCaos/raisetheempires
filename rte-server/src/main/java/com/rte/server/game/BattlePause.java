package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Port of the second half of battle_engine.py (Raise The Empires master 5aea88c): pausing and resuming campaign
 * and survival battles, units held by paused battles, units killed in battle leaving the save, and survival waves.
 *
 * <p>The client pauses with only a genericString "ExitBattle" and resumes from its own fleets without telling the
 * server, and a page load wipes session["battle"] and session["fleets"] (user_response). So an unfinished
 * campaign/survival battle is stashed in session["paused_battles"] (keyed by its player fleet), its units stay held
 * (greyed out on the island, taken out of the inventory) in session["fleet_holds"] until the battle ends, a page load
 * hands its fleets back to the client, and the stash is swapped back in when a battle request names one of its fleets.
 *
 * <p>Java keeps sessions in memory between requests, while the Python server deserializes a fresh copy for every
 * request. Values that Python stores twice in the session (a paused battle's record, a survival wave's starting
 * strengths) are copied here, so a later change to one doesn't show up in the other.
 */
public final class BattlePause {
    private BattlePause() {}

    // StrategicMap flags, low byte of campaign.active[map].status
    public static final long MAP_IN_PROGRESS = 1L;
    public static final long MAP_IN_REPLAY = 1L << 1;
    public static final long MAP_PAUSED = 1L << 2;
    public static final long MAP_ISLAND_BITS = 0xFFF00000L;
    // Fleet.as status bits
    public static final long FLEET_STATUS_QUEST = 1L;
    public static final long FLEET_STATUS_CAMPAIGN = 1L << 1;
    public static final long FLEET_STATUS_DEPLOYED = 1L << 3;
    public static final long FLEET_STATUS_IN_COMBAT = 1L << 5;
    public static final long FLEET_STATUS_IS_ATTACKING = 1L << 6;
    public static final long FLEET_STATUS_FREE = 1L << 7;
    public static final long FLEET_STATUS_SURVIVAL_PLAYER = 1L << 11;
    public static final long FLEET_STATUS_NOT_PLAYER_UNITS = FLEET_STATUS_QUEST | FLEET_STATUS_CAMPAIGN | FLEET_STATUS_FREE;
    // Fleet.as unit sources ("store")
    public static final long FLEET_UNIT_IN_WORLD = 0L;
    public static final long FLEET_UNIT_IN_INVENTORY = 1L;
    public static final long FLEET_UNIT_IN_DEPOT = 2L; // stays in the depot's "items" during the battle, like in the client
    /** world object data.unit (WorldUnitManager.UNIT_IN_FLEET): greyed out on the island */
    public static final long WORLD_UNIT_IN_FLEET = 1L;
    /** a page load restarts the client's fleet numbering at 0, paused fleets move out of its way */
    public static final long PAUSED_FLEET_NUMBER = 9000L;
    public static final String SURVIVAL_SET = "set3";

    // ------------------------------------------------------------------ helpers
    private static PyDict sess() { return Ctx.session(); }
    private static Object g(Object c, Object k) { return Py.get(c, k); }
    private static Object g(Object c, Object k, Object d) { return Py.get(c, k, d); }
    private static boolean t(Object o) { return Py.truthy(o); }
    private static boolean eq(Object a, Object b) { return Py.eq(a, b); }
    private static PyDict fleets() { return (PyDict) g(sess(), "fleets"); }
    private static Object userInfo() { return g(g(sess(), "user_object"), "userInfo"); }
    private static PyDict inventoryItems() { return (PyDict) g(g(g(userInfo(), "player"), "inventory"), "items"); }
    private static PyList worldObjects() { return (PyList) g(g(userInfo(), "world"), "objects"); }
    private static String zid() { return Py.str(GameSettings.getZid()); }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        if (o instanceof List) return (List<Object>) o;
        throw PyException.typeError("'" + Py.typeName(o) + "' object is not iterable");
    }

    /** d.get(key, {}): the stored dict, or a new empty one that isn't stored. */
    private static PyDict dictOrEmpty(Object d, Object key) {
        Object v = g(d, key, null);
        return v instanceof PyDict ? (PyDict) v : new PyDict();
    }

    /** d.setdefault(key, {}) */
    private static PyDict setdefaultDict(Object d, Object key) {
        PyDict m = (PyDict) d;
        Object v = m.get(key);
        if (!m.containsKey(key)) {
            v = new PyDict();
            m.put(key, v);
        }
        return (PyDict) v;
    }

    /** d.setdefault(key, []) */
    private static PyList setdefaultList(Object d, Object key) {
        PyDict m = (PyDict) d;
        Object v = m.get(key);
        if (!m.containsKey(key)) {
            v = new PyList();
            m.put(key, v);
        }
        return (PyList) v;
    }

    /** d.pop(key, None) */
    private static Object pop(Object d, Object key) {
        if (!(d instanceof Map)) return null;
        return ((Map<?, ?>) d).remove(key);
    }

    /** [u.split(',')[0] for u in units] */
    private static PyList codesOf(Object units) {
        PyList out = new PyList();
        for (Object u : asList(units)) out.add(((String) u).split(",", -1)[0]);
        return out;
    }

    private static PyList range(long n) {
        PyList out = new PyList();
        for (long i = 0; i < n; i++) out.add(i);
        return out;
    }

    private static Object ctxGet(Object context, String field) { return g(context, field, null); }
    private static void ctxSet(Object context, String field, Object value) { ((PyDict) context).put(field, value); }

    /** BattleContext(map_name=..., island=..., replaying=..., kind=..., player_fleet=..., enemy_fleet=...) */
    public static PyDict battleContext(Object mapName, Object island, Object replaying, Object kind, Object playerFleet, Object enemyFleet) {
        return Py.dict("type", "BattleContext", "map_name", mapName, "island", island, "replaying", replaying,
                "kind", kind, "player_fleet", playerFleet, "enemy_fleet", enemyFleet);
    }

    // ------------------------------------------------------------------ battle context

    // py: battle_engine.py current_battle_context
    public static Object currentBattleContext() {
        return Boolean.TRUE.equals(BattleEngine.hasBattleContext()) ? g(g(sess(), "battle"), 3L) : null;
    }

    // py: battle_engine.py fleet_number
    public static Long fleetNumber(Object name) {
        if (!(name instanceof String)) return null;
        String n = (String) name;
        if (n.isEmpty() || !n.startsWith("fleet")) return null;
        int u = n.indexOf('_');
        if (u < 5) return null;
        try {
            return Long.parseLong(n.substring(5, u).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean unitTypeHas(Object code, String type) {
        Object item = GameSettings.lookupItemByCode(code);
        if (item == null) return false;
        Object types = g(g(item, "unit", new PyDict()), "-type", "");
        for (String s : ((String) types).split(",", -1)) if (s.equals(type)) return true;
        return false;
    }

    // py: battle_engine.py is_mega_controller
    public static boolean isMegaController(Object code) { return unitTypeHas(code, "controller"); }

    // py: battle_engine.py campaign_enemy_codes
    public static PyList campaignEnemyCodes(Object enemyFleet) {
        PyList out = new PyList();
        if (!t(enemyFleet)) return out;
        for (Object sub : asList(QuestEngine.simpleList(enemyFleet)))
            for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) sub).entrySet())) {
                long count = Py.asLong(e.getValue());
                for (long i = 0; i < count; i++) out.add(((String) e.getKey()).substring(1));
            }
        return out;
    }

    // py: battle_engine.py alive_unit_indexes
    /** Units the client still has in its fleet: dead units leave the fleet (mega unit controllers stay). Units keep
     * their id, so the server's lists keep their order and dead units stay in them at strength 0. */
    public static PyList aliveUnitIndexes(Object codes, Object strengths) {
        List<Object> c = asList(codes);
        if (strengths == null) return range(c.size());
        List<Object> s = asList(strengths);
        PyList out = new PyList();
        for (int i = 0; i < c.size(); i++)
            if (i < s.size() && (Py.gt(s.get(i), 0L) || isMegaController(c.get(i)))) out.add((long) i);
        return out;
    }

    // py: battle_engine.py format_strength
    public static String formatStrength(Object strength) {
        double d = Py.asDouble(strength);
        if (d == Math.rint(d) && !Double.isInfinite(d)) return Py.str(Py.asLong(strength instanceof Double ? (long) d : strength));
        return Py.str(strength);
    }

    // py: battle_engine.py client_unit_strings
    /** code,strength,shields,id,efficiency (Unit.as); the id keeps the server's unit index valid after a page load */
    public static PyList clientUnitStrings(Object codes, Object strengths, String side, Object activeConsumables, List<Object> indexes) {
        Object ac = activeConsumables != null ? activeConsumables : new PyList();
        PyList out = new PyList();
        for (Object i : indexes) {
            String strength = strengths != null ? formatStrength(g(strengths, i)) : "";
            long shielded = Boolean.TRUE.equals(BattleEngine.isShielded(Py.tuple(side, i), ac)) ? 1 : 0;
            out.add(g(codes, i) + "," + strength + "," + shielded + "," + Py.asLong(i) + ",");
        }
        return out;
    }

    // py: battle_engine.py client_fleet_consumables
    public static Object clientFleetConsumables(String side, Object activeConsumables, List<Object> indexes) {
        PyList out = new PyList();
        if (activeConsumables != null) {
            for (Object e : asList(activeConsumables)) {
                List<Object> u = asList(e);
                Object consumable = u.get(0), target = u.get(1), tries = u.get(2);
                if (!t(target) || !eq(g(target, 0L), side) || !Py.contains(indexes, g(target, 1L))) continue;
                if (!Py.contains(consumable, "-code")) continue;
                if (eq(g(g(consumable, "consumable", new PyDict()), "-givesAbility", null), "shield")) continue; // shields: in the unit string
                out.add(Py.dict("code", g(consumable, "-code"), "duration", tries,
                        "originalDuration", Py.asLong(g(g(consumable, "consumable"), "-duration", "0")), "id", g(target, 1L)));
            }
        }
        return out.isEmpty() ? null : out;
    }

    // py: battle_engine.py research_upgrades
    public static Object researchUpgrades(Object codes, List<Object> indexes) {
        PyDict out = new PyDict();
        for (Object i : indexes) {
            Object code = g(codes, i);
            Object upgrades = BattleEngine.unitResearch(code);
            if (t(upgrades)) {
                StringBuilder sb = new StringBuilder();
                for (Object r : asList(upgrades)) {
                    if (sb.length() > 0) sb.append(',');
                    sb.append((String) r);
                }
                out.put(code, sb.toString());
            }
        }
        return out.isEmpty() ? null : out;
    }

    // ------------------------------------------------------------------ units held by a battle

    // py: battle_engine.py unit_sources
    /** Where the client took each unit from: what hold_fleet_units recorded, else the client's own order (inventory
     * first, then the island, then the depots; Fleet.modifyUnitInventory). */
    public static PyList unitSources(Object playerFleet, Object codes, List<Object> indexes) {
        Object holds = g(dictOrEmpty(sess(), "fleet_holds"), playerFleet, null);
        PyList sources = new PyList();
        if (t(holds)) {
            for (Object i : indexes) sources.add(g(g(holds, "store"), Py.str(i), FLEET_UNIT_IN_WORLD));
            return sources;
        }
        codes = saveUnitCodes(codes);
        PyDict inventory = new PyDict(inventoryItems());
        PyDict inDepots = freeDepotUnits();
        PyDict onIsland = new PyDict();
        for (Object i : indexes) {
            Object code = g(codes, i);
            if (t(g(inDepots, code, 0L)) && !onIsland.containsKey(code)) onIsland.put(code, freeWorldUnits(code));
        }
        for (Object i : indexes) {
            Object code = g(codes, i);
            if (Py.gt(g(inventory, code, 0L), 0L)) {
                inventory.put(code, Py.sub(inventory.get(code), 1L));
                sources.add(FLEET_UNIT_IN_INVENTORY);
            } else if (Py.gt(g(inDepots, code, 0L), 0L) && !t(onIsland.get(code))) {
                inDepots.put(code, Py.sub(inDepots.get(code), 1L));
                sources.add(FLEET_UNIT_IN_DEPOT);
            } else {
                if (t(onIsland.get(code))) onIsland.put(code, Py.sub(onIsland.get(code), 1L));
                sources.add(FLEET_UNIT_IN_WORLD);
            }
        }
        return sources;
    }

    private static PyList saveUnitCodes(Object codes) {
        PyList out = new PyList();
        for (Object code : asList(codes)) out.add(BattleEngine.saveUnitCode(code));
        return out;
    }

    // py: battle_engine.py free_world_units (only ever counted)
    private static long freeWorldUnits(Object code) {
        Object item = GameSettings.lookupItemByCode(code);
        long n = 0;
        if (item != null) for (Object o : worldObjects())
            if (eq(g(o, "itemName", null), g(item, "-name")) && !t(g(dataOf(o), "unit", null))) n++;
        return n;
    }

    // py: battle_engine.py free_depot_units
    /** The units in the depots that no paused battle holds: {code: count}. */
    public static PyDict freeDepotUnits() {
        PyDict units = Depots.depotUnits();
        for (Object holds : dictOrEmpty(sess(), "fleet_holds").values())
            for (Object code : asList(g(holds, "depot", new PyList()))) units.put(code, Py.sub(g(units, code, 0L), 1L));
        return units;
    }

    // py: battle_engine.py hold_fleet_units
    /** Takes the fleet's live units out of the inventory or marks them busy on the island, like the client did when
     * it deployed the fleet, so a page load shows them greyed out instead of free. release_fleet_units undoes it. */
    public static void holdFleetUnits(Object playerFleet, Object codes, Object strengths) {
        releaseFleetUnits(playerFleet);
        codes = saveUnitCodes(codes);
        PyDict inventory = inventoryItems();
        PyList objects = worldObjects();
        PyDict holds = Py.dict("inventory", new PyList(), "objects", new PyList(), "depot", new PyList(), "store", new PyDict());
        Object sources = g(g(dictOrEmpty(sess(), "fleet_info"), playerFleet, new PyDict()), "sources", null);
        for (Object i : aliveUnitIndexes(codes, strengths)) {
            Object code = g(codes, i);
            long idx = Py.asLong(i);
            if (sources != null && idx < Py.len(sources) && eq(g(sources, i), FLEET_UNIT_IN_DEPOT)) {
                ((PyDict) holds.get("store")).put(Py.str(i), FLEET_UNIT_IN_DEPOT);
                ((PyList) holds.get("depot")).add(code);
                continue;
            }
            boolean fromWorld = sources != null && idx < Py.len(sources) && eq(g(sources, i), FLEET_UNIT_IN_WORLD);
            if (!fromWorld && Py.gt(g(inventory, code, 0L), 0L)) {
                inventory.put(code, Py.sub(inventory.get(code), 1L));
                ((PyList) holds.get("inventory")).add(code);
                ((PyDict) holds.get("store")).put(Py.str(i), FLEET_UNIT_IN_INVENTORY);
                continue;
            }
            ((PyDict) holds.get("store")).put(Py.str(i), FLEET_UNIT_IN_WORLD);
            Object item = GameSettings.lookupItemByCode(code);
            Object worldUnit = null;
            if (item != null) {
                for (Object o : objects) {
                    if (eq(g(o, "itemName", null), g(item, "-name")) && !t(g(dataOf(o), "unit", null))) {
                        worldUnit = o;
                        break;
                    }
                }
            }
            if (worldUnit != null) {
                PyDict data = new PyDict(dataOf(worldUnit));
                data.put("unit", WORLD_UNIT_IN_FLEET);
                ((PyDict) worldUnit).put("data", data);
                ((PyList) holds.get("objects")).add(g(worldUnit, "id"));
            }
        }
        setdefaultDict(sess(), "fleet_holds").put(playerFleet, holds);
    }

    /** (o.get("data") or {}) */
    private static PyDict dataOf(Object worldObject) {
        Object d = g(worldObject, "data", null);
        return t(d) && d instanceof PyDict ? (PyDict) d : new PyDict();
    }

    // py: battle_engine.py release_fleet_units
    public static void releaseFleetUnits(Object playerFleet) {
        Object holds = pop(dictOrEmpty(sess(), "fleet_holds"), playerFleet);
        if (!t(holds)) return;
        PyDict inventory = inventoryItems();
        for (Object code : asList(g(holds, "inventory"))) inventory.put(code, Py.add(g(inventory, code, 0L), 1L));
        List<Object> held = asList(g(holds, "objects"));
        for (Object worldObject : worldObjects()) {
            Object data = g(worldObject, "data", null);
            if (Py.contains(held, g(worldObject, "id", null)) && data instanceof PyDict) {
                ((PyDict) data).remove("unit");
                if (((PyDict) data).isEmpty()) ((PyDict) worldObject).remove("data"); // island objects have no "data" unless they hold something
            }
        }
    }

    // ------------------------------------------------------------------ units killed in battle
    // The client deletes them when they die (Battle.killUnit: the unit leaves its fleet and isn't given back to the
    // inventory when the battle ends; WorldUnitManager.onUnitKilled destroys the unit on the island) but tells the
    // server nothing, so the server removes them from the save as they die. Otherwise a page load brings them back.

    // py: battle_engine.py fleet_uses_player_units
    /** Whether the fleet's units are the player's own (taken from the inventory or the island), not a quest's units. */
    public static boolean fleetUsesPlayerUnits(Object fleetName) {
        Object info = t(fleetName) ? g(dictOrEmpty(sess(), "fleet_info"), fleetName, null) : null;
        if (!t(info) || g(info, "status", null) == null) return false;
        Object uid = g(info, "uid", null);
        if (uid != null && !Py.str(uid).equals(zid())) return false;
        return (Py.asLong(g(info, "status")) & FLEET_STATUS_NOT_PLAYER_UNITS) == 0;
    }

    // py: battle_engine.py record_fleet_sources
    /** Where the client took each unit from when it deployed the fleet (Fleet.modifyUnitInventory: the inventory
     * first, then the island), worked out while the save still has all of them. */
    public static void recordFleetSources(Object fleetName, Object units) {
        PyList codes = codesOf(units);
        setdefaultDict(setdefaultDict(sess(), "fleet_info"), fleetName).put("sources", unitSources(null, codes, range(codes.size())));
    }

    // py: battle_engine.py fleet_unit_source
    public static Object fleetUnitSource(Object fleetName, Object codes, long index) {
        PyDict info = setdefaultDict(setdefaultDict(sess(), "fleet_info"), fleetName);
        if (!t(info.get("sources")) || Py.len(info.get("sources")) != Py.len(codes)) recordFleetSources(fleetName, codes);
        return Py.getItem(info.get("sources"), index);
    }

    // py: battle_engine.py take_world_unit
    /** Removes one of the unit's objects from the island: one of objectIds (held for the battle) if given, else the
     * first one no other battle holds, as the client picks it (WorldUnitManager.holdUnit/destroyUnit). */
    public static Object takeWorldUnit(Object code, Set<Object> objectIds) {
        Object item = GameSettings.lookupItemByCode(code);
        PyList objects = worldObjects();
        for (int i = 0; i < objects.size(); i++) {
            Object o = objects.get(i);
            if (item != null && eq(g(o, "itemName", null), g(item, "-name"))
                    && (objectIds != null ? containsEq(objectIds, g(o, "id", null)) : !t(g(dataOf(o), "unit", null)))) {
                return objects.remove(i);
            }
        }
        return null;
    }

    private static boolean containsEq(Set<Object> set, Object value) {
        for (Object o : set) if (eq(o, value)) return true;
        return false;
    }

    // py: battle_engine.py remove_killed_player_units
    /** After a battle turn: the player's units that died this turn leave the save (init_battle set g.friendly_fleet). The
     * head of a Titan stays in the client's fleet when it dies, and so it is given back when the battle ends, unless the
     * whole fleet died (Battle.killUnit, Fleet.modifyInventory). */
    public static void removeKilledPlayerUnits(Object strengthsBefore, Object strengthsAfter) {
        Object fleetName = g(Ctx.g(), "friendly_fleet", null);
        List<Object> before = asList(strengthsBefore), after = asList(strengthsAfter);
        PyList killed = new PyList();
        for (int i = 0; i < Math.min(before.size(), after.size()); i++)
            if (Py.gt(before.get(i), 0L) && Py.ge(0L, after.get(i))) killed.add((long) i);
        if (killed.isEmpty() || !fleetUsesPlayerUnits(fleetName) || !fleets().containsKey(fleetName)) return;
        PyList codes = codesOf(fleets().get(fleetName));
        PyList heads = new PyList();
        for (int i = 0; i < codes.size(); i++) if (isMegaController(codes.get(i))) heads.add((long) i);
        killed.removeIf(i -> Py.contains(heads, i));
        boolean anyAlive = false;
        for (Object s : after) if (Py.gt(s, 0L)) { anyAlive = true; break; }
        if (!anyAlive) killed.addAll(heads);
        PyDict inventory = inventoryItems();
        Object holds = g(dictOrEmpty(sess(), "fleet_holds"), fleetName, null);
        for (Object iObj : killed) {
            long i = Py.asLong(iObj);
            Object code = BattleEngine.saveUnitCode(Py.getItem(codes, i));
            PyDict lost = Py.dict("index", i, "code", code, "inventory", Boolean.FALSE, "object", null, "depot", null);
            if (t(holds) && Py.contains(g(holds, "store"), Py.str(i))) { // held since the battle was paused: the hold is used up
                Object source = ((PyDict) g(holds, "store")).remove(Py.str(i));
                if (eq(source, FLEET_UNIT_IN_DEPOT)) {
                    PyList heldDepot = (PyList) g(holds, "depot");
                    int at = indexOfEq(heldDepot, code);
                    if (at >= 0) heldDepot.remove(at);
                    lost.put("depot", depotId(Depots.takeDepotUnit(code, null)));
                } else if (eq(source, FLEET_UNIT_IN_INVENTORY)) {
                    PyList heldInventory = (PyList) g(holds, "inventory");
                    int at = indexOfEq(heldInventory, code);
                    if (at >= 0) {
                        heldInventory.remove(at);
                        lost.put("inventory", Boolean.TRUE);
                    }
                } else {
                    PyList heldObjects = (PyList) g(holds, "objects");
                    Object object = takeWorldUnit(code, new LinkedHashSet<>(heldObjects));
                    lost.put("object", object);
                    if (object != null) heldObjects.remove(indexOfEq(heldObjects, g(object, "id")));
                }
            } else if (eq(fleetUnitSource(fleetName, codes, i), FLEET_UNIT_IN_INVENTORY) && Py.gt(g(inventory, code, 0L), 0L)) {
                inventory.put(code, Py.sub(inventory.get(code), 1L));
                lost.put("inventory", Boolean.TRUE);
            } else if (eq(fleetUnitSource(fleetName, codes, i), FLEET_UNIT_IN_DEPOT)) {
                lost.put("depot", depotId(Depots.takeDepotUnit(code, null)));
            } else {
                lost.put("object", takeWorldUnit(code, null));
            }
            setdefaultList(setdefaultDict(sess(), "lost_units"), fleetName).add(lost);
        }
    }

    private static Object depotId(Object depot) { return depot == null ? null : g(depot, "id", null); }

    private static int indexOfEq(List<Object> list, Object value) {
        for (int i = 0; i < list.size(); i++) if (eq(list.get(i), value)) return i;
        return -1;
    }

    // py: battle_engine.py restore_lost_units
    /** Survival's paid continue brings the units that died in the lost wave back. */
    public static void restoreLostUnits(Object fleetName) {
        PyDict inventory = inventoryItems();
        PyList objects = worldObjects();
        Object lostUnits = pop(dictOrEmpty(sess(), "lost_units"), fleetName);
        if (lostUnits == null) return;
        for (Object lost : asList(lostUnits)) {
            Object object = g(lost, "object");
            if (t(g(lost, "inventory"))) {
                inventory.put(g(lost, "code"), Py.add(g(inventory, g(lost, "code"), 0L), 1L));
            } else if (g(lost, "depot", null) != null) {
                Object depot = Depots.depotById(g(lost, "depot"));
                if (depot != null) Depots.addDepotUnit(depot, g(lost, "code"));
            } else if (object != null) {
                boolean present = false;
                for (Object o : objects) if (eq(g(o, "id", null), g(object, "id"))) { present = true; break; }
                if (present) continue;
                PyDict worldUnit = new PyDict((Map<?, ?>) object);
                Object oldData = worldUnit.remove("data");
                PyDict data = new PyDict();
                if (t(oldData)) for (Map.Entry<?, ?> e : ((Map<?, ?>) oldData).entrySet())
                    if (!eq(e.getKey(), "unit")) data.put(e.getKey(), e.getValue());
                if (!data.isEmpty()) worldUnit.put("data", data);
                objects.add(worldUnit);
            }
        }
    }

    // ------------------------------------------------------------------ pausing and resuming

    // py: battle_engine.py set_campaign_map_flags
    public static void setCampaignMapFlags(Object context, boolean paused) {
        Object mapName = ctxGet(context, "map_name");
        if (!t(mapName)) return;
        PyDict active = (PyDict) g(g(g(userInfo(), "world"), "campaign"), "active");
        if (!active.containsKey(mapName)) active.put(mapName, Py.dict("status", 0L, "fleets", new PyList()));
        PyDict entry = (PyDict) active.get(mapName);
        long status = Py.asLong(entry.get("status"));
        if (paused) {
            long flags = MAP_IN_PROGRESS | MAP_PAUSED;
            Object island = ctxGet(context, "island");
            if (t(ctxGet(context, "replaying")) && island != null) flags |= MAP_IN_REPLAY | (Py.asLong(island) << 8);
            entry.put("status", (status & MAP_ISLAND_BITS) | flags);
            entry.put("fleets", Py.list(ctxGet(context, "player_fleet"), ctxGet(context, "enemy_fleet")));
        } else {
            entry.put("status", status & MAP_ISLAND_BITS);
            entry.put("fleets", new PyList());
        }
    }

    // py: battle_engine.py pause_current_battle
    /** Stashes the live campaign/survival battle (pause button, another battle starting, or a page load). */
    public static Object pauseCurrentBattle() {
        Object context = currentBattleContext();
        if (context == null) return null;
        Object kind = ctxGet(context, "kind");
        if (!eq(kind, "campaign") && !eq(kind, "survival")) return null;
        Object playerFleet = ctxGet(context, "player_fleet");
        if (!t(playerFleet) || !t(g(fleets(), playerFleet, null))) return null; // no units picked yet: nothing to keep
        Object battle = g(sess(), "battle");
        Object friendlyStrengths = g(battle, 0L), baddieStrengths = g(battle, 1L), activeConsumables = g(battle, 2L);
        PyList playerUnits = new PyList(asList(g(fleets(), playerFleet)));
        PyDict record = Py.dict(
                "battle", Py.list(Py.deepCopy(friendlyStrengths), Py.deepCopy(baddieStrengths),
                        activeConsumables != null ? Py.deepCopy(new PyList(asList(activeConsumables))) : null, Py.deepCopy(context)),
                "player_units", playerUnits,
                "enemy_fleet", Py.deepCopy(g(fleets(), ctxGet(context, "enemy_fleet"), null)),
                "allies", Py.deepCopy(g(fleets(), "ally_" + playerFleet, null)),
                "info", Py.deepCopy(g(dictOrEmpty(sess(), "fleet_info"), playerFleet, new PyDict())));
        setdefaultDict(sess(), "paused_battles").put(playerFleet, record);
        sess().put("battle", null);
        holdFleetUnits(playerFleet, codesOf(playerUnits), friendlyStrengths);
        if (eq(kind, "campaign")) setCampaignMapFlags(context, true);
        return record;
    }

    // py: battle_engine.py resume_paused_battle
    public static Object resumePausedBattle(Object playerFleet) {
        Object record = pop(dictOrEmpty(sess(), "paused_battles"), playerFleet);
        if (record == null) return null;
        pauseCurrentBattle();
        Object battle = g(record, "battle");
        Object context = g(battle, 3L);
        sess().put("battle", Py.tuple(g(battle, 0L), g(battle, 1L), g(battle, 2L), context));
        fleets().put(ctxGet(context, "player_fleet"), g(record, "player_units"));
        if (g(record, "enemy_fleet") != null) fleets().put(ctxGet(context, "enemy_fleet"), g(record, "enemy_fleet"));
        if (g(record, "allies") != null) fleets().put("ally_" + ctxGet(context, "player_fleet"), g(record, "allies"));
        if (t(g(record, "info"))) setdefaultDict(sess(), "fleet_info").put(ctxGet(context, "player_fleet"), g(record, "info"));
        return record;
    }

    private static PyList battleNames(Object params) {
        PyList names = new PyList();
        for (String k : new String[]{"fleet", "target", "name"}) {
            Object v = g(params, k, null);
            if (v instanceof String) names.add(v);
        }
        return names;
    }

    private static boolean namesFleetOf(PyList names, Object context) {
        for (Object n : names)
            if (!eq(n, "FleetName") && (eq(n, ctxGet(context, "player_fleet")) || eq(n, ctxGet(context, "enemy_fleet"))))
                return true;
        return false;
    }

    // py: battle_engine.py activate_battle_for
    /** Before a battle request: if it names a fleet of a paused battle, that battle continues (the client resumes
     * without asking the server). */
    public static void activateBattleFor(Object params) {
        PyList names = battleNames(params);
        Object context = currentBattleContext();
        if (context != null && namesFleetOf(names, context)) return;
        // "FleetName" (a power-up on the enemy) only points at survival while the registered FleetName fleet is its wave
        Object fleetNameFleet = g(fleets(), "FleetName", null);
        boolean survivalEnemy = context == null && eq(g(t(fleetNameFleet) ? fleetNameFleet : new PyDict(), "status", null), 4096L);
        for (Map.Entry<?, ?> e : new ArrayList<>(dictOrEmpty(sess(), "paused_battles").entrySet())) {
            Object pausedContext = g(g(e.getValue(), "battle"), 3L);
            if (namesFleetOf(names, pausedContext)
                    || (survivalEnemy && eq(ctxGet(pausedContext, "kind"), "survival") && names.contains("FleetName"))) {
                resumePausedBattle(e.getKey());
                return;
            }
        }
    }

    // py: battle_engine.py finish_battle
    /** The battle is over (won, lost, retreated, cancelled): its units are free again. A continuable battle (a lost
     * survival wave) keeps its fleet info and killed units for continueGame (restore_lost_units). */
    public static void finishBattle(Object context) { finishBattle(context, false); }

    public static void finishBattle(Object context, boolean continuable) {
        if (context == null) return;
        Object playerFleet = ctxGet(context, "player_fleet");
        if (t(playerFleet)) {
            releaseFleetUnits(playerFleet);
            pop(dictOrEmpty(sess(), "paused_battles"), playerFleet);
            if (!continuable) {
                pop(dictOrEmpty(sess(), "fleet_info"), playerFleet);
                pop(dictOrEmpty(sess(), "lost_units"), playerFleet);
            }
        }
        if (eq(ctxGet(context, "kind"), "campaign")) setCampaignMapFlags(context, false);
    }

    // py: battle_engine.py remember_fleet_info
    public static void rememberFleetInfo(Object name, Object fleet) {
        PyDict info = setdefaultDict(setdefaultDict(sess(), "fleet_info"), name);
        for (String key : new String[]{"type", "status", "uid"}) {
            Object v = g(fleet, key, null);
            if (v != null) info.put(key, v);
        }
    }

    // ------------------------------------------------------------------ fleets handed to the client

    // py: battle_engine.py client_player_fleet
    public static PyDict clientPlayerFleet(Object name, Object units, Object strengths, Object activeConsumables, Object status,
                                           Object battleTarget, Object allies, Object usedAllies, Object fleetType) {
        PyList codes = codesOf(units);
        PyList indexes = aliveUnitIndexes(codes, strengths);
        PyList allyList = null;
        if (t(allies)) {
            allyList = new PyList();
            for (Object uid : asList(allies))
                allyList.add(Py.dict("uid", uid, "s", usedAllies != null && Py.contains(usedAllies, uid) ? 1L : 0L));
        }
        Object type = t(fleetType) ? fleetType : (codes.isEmpty() ? "army" : g(GameSettings.lookupItemByCode(codes.get(0)), "-subtype"));
        return Py.dict(
                "type", type,
                "uid", zid(),
                "name", name,
                "status", status,
                "target", "",
                "consumables", clientFleetConsumables("ally", activeConsumables, indexes),
                "inventory", new PyList(),
                "playerLevel", g(g(userInfo(), "player"), "level"),
                "specialBits", null,
                "lost", null,
                "lastUnitLost", null,
                "lastIndexLost", null,
                "allies", allyList,
                "battleTarget", battleTarget,
                "battleTimestamp", null,
                "ransomRandom", null,
                "ransomResource", null,
                "ransomAmount", null,
                "units", clientUnitStrings(codes, strengths, "ally", activeConsumables, indexes),
                "store", unitSources(name, codes, indexes),
                "fleets", new PyList(),
                "upgrades", researchUpgrades(codes, indexes),
                "hp", null,
                "invader", Boolean.FALSE);
    }

    // py: battle_engine.py client_campaign_fleets
    /** The paused battle's two fleets as the client keeps them in world.fleets (Fleet.as constructor), shaped like the
     * fleets the client makes itself for a campaign battle (StrategicIslandDataComponent.startIslandCampaign). */
    public static PyList clientCampaignFleets(Object record) {
        Object battle = g(record, "battle");
        Object friendlyStrengths = g(battle, 0L), baddieStrengths = g(battle, 1L), activeConsumables = g(battle, 2L), context = g(battle, 3L);
        Object info = t(g(record, "info", null)) ? g(record, "info") : new PyDict();
        PyDict player = clientPlayerFleet(ctxGet(context, "player_fleet"), g(record, "player_units"), friendlyStrengths, activeConsumables,
                g(info, "status", FLEET_STATUS_DEPLOYED | FLEET_STATUS_IN_COMBAT | FLEET_STATUS_IS_ATTACKING),
                null, g(record, "allies", null), g(info, "used_allies", new PyList()), g(info, "type", null));
        player.put("inventory", null); // keeps "upgrades": the client's damage needs the research upgrades
        PyList codes = campaignEnemyCodes(g(record, "enemy_fleet"));
        PyList indexes = aliveUnitIndexes(codes, baddieStrengths);
        PyDict enemy = clientPlayerFleet(ctxGet(context, "enemy_fleet"), new PyList(), null, null, FLEET_STATUS_CAMPAIGN,
                null, null, new PyList(), null);
        enemy.put("type", codes.isEmpty() ? player.get("type") : g(GameSettings.lookupItemByCode(codes.get(0)), "-subtype"));
        enemy.put("inventory", null);
        enemy.put("upgrades", null);
        enemy.put("consumables", clientFleetConsumables("enemy", activeConsumables, indexes));
        enemy.put("units", clientUnitStrings(codes, baddieStrengths, "enemy", activeConsumables, indexes));
        PyList store = new PyList();
        for (int i = 0; i < indexes.size(); i++) store.add(FLEET_UNIT_IN_WORLD);
        enemy.put("store", store);
        return Py.list(player, enemy);
    }

    // py: battle_engine.py rename_paused_fleets
    /** A page load restarts the client's fleet numbering, so paused fleets get numbers it won't reach (kept over later
     * page loads; a campaign battle's enemy fleet is the next number, like on the client). */
    public static void renamePausedFleets() {
        PyDict paused = dictOrEmpty(sess(), "paused_battles");
        PyDict holds = setdefaultDict(sess(), "fleet_holds");
        PyDict oldHolds = new PyDict();
        for (Object name : new ArrayList<>(paused.keySet())) if (holds.containsKey(name)) oldHolds.put(name, holds.remove(name));
        PyDict lostUnits = setdefaultDict(sess(), "lost_units");
        PyDict oldLost = new PyDict();
        for (Object name : new ArrayList<>(paused.keySet())) if (lostUnits.containsKey(name)) oldLost.put(name, lostUnits.remove(name));
        Set<Long> used = new java.util.HashSet<>();
        for (Object name : paused.keySet()) {
            Long number = fleetNumber(name);
            if (number != null && number >= PAUSED_FLEET_NUMBER) {
                used.add(number);
                used.add(number + 1);
            }
        }
        long nextNumber = PAUSED_FLEET_NUMBER;
        Object survival = g(sess(), "survival", null);
        PyDict renamed = new PyDict();
        List<Object> names = new ArrayList<>(paused.keySet());
        names.sort((a, b) -> ((String) a).compareTo((String) b));
        for (Object playerFleet : names) {
            Object record = paused.get(playerFleet);
            Object context = g(g(record, "battle"), 3L);
            Long number = fleetNumber(playerFleet);
            if (number == null || number < PAUSED_FLEET_NUMBER) {
                while (used.contains(nextNumber) || used.contains(nextNumber + 1)) nextNumber += 2;
                number = nextNumber;
                used.add(number);
                used.add(number + 1);
            }
            String newPlayer = "fleet" + number + "_" + zid();
            ctxSet(context, "player_fleet", newPlayer);
            if (eq(ctxGet(context, "kind"), "campaign")) {
                ctxSet(context, "enemy_fleet", "fleet" + (number + 1) + "_" + zid());
                setCampaignMapFlags(context, true);
            }
            if (oldHolds.containsKey(playerFleet)) holds.put(newPlayer, oldHolds.get(playerFleet));
            if (oldLost.containsKey(playerFleet)) lostUnits.put(newPlayer, oldLost.get(playerFleet));
            if (t(survival) && eq(g(survival, "player_fleet", null), playerFleet)) ((PyDict) survival).put("player_fleet", newPlayer);
            renamed.put(newPlayer, record);
        }
        sess().put("paused_battles", renamed);
    }

    // py: battle_engine.py prepare_paused_battles_for_page_load
    /** user_response: keeps unfinished battles over the page load and gives the client back their fleets. */
    public static void preparePausedBattlesForPageLoad(Object user) {
        Object survival = g(sess(), "survival", null);
        if (t(survival) && t(g(survival, "wave_won", null)) && dictOrEmpty(sess(), "fleets").containsKey(g(survival, "player_fleet", null))
                && !Boolean.TRUE.equals(BattleEngine.hasBattle())) {
            Object[] next = nextSurvivalWave(survival); // page load between two waves: continue with the next
            startSurvivalWave(survival, next[0], next[1]);
        }
        pauseCurrentBattle();
        for (Object record : new ArrayList<>(dictOrEmpty(sess(), "paused_battles").values())) {
            if (!t(g(record, "player_units", null))) finishBattle(g(g(record, "battle"), 3L)); // stashed without units by an older version
        }
        renamePausedFleets();
        PyDict paused = dictOrEmpty(sess(), "paused_battles");
        Set<Object> pausedMaps = new java.util.HashSet<>();
        for (Object record : paused.values()) {
            Object context = g(g(record, "battle"), 3L);
            if (eq(ctxGet(context, "kind"), "campaign")) pausedMaps.add(ctxGet(context, "map_name"));
        }
        PyDict active = (PyDict) g(g(g(g(user, "userInfo"), "world"), "campaign"), "active");
        for (Map.Entry<?, ?> e : new ArrayList<>(active.entrySet())) {
            if (!pausedMaps.contains(e.getKey()) && (Py.asLong(g(e.getValue(), "status")) & ~MAP_ISLAND_BITS) != 0)
                setCampaignMapFlags(battleContext(e.getKey(), null, Boolean.FALSE, null, null, null), false); // flags of a battle that is gone
        }
        for (Object playerFleet : new ArrayList<>(dictOrEmpty(sess(), "fleet_holds").keySet())) {
            if (!paused.containsKey(playerFleet)) releaseFleetUnits(playerFleet); // units of a battle that is gone
        }
        PyDict fleetInfo = new PyDict();
        for (Map.Entry<?, ?> e : paused.entrySet()) {
            Object info = g(e.getValue(), "info", null);
            fleetInfo.put(e.getKey(), t(info) ? info : new PyDict());
        }
        sess().put("fleet_info", fleetInfo);
        // units killed before the page load stay dead (a lost survival wave that is continued brings back its own)
        PyDict keptLost = new PyDict();
        for (Map.Entry<?, ?> e : dictOrEmpty(sess(), "lost_units").entrySet())
            if (paused.containsKey(e.getKey())) keptLost.put(e.getKey(), e.getValue());
        sess().put("lost_units", keptLost);
        // The client marks an ally "in battle" (time 0) when it's picked for a battle (PlayerAllies.addAlly). A resumed
        // battle skips that, and without alliesUsed its ally list stays null: winning the battle then throws in
        // startAllyTimer and the client hangs before the victory popup.
        Set<Object> allies = new LinkedHashSet<>();
        for (Object record : paused.values()) {
            Object a = g(record, "allies", null);
            if (t(a)) for (Object uid : asList(a)) if (!containsEq(allies, uid)) allies.add(uid);
        }
        PyList alliesUsed = new PyList();
        for (Object uid : allies) alliesUsed.add(Py.dict("uid", uid, "time", 0L));
        ((PyDict) g(g(user, "userInfo"), "player")).put("alliesUsed", alliesUsed.isEmpty() ? null : alliesUsed);
        PyList worldFleets = new PyList();
        for (Object record : paused.values())
            if (eq(ctxGet(g(g(record, "battle"), 3L), "kind"), "campaign")) worldFleets.addAll(clientCampaignFleets(record));
        ((PyDict) g(g(user, "userInfo"), "world")).put("fleets", worldFleets);
    }

    // ------------------------------------------------------------------ survival mode

    // py: battle_engine.py survival_enemy_fleet
    public static PyDict survivalEnemyFleet(Object waveIndex, Object units) {
        Object wave = GameSettings.lookupWave(SURVIVAL_SET, waveIndex);
        PyDict fleet = new PyDict();
        fleet.put("type", g(wave, "-unitType"));
        fleet.put("uid", 1L);
        fleet.put("name", "FleetName");
        fleet.put("status", 4096L); // survival enemy
        fleet.put("target", "");
        fleet.put("consumables", new PyList());
        fleet.put("inventory", new PyList());
        fleet.put("playerLevel", waveIndex);
        fleet.put("specialBits", null);
        fleet.put("lost", null);
        fleet.put("lastUnitLost", null);
        fleet.put("lastIndexLost", null);
        fleet.put("allies", null);
        fleet.put("battleTarget", null);
        fleet.put("battleTimestamp", null);
        fleet.put("ransomRandom", null);
        fleet.put("ransomResource", null);
        fleet.put("ransomAmount", null);
        fleet.put("units", units != null ? units : BattleEngine.encodeUnitStrings(BattleEngine.decodeUnitCountList(g(wave, "fleet"))));
        fleet.put("store", Py.list(0L));
        fleet.put("fleets", new PyList());
        fleet.put("upgrades", null);
        fleet.put("hp", null);
        fleet.put("invader", Boolean.TRUE);
        return fleet;
    }

    // py: battle_engine.py survival_last_wave
    public static long survivalLastWave() {
        PyList sets = new PyList();
        for (Object e : asList(g(g(g(GameSettings.gameSettings, "settings"), "survivalModeSets"), "set")))
            if (eq(g(e, "-name", null), SURVIVAL_SET)) sets.add(e);
        if (sets.size() != 1) throw PyException.valueError("expected one survival set " + SURVIVAL_SET);
        long max = Long.MIN_VALUE;
        for (Object w : asList(g(sets.get(0), "wave"))) max = Math.max(max, Py.asLong(g(w, "-index")));
        if (max == Long.MIN_VALUE) throw PyException.valueError("max() arg is an empty sequence");
        return max;
    }

    // py: battle_engine.py survival_context
    public static PyDict survivalContext(Object playerFleet) {
        return battleContext(null, null, Boolean.FALSE, "survival", playerFleet, "FleetName");
    }

    // py: battle_engine.py survival_response
    public static PyDict survivalResponse(long state, Object survival, Object enemyFleet, Object playerFleet) {
        PyDict storage = Py.dict("curSet", g(survival, "set"), "curWave", g(survival, "wave"), "curLoop", 0L,
                "curPlayerFleet", state == 3 ? playerFleet : null,
                "curEnemyFleet", state == 3 ? enemyFleet : null, "lastPlayedTime", 0L,
                "rewardRefreshCount", 0L, "rewards", new PyDict(), "rewardChanged", Boolean.FALSE);
        PyDict data = Py.dict("state", state, "storage", storage);
        if (enemyFleet != null) data.put("enemyWaveFleet", enemyFleet);
        if (playerFleet != null) data.put("playerFleet", playerFleet);
        return Py.dict("errorType", 0L, "userId", 1L, "metadata", Py.dict("newPVE", 0L), "data", data);
    }

    // py: battle_engine.py survival_player_fleet
    public static PyDict survivalPlayerFleet(Object survival, Object strengths, Object activeConsumables) {
        Object name = g(survival, "player_fleet");
        Object info = g(dictOrEmpty(sess(), "fleet_info"), name, new PyDict());
        return clientPlayerFleet(name, g(fleets(), name), strengths, activeConsumables,
                g(info, "status", FLEET_STATUS_SURVIVAL_PLAYER), null, null, new PyList(), g(info, "type", null));
    }

    // py: battle_engine.py next_survival_wave
    /** After a won wave: the player's units as the last wave left them (and ally effects like shields). */
    public static Object[] nextSurvivalWave(Object survival) {
        Object lastBattle = g(sess(), "last_battle", null);
        Object friendlyStrengths = t(lastBattle) && g(lastBattle, 0L) != null ? new PyList(asList(g(lastBattle, 0L))) : null;
        PyList allyConsumables = new PyList();
        if (t(lastBattle) && g(lastBattle, 2L) != null) {
            for (Object c : asList(g(lastBattle, 2L))) {
                Object target = g(c, 1L);
                if (t(target) && eq(g(target, 0L), "ally")) allyConsumables.add(c);
            }
        }
        ((PyDict) survival).put("wave", Py.add(g(survival, "wave"), 1L));
        return new Object[]{friendlyStrengths, allyConsumables};
    }

    // py: battle_engine.py start_survival_wave
    /** Next wave (or the lost wave again): the player fleet as it is now, a fresh enemy wave (LOAD_SURVIVAL_IN_PROGRESS). */
    public static PyDict startSurvivalWave(Object survival, Object friendlyStrengths, Object activeConsumables) {
        PyDict s = (PyDict) survival;
        s.put("wave_won", Boolean.FALSE);
        s.put("lost", Boolean.FALSE);
        s.put("wave_start", friendlyStrengths != null ? new PyList(asList(friendlyStrengths)) : null); // a copy (see class notes)
        pop(dictOrEmpty(sess(), "lost_units"), s.get("player_fleet")); // units killed in earlier waves stay dead
        PyDict enemyFleet = survivalEnemyFleet(s.get("wave"), null);
        BattleEngine.registerFleetnameFleet(enemyFleet);
        pauseCurrentBattle();
        sess().put("battle", Py.tuple(friendlyStrengths, null, friendlyStrengths != null ? activeConsumables : null,
                survivalContext(s.get("player_fleet"))));
        PyDict playerFleet = survivalPlayerFleet(survival, friendlyStrengths, activeConsumables);
        return survivalResponse(3, survival, enemyFleet, playerFleet);
    }

    // py: battle_engine.py load_survival_mode
    public static Object loadSurvivalMode(Object param) {
        PyDict session = sess();
        Object survival = g(session, "survival", null);
        Object survivalFleet = t(survival) ? g(survival, "player_fleet", null) : null;
        boolean inProgress = (t(survival) && t(survivalFleet) && fleets().containsKey(survivalFleet))
                || (t(survival) && dictOrEmpty(session, "paused_battles").containsKey(survivalFleet));

        if (Py.contains(param, "playerFleet")) { // units picked for the first wave
            if (survival == null) {
                survival = Py.dict("set", SURVIVAL_SET, "wave", 1L);
                session.put("survival", survival);
            }
            Object name = g(param, "playerFleetName");
            pauseCurrentBattle();
            fleets().put(name, g(g(param, "playerFleet"), "units"));
            rememberFleetInfo(name, g(param, "playerFleet"));
            recordFleetSources(name, g(g(param, "playerFleet"), "units"));
            pop(dictOrEmpty(session, "lost_units"), name);
            PyDict s = (PyDict) survival;
            s.put("player_fleet", name);
            s.put("lost", Boolean.FALSE);
            s.put("wave_won", Boolean.FALSE);
            s.put("wave_start", null);
            session.put("battle", Py.tuple(null, null, null, survivalContext(name)));
            return survivalResponse(1, survival, null, null);
        }

        if (t(g(param, "continueGame", null)) && t(survival) && fleets().containsKey(g(survival, "player_fleet", null))) {
            // units as they were when the wave started
            restoreLostUnits(g(survival, "player_fleet"));
            Object waveStart = g(survival, "wave_start", null);
            return startSurvivalWave(survival, waveStart != null ? new PyList(asList(waveStart)) : null, new PyList());
        }

        if (g(param, "set", null) == null && t(survival) && t(g(survival, "wave_won", null))
                && fleets().containsKey(g(survival, "player_fleet", null))) {
            Object[] next = nextSurvivalWave(survival);
            return startSurvivalWave(survival, next[0], next[1]);
        }

        // the Survival Mode screen: continue the paused game, or start a new one
        pauseCurrentBattle();
        if (inProgress && !t(g(survival, "lost", null))) {
            Object record = resumePausedBattle(g(survival, "player_fleet"));
            if (record != null) {
                Object battle = g(session, "battle");
                Object friendlyStrengths = g(battle, 0L), baddieStrengths = g(battle, 1L), activeConsumables = g(battle, 2L);
                Object enemyFleet = t(g(record, "enemy_fleet")) ? g(record, "enemy_fleet") : survivalEnemyFleet(g(survival, "wave"), null);
                BattleEngine.registerFleetnameFleet(enemyFleet);
                PyList codes = codesOf(g(enemyFleet, "units"));
                PyList indexes = aliveUnitIndexes(codes, baddieStrengths);
                PyDict clientEnemyFleet = new PyDict((Map<?, ?>) enemyFleet);
                clientEnemyFleet.put("units", clientUnitStrings(codes, baddieStrengths, "enemy", activeConsumables, indexes));
                clientEnemyFleet.put("consumables", clientFleetConsumables("enemy", activeConsumables, indexes));
                return survivalResponse(3, survival, clientEnemyFleet, survivalPlayerFleet(survival, friendlyStrengths, activeConsumables));
            }
        }

        if (t(survival) && t(g(survival, "player_fleet", null))) {
            finishBattle(survivalContext(g(survival, "player_fleet")));
            pop(dictOrEmpty(session, "lost_units"), g(survival, "player_fleet"));
        }
        survival = Py.dict("set", SURVIVAL_SET, "wave", 1L, "player_fleet", null);
        session.put("survival", survival);
        PyDict enemyFleet = survivalEnemyFleet(1L, null);
        BattleEngine.registerFleetnameFleet(enemyFleet);
        session.put("last_battle", null);
        return survivalResponse(2, survival, enemyFleet, null);
    }
}
