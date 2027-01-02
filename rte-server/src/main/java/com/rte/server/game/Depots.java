package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.util.Map;
import java.util.function.Consumer;

/**
 * Port of depots.py. Army, naval and air depots: buildings that store units (item className "Warehouse", client
 * WarehouseComponent). A depot's island object holds "items" ({unit code: count}) and "tier" (starts at 1, decides the
 * capacity). The units in it are not on the island, but can fight: a battle takes each unit from the inventory first,
 * then from the island, then from the depots (client Fleet.modifyUnitInventory), and the client empties the depot with
 * the lowest id first.
 */
public final class Depots {
    private Depots() {}

    /** The client only shows the depots (shop, inventory, quests) when these experiments have variant 3. */
    public static PyDict depotExperiments() {
        return Py.dict("empire_depot_army_master", 3L, "empire_depot_navy_master", 3L, "empire_depot_air_master", 3L);
    }

    private static final Map<String, String> DEPOT_CODES =
            Map.of("Warehouse Army 01", "WHA1", "Warehouse Navy 01", "WHN1", "Warehouse Air 01", "WHS1");

    public static final long SOURCE_STORE = 1L;  // MarketEvent: where a unit that is put into a depot comes from
    public static final long SOURCE_INVENTORY = 2L;
    public static final long SOURCE_BUILDING = 3L;  // just made in a factory, which the server already put into the inventory

    /** Finishing these buildings' parts also gives a depot one free tier (BuildingPartsCyberState, BuildingPartsAmityState). */
    private static final Map<String, String> DEPOT_BONUS_STATES = Map.of("BuildingPartsCyber", "WHA1", "BuildingPartsAmity", "WHN1");

    private static Object g(Object c, Object k) { return Py.get(c, k); }
    private static Object g(Object c, Object k, Object d) { return Py.get(c, k, d); }

    private static Object userInfo() { return g(g(Ctx.session(), "user_object"), "userInfo"); }

    private static PyList worldObjects() { return (PyList) g(g(userInfo(), "world"), "objects"); }

    private static PyDict unitInventory() { return (PyDict) g(g(g(userInfo(), "player"), "inventory"), "items"); }

    private static String depotCode(Object worldObject) {
        Object name = g(worldObject, "itemName");
        return name instanceof String ? DEPOT_CODES.get(name) : null;
    }

    // py: depots.py is_depot
    public static boolean isDepot(Object worldObject) { return depotCode(worldObject) != null; }

    // py: depots.py depots
    public static PyList depots(Object code) {
        PyList out = new PyList();
        for (Object o : worldObjects()) {
            String c = depotCode(o);
            if (c != null && (code == null || c.equals(code))) out.add(o);
        }
        out.sort((a, b) -> Long.compare(Py.asLong(g(a, "id")), Py.asLong(g(b, "id"))));
        return out;
    }

    // py: depots.py depot_by_id
    public static Object depotById(Object depotId) {
        for (Object d : depots(null)) if (Py.eq(g(d, "id"), depotId)) return d;
        return null;
    }

    // py: depots.py depot_tier
    public static long depotTier(Object depot) {
        Object tier = g(depot, "tier", null);
        return Py.truthy(tier) ? Py.asLong(tier) : 1L;
    }

    // py: depots.py depot_tiers
    private static PyList depotTiers(Object depot) {
        return (PyList) g(g(GameSettings.lookupItemByName(g(depot, "itemName")), "warehouseTiers"), "tier");
    }

    // py: depots.py depot_capacity
    public static long depotCapacity(Object depot) {
        PyList tiers = depotTiers(depot);
        return Py.asLong(tiers.get((int) Math.min(depotTier(depot), tiers.size()) - 1));
    }

    /** dict(depot.get("items") or {}) */
    private static PyDict itemsOf(Object depot) {
        Object items = g(depot, "items", null);
        return Py.truthy(items) ? new PyDict((Map<?, ?>) items) : new PyDict();
    }

    // py: depots.py depot_unit_count
    public static long depotUnitCount(Object depot) {
        long n = 0;
        for (Object count : itemsOf(depot).values()) n += Py.asLong(count);
        return n;
    }

    // py: depots.py add_depot_unit
    public static void addDepotUnit(Object depot, Object code) {
        PyDict items = itemsOf(depot);
        items.put(code, Py.add(g(items, code, 0L), 1L));
        Py.setItem(depot, "items", items);
    }

    // py: depots.py take_depot_unit
    /** Takes one unit out of this depot, or else (null) out of the first one that has it. Returns the depot, or null. */
    public static Object takeDepotUnit(Object code, Object depot) {
        for (Object d : depot == null ? depots(null) : Py.list(depot)) {
            PyDict items = itemsOf(d);
            if (Py.gt(g(items, code, 0L), 0L)) {
                items.put(code, Py.sub(items.get(code), 1L));
                if (!Py.truthy(items.get(code))) items.remove(code);
                Py.setItem(d, "items", items);
                return d;
            }
        }
        return null;
    }

