"""The World Embassy: its quests, and the immunity from invasions it gives."""
import copy

import pytest
from flask import session

import immunity
import quest_engine
from world_objects_test import app, world, action, empires_server

HOUR = 3600
ENEMY = 5805872924412502


@pytest.fixture
def clock(monkeypatch):
    class Clock:
        time = 1800000000

    monkeypatch.setattr(immunity, "now", lambda: Clock.time)
    return Clock


@pytest.fixture
def player(world, clock):
    session.sid = "0"
    user = session['user_object']
    user["pvp"] = {"invaders": {"pve": {"quest": True}}, "immunity": []}
    user["userInfo"]["player"].update(cash=10, level=20)
    return user


@pytest.fixture
def enemy(player, monkeypatch):
    """Another player's save."""
    user = copy.deepcopy(player)
    user["userInfo"]["player"]["uid"] = ENEMY
    monkeypatch.setattr(empires_server, "get_saves", lambda: [{"user_object": user}])
    monkeypatch.setattr(empires_server, "store_session", lambda save: None)
    monkeypatch.setattr(empires_server, "cancel_unstarted_invasions", lambda: None)
    return user


def open_quests(*names):
    session['quests'] = [{"name": n, "complete": False, "expired": False, "progress": [0], "completedTasks": 0} for n in names]


def test_embassy_comes_even_with_too_many_open_quests(player):
    stuck = [q["_name"] for q in quest_engine.quest_settings['quests']['quest'] if q["_name"].startswith("QT0")][:25]
    open_quests(*stuck)
    new_quests, meta = [], {"newPVE": 0}

    quest_engine.activate_unlocked_quests(new_quests, meta)
    quest_engine.merge_quest_progress(new_quests, session['quests'], "session quest")
    quest_engine.activate_unlocked_quests([], meta)  # the next page load

    assert sorted((q["name"], q["complete"]) for q in new_quests) == [("Q1093", True), ("Q1095", False)]
    assert player["userInfo"]["player"]["inventory"]["items"]["IMM"] == 1


def test_embassy_needs_level_7(player):
    player["userInfo"]["player"]["level"] = 6
    new_quests = []
    quest_engine.activate_unlocked_quests(new_quests, {"newPVE": 0})
    assert "Q1093" not in [q["name"] for q in new_quests]


def test_embassy_quests(player, enemy):
    open_quests("Q1095")
    player["userInfo"]["player"]["inventory"]["items"]["IMM"] = 1

    action("place", 0, "PVPImmunityBldg", "60,60,0", {"isGift": True, "referenceItem": None})
    assert {q["name"]: q["complete"] for q in session['quests']} == {"Q1095": True, "Q0810": False}

    empires_server.immunity_start_response()
    assert {q["name"]: q["complete"] for q in session['quests']} == {"Q1095": True, "Q0810": True}


def test_start_gives_18_hours_and_gives_up_occupied_islands(player, enemy, clock):
    me = "u" + str(empires_server.get_zid())
    enemy["pvp"]["invaders"][me] = {"status": immunity.STATUS_OCCUPIED}

    empires_server.immunity_start_response()

    assert immunity.immunity_end(player) == clock.time + 18 * HOUR
    assert me not in enemy["pvp"]["invaders"]
    empires_server.immunity_start_response()  # a second start changes nothing
    assert len(player["pvp"]["immunity"]["hIDs"]) == 1


def test_extending_costs_3_empire_points_and_adds_18_hours(player, enemy, clock):
    empires_server.immunity_extend_response()  # not immune yet
    assert player["userInfo"]["player"]["cash"] == 10

    empires_server.immunity_start_response()
    for _ in range(5):  # enough Empire Points for three
        empires_server.immunity_extend_response()

    assert player["userInfo"]["player"]["cash"] == 1
    assert immunity.immunity_end(player) == clock.time + 4 * 18 * HOUR

    player["userInfo"]["player"]["cash"] = 100
    for _ in range(9):
        empires_server.immunity_extend_response()
    assert len(player["pvp"]["immunity"]["hIDs"]) == immunity.CONTRIBUTORS
    assert player["userInfo"]["player"]["cash"] == 100 - 3 * 3


def test_immunity_runs_out(player, enemy, clock):
    empires_server.immunity_start_response()
    empires_server.immunity_extend_response()
    end = immunity.immunity_end(player)

    clock.time += 20 * HOUR  # the page is loaded after the first 18 hours
    immunity.update_immunity(player)
    assert immunity.immunity_end(player) == end == player["pvp"]["immunity"]["expTS"]
    assert player["pvp"]["immunity"]["hIDs"] == ["-1"]

    clock.time = end
    immunity.update_immunity(player)
    assert player["pvp"]["immunity"] == []
    assert immunity.immunity_end(player) == 0


