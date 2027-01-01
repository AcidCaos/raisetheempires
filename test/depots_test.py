"""Army, naval and air depots: storing units, taking them out, upgrades, quests, and depot units in battle."""
import pytest
from flask import g, session

import battle_engine
import depots
from quest_engine import new_quest, lookup_quest
from world_objects_test import app, world, action, saved_object, empires_server
from battle_test import setup_campaign_battle_with_three_ub96

ARMY, NAVY, AIR = "Warehouse Army 01", "Warehouse Navy 01", "Warehouse Air 01"


def depot(id=50, item_name=ARMY, **fields):
    return dict(saved_object(id, item_name, "60,60,0", '14'), **fields)


def store(depot_, code, **params):
    return action("add", depot_["id"], depot_["itemName"], depot_["position"], dict({"item": code, "facid": -1}, **params))


def inventory():
    return session['user_object']["userInfo"]["player"]["inventory"]["items"]


def test_unit_from_the_island_goes_into_the_depot(world):
    army = depot()
    world["objects"] = [army, saved_object(7, "infantry01", "1,1,0"), saved_object(8, "infantry01", "2,1,0")]

    assert store(army, "U01", itemid=8)["data"]["id"] == 50

    assert [o["id"] for o in world["objects"]] == [50, 7]
    assert army["items"] == {"U01": 1}


def test_unit_that_is_gone_or_in_a_battle_is_not_stored(world):
    army = depot()
    busy = dict(saved_object(7, "infantry01", "1,1,0"), data={"unit": 1})
    world["objects"] = [army, busy]

    store(army, "U01", itemid=7)
    store(army, "U01", itemid=99)

    assert world["objects"] == [army, busy]
    assert depots.depot_unit_count(army) == 0


@pytest.mark.parametrize("source", [depots.SOURCE_INVENTORY, depots.SOURCE_BUILDING])
def test_unit_from_the_inventory_goes_into_the_depot(world, source):
    army = depot()
    world["objects"] = [army]
    inventory()["U01"] = 1

    store(army, "U01", itemid=-1, source=source)

    assert "U01" not in inventory()
    assert army["items"] == {"U01": 1}


def test_unit_bought_into_the_depot_is_paid(world):
    army = depot()
    world["objects"] = [army]
    session['user_object']["userInfo"]["player"]["cash"] = 1000
    code, price = next((i["-code"], int(i["cost"]["-cash"])) for i in battle_engine.game_settings['settings']['items']['item']
                       if i.get("-subtype") == "army" and "-unitClass" in i and "-cash" in (i.get("cost") or {}))

    store(army, code, itemid=-1, source=depots.SOURCE_STORE)

    assert session['user_object']["userInfo"]["player"]["cash"] == 1000 - price
    assert army["items"] == {code: 1}


def test_full_depot_and_wrong_kind_of_unit_are_refused(world):
    army = depot(items={"U01": 4})  # tier 1 holds 4
    navy = depot(51, NAVY)
    world["objects"] = [army, navy, saved_object(7, "infantry01", "1,1,0")]

    store(army, "U01", itemid=7)
    store(navy, "U01", itemid=7)

    assert [o["id"] for o in world["objects"]] == [50, 51, 7]
    assert (army["items"], depots.depot_unit_count(navy)) == ({"U01": 4}, 0)


def test_unit_moves_between_depots_and_back_into_its_own(world):
    first, second = depot(items={"U01": 4}), depot(51)
    world["objects"] = [first, second]

    store(second, "U01", itemid=-1, facid=50)
    assert (first["items"], second["items"]) == ({"U01": 3}, {"U01": 1})

    first["items"] = {"U01": 4}
    store(first, "U01", itemid=-1, facid=50)  # picked up and dropped on the same, full depot
    assert first["items"] == {"U01": 4}


def test_unit_is_placed_from_the_depot(world):
    army = depot(items={"U01": 1})
    world["objects"] = [army]
    world["globalObjectId"] = 100

    result = action("placeFromWarehouse", 101, "infantry01", "5,5,0", {"warehouseIdNum": 50})

    assert result["data"]["id"] == 101
    assert army["items"] == {}
    assert [(o["id"], o["itemName"], o["position"]) for o in world["objects"][1:]] == [(101, "infantry01", "5,5,0")]

    action("placeFromWarehouse", 102, "infantry01", "6,5,0", {"warehouseIdNum": 50})  # nothing left in it

    assert len(world["objects"]) == 2
    assert world["globalObjectId"] == 102  # the client counted it


@pytest.mark.parametrize("item_name,upgrade,parts,capacity", [
    (ARMY, "XMD1", ["B241", "B245", "B246", "B242"], 8), (NAVY, "XND1", ["B241", "B245", "B242", "B246"], 8),
    (AIR, "XAD1", ["B241", "B245", "B242", "B246"], 8)])
def test_upgrade_uses_the_parts_and_adds_space(world, item_name, upgrade, parts, capacity):
    building = depot(item_name=item_name)
    world["objects"] = [building]
    inventory().update({part: 3 for part in parts})
    inventory()[parts[0]] = 5

    action("setState", 50, item_name, building["position"], {"referenceItem": upgrade})

    assert (building["state"], building["tier"], depots.depot_capacity(building)) == ("14", 2, capacity)
    assert [inventory().get(part, 0) for part in parts] == [2, 0, 0, 0]
    assert building["referenceItem"] is None