    // py: depots.py depot_units
    /** All units in the depots: {code: count}. */
    public static PyDict depotUnits() {
        PyDict units = new PyDict();
        for (Object depot : depots(null))
            for (Map.Entry<Object, Object> e : itemsOf(depot).entrySet())
                units.put(e.getKey(), Py.add(g(units, e.getKey(), 0L), e.getValue()));
        return units;
    }

    // py: depots.py store_unit
    /** Puts a unit into the depot (TWarehouseAdd). Nothing happens when it doesn't fit or isn't there any more. */
    public static boolean storeUnit(Object depot, Object order, Consumer<Object> pay) {
        Object code = g(order, "item"), source = g(order, "source", null);
        Object unit = GameSettings.lookupItemByCode(code);
        if (!Py.eq(g(unit, "-subtype", null), g(GameSettings.lookupItemByName(g(depot, "itemName")), "-warehouseType"))) {
            System.out.println("WARNING: depot " + g(depot, "id") + " can't store " + code);
            return false;
        }
        Object fromDepot = depotById(g(order, "facid", null));
        if (fromDepot != depot && depotUnitCount(depot) >= depotCapacity(depot)) {
            System.out.println("WARNING: depot " + g(depot, "id") + " is full, not storing " + code);
            return false;
        }
        if (fromDepot != null) {
            if (takeDepotUnit(code, fromDepot) == null) {
                System.out.println("WARNING: " + code + " is not in depot " + g(fromDepot, "id"));
                return false;
            }
        } else if (Py.eq(source, SOURCE_STORE)) {
            PyDict cost = new PyDict();
            Object cash = g(g(unit, "cost", new PyDict()), "-cash", null);
            if (cash != null) cost.put("-cash", cash);
            pay.accept(cost);  // like a unit placed from the shop
        } else if (Py.eq(source, SOURCE_INVENTORY) || Py.eq(source, SOURCE_BUILDING)) {
            PyDict inventory = unitInventory();
            if (Py.gt(g(inventory, code, 0L), 0L)) {
                inventory.put(code, Py.sub(inventory.get(code), 1L));
                if (!Py.truthy(inventory.get(code))) inventory.remove(code);
            } else {  // like placing it on the island: the server doesn't know about every reward the client gives
                System.out.println("ERROR: Storing " + code + " from inventory but not in inventory. Ignoring for now.");
            }
        } else {
            PyList objects = worldObjects();
            Object itemId = g(order, "itemid", null);
            int at = -1;
            for (int i = 0; i < objects.size() && at < 0; i++)
                if (Py.eq(g(objects.get(i), "id"), itemId) && Py.eq(g(objects.get(i), "itemName"), g(unit, "-name"))) at = i;
            Object data = at < 0 ? null : g(objects.get(at), "data", null);
            if (at < 0 || (Py.truthy(data) && Py.truthy(g(data, "unit", null)))) {
                System.out.println("WARNING: unit " + itemId + " " + code + " is not free on the island");
                return false;
            }
            objects.remove(at);
        }
        addDepotUnit(depot, code);
        return true;
    }

    // py: depots.py raise_depot_tier
    private static boolean raiseDepotTier(Object depot) {
        if (depotTier(depot) >= depotTiers(depot).size()) return false;
        Py.setItem(depot, "tier", depotTier(depot) + 1);
        return true;
    }

    // py: depots.py upgrade_depot
    /** The client does this once it has all parts of the upgrade, and takes them out of its inventory. */
    public static boolean upgradeDepot(Object depot, Object upgradeCode) {
        if (!raiseDepotTier(depot)) return false;
        if (!Py.truthy(upgradeCode)) return true;
        PyDict inventory = unitInventory();
        for (Object part : (Iterable<?>) g(GameSettings.lookupItemByCode(upgradeCode), "part", new PyList())) {
            Object code = g(part, "-code");
            Object left = Py.sub(g(inventory, code, 0L), Py.asLong(g(part, "-countv1", g(part, "-count", 0L))));
            if (Py.le(left, 0L)) inventory.remove(code);
            else inventory.put(code, left);
        }
        return true;
    }

    // py: depots.py give_depot_bonus
    /** One free tier for the first depot of the type that isn't at its highest tier yet (ZGameUtils.getWareHouse). */
    public static boolean giveDepotBonus(Object state) {
        Object className = g(state, "-className", null);
        String code = className instanceof String ? DEPOT_BONUS_STATES.get(className) : null;
        if (code == null) return false;
        for (Object depot : depots(code)) if (raiseDepotTier(depot)) return true;
        return false;
    }

    // py: depots.py count_upgraded_depots
    public static long countUpgradedDepots(Object code, Object minimumTier) {
        long n = 0;
        for (Object d : depots(code)) if (depotTier(d) >= Py.asLong(minimumTier)) n++;
        return n;
    }

    // py: depots.py count_stored_units
    public static long countStoredUnits(Object code) {
        long n = 0;
        for (Object d : depots(code)) n += depotUnitCount(d);
        return n;
    }
}
