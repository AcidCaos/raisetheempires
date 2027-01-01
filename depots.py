"""Army, naval and air depots: buildings that store units (item className "Warehouse", client WarehouseComponent).

A depot's island object holds "items" ({unit code: count}) and "tier" (starts at 1, decides the capacity). The units in it
are not on the island, but can fight: a battle takes each unit from the inventory first, then from the island, then from
the depots (client Fleet.modifyUnitInventory), and the client empties the depot with the lowest id first.
"""
from flask import session

from game_settings import lookup_item_by_code, lookup_item_by_name

# The client only shows the depots (shop, inventory, quests) when these experiments have variant 3.
DEPOT_EXPERIMENTS = {"empire_depot_army_master": 3, "empire_depot_navy_master": 3, "empire_depot_air_master": 3}

DEPOT_CODES = {"Warehouse Army 01": "WHA1", "Warehouse Navy 01": "WHN1", "Warehouse Air 01": "WHS1"}

SOURCE_STORE = 1  # MarketEvent: where a unit that is put into a depot comes from
SOURCE_INVENTORY = 2
SOURCE_BUILDING = 3  # just made in a factory, which the server already put into the inventory

# Finishing these buildings' parts also gives a depot one free tier (BuildingPartsCyberState, BuildingPartsAmityState)
DEPOT_BONUS_STATES = {"BuildingPartsCyber": "WHA1", "BuildingPartsAmity": "WHN1"}


def world_objects():
    return session['user_object']["userInfo"]["world"]["objects"]


def unit_inventory():
    return session['user_object']["userInfo"]["player"]["inventory"]["items"]


def is_depot(world_object):
    return world_object["itemName"] in DEPOT_CODES


def depots(code=None):
    return sorted([o for o in world_objects() if is_depot(o) and code in (None, DEPOT_CODES[o["itemName"]])],
                  key=lambda o: int(o["id"]))


def depot_by_id(depot_id):
    return next((d for d in depots() if d["id"] == depot_id), None)


def depot_tier(depot):
    return int(depot.get("tier") or 1)


def depot_tiers(depot):
    return [int(capacity) for capacity in lookup_item_by_name(depot["itemName"])["warehouseTiers"]["tier"]]


def depot_capacity(depot):
    tiers = depot_tiers(depot)
    return tiers[min(depot_tier(depot), len(tiers)) - 1]


def depot_unit_count(depot):
    return sum((depot.get("items") or {}).values())


def add_depot_unit(depot, code):
    items = dict(depot.get("items") or {})
    items[code] = items.get(code, 0) + 1
    depot["items"] = items


def take_depot_unit(code, depot=None):
    """Takes one unit out of this depot, or else out of the first one that has it. Returns the depot, or None."""
    for d in depots() if depot is None else [depot]:
        items = dict(d.get("items") or {})
        if items.get(code, 0) > 0:
            items[code] -= 1
            if not items[code]:
                del items[code]
            d["items"] = items
            return d
    return None


def depot_units():
    """All units in the depots: {code: count}."""
    units = {}
    for depot in depots():
        for code, count in (depot.get("items") or {}).items():
            units[code] = units.get(code, 0) + count
    return units


def store_unit(depot, order, pay):
    """Puts a unit into the depot (TWarehouseAdd). Nothing happens when it doesn't fit or isn't there any more."""
    code, source = order["item"], order.get("source")
    unit = lookup_item_by_code(code)
    if unit.get("-subtype") != lookup_item_by_name(depot["itemName"])["-warehouseType"]:
        print("WARNING: depot", depot["id"], "can't store", code)
        return False

    from_depot = depot_by_id(order.get("facid"))
    if from_depot is not depot and depot_unit_count(depot) >= depot_capacity(depot):
        print("WARNING: depot", depot["id"], "is full, not storing", code)
        return False

    if from_depot is not None:
        if take_depot_unit(code, from_depot) is None:
            print("WARNING:", code, "is not in depot", from_depot["id"])
            return False
    elif source == SOURCE_STORE:
        pay({k: v for k, v in unit.get("cost", {}).items() if k == "-cash"})  # like a unit placed from the shop
    elif source in (SOURCE_INVENTORY, SOURCE_BUILDING):
        inventory = unit_inventory()
        if inventory.get(code, 0) > 0:
            inventory[code] -= 1
            if not inventory[code]:
                del inventory[code]
        else:  # like placing it on the island: the server doesn't know about every reward the client gives
            print("ERROR: Storing", code, "from inventory but not in inventory. Ignoring for now.")
    else:
        world_unit = next((o for o in world_objects() if o["id"] == order.get("itemid") and
                           o["itemName"] == unit["-name"]), None)
        if world_unit is None or (world_unit.get("data") or {}).get("unit"):
            print("WARNING: unit", order.get("itemid"), code, "is not free on the island")
            return False
        world_objects().remove(world_unit)

    add_depot_unit(depot, code)
    print("Depot", depot["id"], "stores", code, "-", depot_unit_count(depot), "of", depot_capacity(depot))
    return True


def raise_depot_tier(depot):
    if depot_tier(depot) >= len(depot_tiers(depot)):
        return False
    depot["tier"] = depot_tier(depot) + 1
    print("Depot", depot["id"], "upgraded to tier", depot["tier"], "- capacity", depot_capacity(depot))
    return True


def upgrade_depot(depot, upgrade_code):
    """The client does this once it has all parts of the upgrade, and takes them out of its inventory."""
    if not raise_depot_tier(depot):
        return False
    inventory = unit_inventory()
    for part in lookup_item_by_code(upgrade_code).get("part", []) if upgrade_code else []:
        left = inventory.get(part["-code"], 0) - int(part.get("-countv1", part.get("-count", 0)))
        inventory[part["-code"]] = left
        if left <= 0:
            del inventory[part["-code"]]
    return True


def give_depot_bonus(state):
    """One free tier for the first depot of the type that isn't at its highest tier yet (ZGameUtils.getWareHouse)."""
    code = DEPOT_BONUS_STATES.get(state.get("-className"))
    return code is not None and any(raise_depot_tier(depot) for depot in depots(code))


def count_upgraded_depots(code, minimum_tier):
    return len([d for d in depots(code) if depot_tier(d) >= int(minimum_tier)])


def count_stored_units(code):
    return sum(depot_unit_count(d) for d in depots(code))
