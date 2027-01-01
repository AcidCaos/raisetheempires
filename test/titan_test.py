"""The player's Titan in battle: its parts are saved under another code than they fight with."""
import pytest
from flask import g, session

import battle_engine
from battle_test import app, setup_paused_campaign_battle

HEAD, LEFT_ARM, RIGHT_ARM, LEFT_SHOULDER = "PT01", "PT10", "PT20", "PT12"  # saved as PT50, PT60, PT60, PT62


@pytest.fixture
def titan():
    """A campaign battle with a Titan; the inventory has its four parts and a spare arm."""
    with app.test_request_context():
        player_fleet, _ = setup_paused_campaign_battle()
        session["fleets"][player_fleet] = ["%s,600,0,%d,0" % (code, i) for i, code in
                                           enumerate([LEFT_ARM, LEFT_SHOULDER, HEAD, RIGHT_ARM])]
        session['user_object']["userInfo"]["player"]["inventory"]["items"] = {"PT50": 1, "PT60": 3, "PT62": 1}
        session["battle"] = ([600] * 4, [100, 170, 150], [], session["battle"][3])
        battle_engine.remember_fleet_info(player_fleet, {"status": 104, "type": "army", "uid": str(battle_engine.get_zid())})
        battle_engine.record_fleet_sources(player_fleet, session["fleets"][player_fleet])
        g.friendly_fleet = player_fleet
        yield player_fleet


def inventory():
    return {k: v for k, v in session['user_object']["userInfo"]["player"]["inventory"]["items"].items() if v}


@pytest.mark.parametrize("code,saved_as", [(HEAD, "PT50"), (LEFT_ARM, "PT60"), (RIGHT_ARM, "PT60"), ("PT60", "PT60"),
                                           ("U01", "U01")])
def test_code_of_a_battle_unit_in_the_save(code, saved_as):
    assert battle_engine.save_unit_code(code) == saved_as


def test_titan_parts_come_from_the_inventory(titan):
    assert session["fleet_info"][titan]["sources"] == [battle_engine.FLEET_UNIT_IN_INVENTORY] * 4


def test_killed_arms_and_shoulders_leave_the_save(titan):
    battle_engine.remove_killed_player_units([600] * 4, [0, 600, 600, 600])
    assert inventory() == {"PT50": 1, "PT60": 2, "PT62": 1}

    battle_engine.remove_killed_player_units([0, 600, 600, 600], [0, 0, 600, 0])
    assert inventory() == {"PT50": 1, "PT60": 1}


def test_killed_head_comes_back_when_the_rest_of_the_titan_survives(titan):
    battle_engine.remove_killed_player_units([600] * 4, [0, 600, 0, 600])
    battle_engine.finish_battle(session["battle"][3])

    assert inventory() == {"PT50": 1, "PT60": 2, "PT62": 1}


def test_the_whole_titan_is_lost_with_the_battle(titan):
    battle_engine.remove_killed_player_units([600] * 4, [600, 600, 0, 600])  # the head dies first
    battle_engine.remove_killed_player_units([600, 600, 0, 600], [0, 0, 0, 0])
    battle_engine.finish_battle(session["battle"][3])

    assert inventory() == {"PT60": 1}


def test_titan_parts_killed_after_a_resume(titan):
    user = session['user_object']
    battle_engine.pause_current_battle()
    battle_engine.prepare_paused_battles_for_page_load(user)
    session["battle"], session["fleets"] = None, {}
    assert inventory() == {"PT60": 1}  # the Titan is held for the paused battle

    name = "fleet9000_%s" % battle_engine.get_zid()
    battle_engine.activate_battle_for({"id": [0, 1], "fleet": name, "target": "fleet9001_%s" % battle_engine.get_zid()})
    g.friendly_fleet = name
    battle_engine.remove_killed_player_units([600] * 4, [0, 600, 0, 600])
    battle_engine.finish_battle(session["battle"][3])

    assert inventory() == {"PT50": 1, "PT60": 2, "PT62": 1}


def test_survival_continue_brings_titan_parts_back(titan):
    battle_engine.remove_killed_player_units([600] * 4, [0, 0, 0, 0])
    assert inventory() == {"PT60": 1}

    battle_engine.restore_lost_units(titan)

    assert inventory() == {"PT50": 1, "PT60": 3, "PT62": 1}


def test_research_of_a_titan_part_counts_for_both_sides(titan):
    session['user_object']["userInfo"]["world"]["research"] = {"PT60": ["X1", "X2"]}

    assert battle_engine.unit_research(LEFT_ARM) == battle_engine.unit_research(RIGHT_ARM) == ["X1", "X2"]
    assert battle_engine.research_upgrades([LEFT_ARM, HEAD], [0, 1]) == {LEFT_ARM: "X1,X2"}