def test_depot_is_built_by_clicking(world):
    world["resources"].update({"coins": 100000, "wood": 100000})
    action("place", 0, ARMY, "60,60,0", {"isGift": False, "referenceItem": None})
    army = world["objects"][0]
    for _ in range(10):
        if army["state"] == "14":
            break
        action("setState", army["id"], ARMY, army["position"], {"referenceItem": None})

    assert army["state"] == "14"
    assert depots.depot_capacity(army) == 4


def test_depot_quests(world):
    army = depot()
    world["objects"] = [army, saved_object(7, "infantry01", "1,1,0")]
    session['quests'] = [new_quest(lookup_quest("QB134")), new_quest(lookup_quest("QB136"))]
    session['user_object']["experiments"].update(depots.DEPOT_EXPERIMENTS)
    assert session['quests'][0]["progress"] == [1, 1, 0]  # the depot was there before the quest

    store(army, "U01", itemid=7)
    action("setState", 50, ARMY, army["position"], {"referenceItem": "XMD1"})

    assert {q["name"]: q["complete"] for q in session['quests']} == {"QB134": True, "QB136": True}


def test_command_center_gives_a_free_tier(world):
    full, second = depot(tier=11), depot(51)
    world["objects"] = [full, second]

    assert depots.give_depot_bonus({"-className": "BuildingPartsCyber"})
    assert not depots.give_depot_bonus({"-className": "SimpleClick"})

    assert (full["tier"], second["tier"]) == (11, 2)


def test_every_page_load_switches_the_depots_on(world):
    items = [empires_server.lookup_item_by_name(name) for name in (ARMY, NAVY, AIR)]
    assert {i["requiredExperiment"]["-name"]: int(i["requiredExperiment"]["-variants"]) for i in items} == \
        depots.DEPOT_EXPERIMENTS


# -- battles ----------------------------------------------------------------------------------------------------------

def setup_battle_with_two_depot_units():
    """Three UB96: one in the inventory, none on the island, two in the air depot."""
    player_fleet, _ = setup_campaign_battle_with_three_ub96()
    air = {"id": 90, "itemName": AIR, "position": "1,1,0", "state": "14", "items": {"UB96": 2}}
    session['user_object']["userInfo"]["world"]["objects"] = [air]
    battle_engine.record_fleet_sources(player_fleet, session["fleets"][player_fleet])
    return player_fleet, air


def test_units_killed_in_battle_leave_the_depot():
    with app.test_request_context():
        player_fleet, air = setup_battle_with_two_depot_units()
        assert session["fleet_info"][player_fleet]["sources"] == [1, 2, 2]

        battle_engine.remove_killed_player_units([300, 300, 300], [300, 0, 300])

        assert air["items"] == {"UB96": 1}
        assert inventory()["UB96"] == 1


def test_island_units_fight_before_depot_units():
    with app.test_request_context():
        player_fleet, air = setup_battle_with_two_depot_units()
        name = battle_engine.lookup_item_by_code("UB96")["-name"]
        session['user_object']["userInfo"]["world"]["objects"].append(saved_object(8, name, "3,3,0"))

        assert battle_engine.unit_sources(None, ["UB96"] * 3, range(3)) == [1, 0, 2]


def test_depot_units_of_a_paused_battle_stay_held_and_die_after_the_resume():
    with app.test_request_context():
        _, air = setup_battle_with_two_depot_units()
        user = session['user_object']
        battle_engine.pause_current_battle()
        battle_engine.prepare_paused_battles_for_page_load(user)
        session["battle"], session["fleets"] = None, {}
        new_player = "fleet9000_%s" % battle_engine.get_zid()

        assert air["items"] == {"UB96": 2}  # the client takes the held ones off itself ("store" 2)
        assert battle_engine.free_depot_units() == {"UB96": 0}
        assert session["fleet_holds"][new_player]["store"] == {"0": 1, "1": 2, "2": 2}

        battle_engine.activate_battle_for({"id": [0, 1], "fleet": new_player,
                                           "target": "fleet9001_%s" % battle_engine.get_zid()})
        g.friendly_fleet = new_player
        battle_engine.remove_killed_player_units([300, 300, 300], [300, 0, 300])
        battle_engine.finish_battle(session["battle"][3])

        assert air["items"] == {"UB96": 1}
        assert battle_engine.free_depot_units() == {"UB96": 1}
        assert inventory()["UB96"] == 1


def test_survival_continue_puts_lost_units_back_into_the_depot():
    with app.test_request_context():
        player_fleet, air = setup_battle_with_two_depot_units()
        battle_engine.remove_killed_player_units([300, 300, 300], [300, 0, 0])
        assert air["items"] == {}

        battle_engine.restore_lost_units(player_fleet)

        assert air["items"] == {"UB96": 2}


def test_units_killed_in_an_invasion_leave_the_save(world):
    session.sid = "0"
    army = depot(items={"U01": 1})
    world["objects"] = [army, saved_object(7, "infantry01", "1,1,0")]
    session["fleets"] = {}
    inventory()["U01"] = 1
    name = "fleet24_%s" % battle_engine.get_zid()

    empires_server.load_challenge_response({"challengeFleetName": "FleetName", "challengeeFleet": {
        "name": name, "type": "army", "uid": str(battle_engine.get_zid()), "status": 8, "units": ["U01,30,0,%d,0" % i for i in range(3)]}})
    g.friendly_fleet = name
    battle_engine.remove_killed_player_units([30, 30, 30], [0, 0, 0])

    assert (inventory().get("U01", 0), [o["id"] for o in world["objects"]], army["items"]) == (0, [50], {})