def test_immune_player_cannot_be_invaded(player, enemy, clock):
    immunity.start_immunity(enemy)

    assert empires_server.occupation_place_response([ENEMY, 5, 5])["data"] == immunity.ERR_CANT_INVADE_IMMUNITY_ON
    assert list(enemy["pvp"]["invaders"]) == ["pve"]

    clock.time += 19 * HOUR
    assert empires_server.occupation_place_response([ENEMY, 5, 5])["data"] == []
    assert "u" + str(empires_server.get_zid()) in enemy["pvp"]["invaders"]


@pytest.fixture
def visit(enemy, monkeypatch):
    enemy["userInfo"].update(worldName="Enemy", titanName="Titan")
    me = copy.deepcopy(session['user_object'])
    monkeypatch.setattr(empires_server, "init_user", lambda: copy.deepcopy(me))
    return lambda mode: empires_server.load_world_response([str(ENEMY), None, mode])["data"]


def test_visitors_see_the_immunity(player, enemy, visit, clock):
    assert visit(0)["pvpImmunity"] == {"expTS": None}
    immunity.start_immunity(enemy)
    assert visit(0)["pvpImmunity"] == {"expTS": clock.time + 18 * HOUR}


def test_attacking_ends_the_own_immunity_and_starts_a_cooldown(player, enemy, visit, clock):
    empires_server.immunity_start_response()
    assert "pvpImmunityCooldown" not in visit(0)  # a friendly visit
    assert immunity.immunity_end(player)

    assert visit(immunity.VISIT_MODE_ATTACK)["pvpImmunityCooldown"] == clock.time + 6 * HOUR
    assert immunity.immunity_end(player) == 0
    empires_server.immunity_start_response()
    assert immunity.immunity_end(player) == 0  # not during the cooldown

    clock.time += 6 * HOUR
    empires_server.immunity_start_response()
    assert immunity.immunity_end(player)
    clock.time += 19 * HOUR
    assert "pvpImmunityCooldown" not in visit(immunity.VISIT_MODE_ATTACK)


def test_neighbor_list_shows_the_immunity(player, enemy, clock, monkeypatch):
    monkeypatch.setitem(empires_server.__dict__, "validate_save", lambda save: True)
    [neighbor] = empires_server.get_sessions_info([{"user_object": enemy, "profilePic": None}])
    assert (neighbor["pvpImmunityTimestamp"], neighbor["PVPIsImmune"]) == (None, False)

    immunity.start_immunity(enemy)
    [neighbor] = empires_server.get_sessions_info([{"user_object": enemy, "profilePic": None}])
    assert (neighbor["pvpImmunityTimestamp"], neighbor["PVPIsImmune"]) == (clock.time + 18 * HOUR, True)


def test_embassy_quests_leave_all_other_quests_alone(player, enemy):
    """Nothing leads to the three embassy quests but level 7, and nothing follows them."""
    chain = ["Q1093", "Q1095", "Q0810"]
    sequels = {q["_name"]: [s["_name"] for s in quest_engine.simple_list(q["sequels"]["sequel"])] if q["sequels"] else []
               for q in quest_engine.quest_settings['quests']['quest']}
    assert [sequels[name] for name in chain] == [["Q1095"], ["Q0810"], []]
    assert not [q for q in sequels if q not in chain and set(sequels[q]) & set(chain)]

    others = ["QT628", "QW228", "Q0763", "Q7070", "Q0212", "Q0695"]
    open_quests("Q1095", *others)
    before = copy.deepcopy(session['quests'][1:])
    player["userInfo"]["player"]["inventory"]["items"]["IMM"] = 1

    action("place", 0, "PVPImmunityBldg", "60,60,0", {"isGift": True, "referenceItem": None})
    empires_server.immunity_start_response()

    assert [q for q in session['quests'] if q["name"] in others] == before


def test_embassy_of_a_page_load_is_not_given_twice(player, monkeypatch):
    """The client adds the reward of every completed quest it is told about, and the save it gets has it already."""
    session.update(profilePic="x", save_version=empires_server.version, original_save_version=empires_server.version)
    monkeypatch.setattr(empires_server, "get_saves", lambda: [])
    monkeypatch.setattr(quest_engine, "get_saves", lambda: [])

    answer = empires_server.user_response()

    assert answer["data"]["userInfo"]["player"]["inventory"]["items"]["IMM"] == 1
    told = {q["name"]: q["complete"] for q in answer["metadata"]["QuestComponent"]}
    assert "Q1093" not in told and told["Q1095"] is False
    assert "Q1093" in answer["data"]["completedQuests"]
    assert not [name for name, complete in told.items() if complete and
                quest_engine.lookup_quest(name).get("_visible") == "false"]
