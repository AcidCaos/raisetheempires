"""Buying and keeping resources: Coins, Lumber (wood), Oil, the five ores, Energy, Element Z and Empire Points."""
import json
import math
import sqlite3
import threading
import time
import http.cookiejar
import urllib.request
from pathlib import Path

import msgspec
import pytest
from flask import Flask, session
from pyamf import remoting
from werkzeug.serving import make_server

empires_server = __import__('empires-server')
import save_engine
from game_settings import lookup_item_by_code

app = Flask(__name__)
app.secret_key = 'test'

TEST_DIR = Path(__file__).parent
ORES = ["aluminum", "copper", "gold", "iron", "uranium"]

# (item code, resource, amount bought) - the "variable" items the (+) buttons and the "buy what's missing" popup use,
# priced per unit (coins 0.01 EP, wood/oil 0.1 EP, native ore 1 EP, other ores 1.2 EP), and the fixed packs.
PURCHASES = [("VR00", "coins", 1000), ("VR01", "wood", 30), ("VR02", "oil", 30)] + \
            [("VR0%d" % (3 + i), ore, 4) for i, ore in enumerate(ORES)] + \
            [("VR1%d" % (3 + i), ore, 4) for i, ore in enumerate(ORES)] + \
            [("RS08", "coins", 1), ("RS16", "coins", 1), ("RS06", "wood", 1), ("RS17", "wood", 1), ("RS07", "oil", 1),
             ("RS18", "oil", 1)] + [("RS0%d" % (1 + i), ore, 1) for i, ore in enumerate(ORES)]


@pytest.fixture
def player_session():
    with app.test_request_context():
        with open(TEST_DIR / 'init_user.json', 'r') as f:
            session['user_object'] = json.load(f)
        session['quests'] = []
        yield session['user_object']["userInfo"]["player"], session['user_object']["userInfo"]["world"]["resources"]


def bought_amount(code, amount):
    return amount * int(lookup_item_by_code(code).get("resourceYield", "1"))


def ep_cost(code, amount):
    return math.ceil(float(lookup_item_by_code(code)["cost"]["-cash"]) * amount)


@pytest.mark.parametrize("code,resource,amount", PURCHASES)
def test_buy_resource_with_empire_points(player_session, code, resource, amount):
    player, resources = player_session
    player["cash"] = 1000
    before = resources[resource]

    empires_server.buy_item({"newPVE": 0}, code, amount)

    assert resources[resource] == before + bought_amount(code, amount)
    assert player["cash"] == 1000 - ep_cost(code, amount)


@pytest.mark.parametrize("code,resource,amount", PURCHASES)
def test_buy_resource_when_it_ran_out(player_session, code, resource, amount):
    player, resources = player_session
    player["cash"] = 1000
    resources[resource] = 0

    empires_server.buy_item({"newPVE": 0}, code, amount)

    assert resources[resource] == bought_amount(code, amount)


@pytest.mark.parametrize("code,resource,amount", PURCHASES)
def test_buy_resource_without_enough_empire_points_is_refused(player_session, code, resource, amount):
    player, resources = player_session
    player["cash"] = ep_cost(code, amount) - 1
    before = resources[resource]

    empires_server.buy_item({"newPVE": 0}, code, amount)

    assert resources[resource] == before
    assert player["cash"] == ep_cost(code, amount) - 1


@pytest.mark.parametrize("ore", ORES)
def test_buy_ore_with_coins_needs_the_coins(player_session, ore):
    player, resources = player_session
    code = "RS1%d" % (1 + ORES.index(ore))  # 10 ore for 4000 coins
    resources["coins"] = 3999
    before = resources[ore]

    empires_server.buy_items_response({"itemData": {code: 1}})

    assert resources[ore] == before
    assert resources["coins"] == 3999

    resources["coins"] = 4000
    empires_server.buy_items_response({"itemData": {code: 1}})

    assert resources[ore] == before + 10
    assert resources["coins"] == 0


def test_buy_several_missing_resources_at_once(player_session):
    player, resources = player_session
    player["cash"] = 100
    resources.update({"coins": 0, "wood": 0, "oil": 0})

    # "Buy the missing resources" popup (TBuyItems) for a building that needs 500 coins, 20 wood and 10 oil
    empires_server.buy_items_response({"itemData": {"VR00": 500, "VR01": 20, "VR02": 10}, "useCash": True,
                                       "needResources": True})

    assert (resources["coins"], resources["wood"], resources["oil"]) == (500, 20, 10)
    assert player["cash"] == 100 - 5 - 2 - 1


def test_buy_energy_pack(player_session):
    player, resources = player_session
    player["cash"] = 100

    empires_server.buy_item({"newPVE": 0}, "EN5", 1)  # 10 energy for 10 EP, used from the inventory afterwards

    assert player["inventory"]["items"]["EN5"] == 1
    assert player["cash"] == 90


def test_energy_refill_is_free(player_session):
    player, resources = player_session
    player["energy"] = 3

    empires_server.purchase_energy_refill_response({})

    assert player["energy"] == player["energyMax"]
    assert player["cash"] == 15


@pytest.mark.parametrize("level,cap", [(1, 0), (19, 0), (20, 5), (23, 5), (24, 6), (40, 10), (60, 15), (99, 15)])
def test_element_z_cap(player_session, level, cap):
    player, resources = player_session
    player["level"] = level

    assert empires_server.mana_cap() == cap


def test_element_z_refill_is_free_and_fills_to_the_cap(player_session):
    player, resources = player_session
    player["level"] = 40
    player["mana"]["value"] = 2

    empires_server.purchase_mana_refill_response()

    assert player["mana"]["value"] == 10
    assert player["cash"] == 15


def test_element_z_refill_keeps_more_than_the_cap(player_session):
    player, resources = player_session
    player["level"] = 40
    player["mana"]["value"] = 100

    empires_server.purchase_mana_refill_response()

    assert player["mana"]["value"] == 100


def test_values_are_kept_within_0_and_the_game_limit(player_session):
    player, resources = player_session
    resources.update({"coins": -300, "wood": -1, "oil": 5, "energy": -7, "aluminum": 2 ** 31, "copper": -5})
    player["cash"] = -15
    player["energy"] = -2.0
    player["mana"]["value"] = -4

    empires_server.keep_save_values_in_range()

    assert resources == {"coins": 0, "wood": 0, "oil": 5, "energy": 0, "aluminum": 2147483647, "copper": 0,
                         "gold": 0, "iron": 0, "uranium": 0}
    assert (player["cash"], player["energy"], player["mana"]["value"]) == (0, 0.0, 0)


# -- through the gateway, with a real save database ------------------------------------------------------------------

@pytest.fixture(scope="module")
def game_server(tmp_path_factory, monkeypatch_module):
    """The real Flask app with its SQLite session store in a temporary folder, served by a threaded server."""
    save_engine.set_crash_log(False)
    monkeypatch_module.setattr(empires_server.settings, "crash_log", False)  # no log.txt editor on errors
    monkeypatch_module.setattr(empires_server, "report_other_log", lambda *args: None)
    monkeypatch_module.setattr(empires_server, "report_world_log", lambda *args: None)
    db_path = tmp_path_factory.mktemp("saves") / "save.db"
    server_app = empires_server.app
    server_app.config['SQLALCHEMY_DATABASE_URI'] = f"sqlite:///{db_path}"
    empires_server.db.init_app(server_app)
    empires_server.sess.init_app(server_app)
    server_app.session_interface = empires_server.AssetSkippingSessionInterface(server_app.session_interface)
    with server_app.app_context():
        empires_server.db.create_all()
    server = make_server('127.0.0.1', 0, server_app, threaded=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield server.server_port, db_path
    server.shutdown()


@pytest.fixture(scope="module")
def monkeypatch_module():
    with pytest.MonkeyPatch.context() as mp:
        yield mp


class Player:
    """One browser: keeps the session cookie and talks to the gateway like the game does."""

    def __init__(self, port, db_path):
        self.port, self.db_path = port, db_path
        self.cookies = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))

    def call(self, function_name, *params):
        envelope = remoting.Envelope(3)
        envelope.bodies = [('/1', remoting.Request('BaseService.dispatchBatch', body=[{'flashRevision': None}, [
            {'transaction': None, 'sequence': 1, 'stamp': 0, 'params': list(params),
             'functionName': function_name}], 0], envelope=envelope))]
        request = urllib.request.Request(f"http://127.0.0.1:{self.port}/127.0.0.1flashservices/gateway.php",
                                         data=remoting.encode(envelope).getvalue(),
                                         headers={'Content-Type': 'application/x-amf'})
        return remoting.decode(self.opener.open(request).read()).bodies[0][1].body['data']

    def get(self, path):
        return self.opener.open(f"http://127.0.0.1:{self.port}{path}").read()

    def start(self):
        self.call('UserService.initUser')
        return self

    def buy(self, code, amount):
        self.call('UserService.buyItem', {'code': code, 'amount': amount, 'useCash': True})

    def saved(self):
        """This player's EP and resources as they are in the save database right now."""
        [sid] = [c.value for c in self.cookies if c.name == "session"]
        [(data,)] = sqlite3.connect(self.db_path).execute("select data from sessions where session_id = ?",
                                                           ("session:" + sid,)).fetchall()
        save = empires_server.decode_objects(msgspec.msgpack.Decoder().decode(data))
        return save['user_object']["userInfo"]["player"], save['user_object']["userInfo"]["world"]["resources"]


def test_bought_coins_are_saved_and_survive_a_reload(game_server):
    player = Player(*game_server).start()

    player.buy('RS11', 1)  # 10 aluminum for 4000 coins: 1000 coins left
    player.buy('VR00', 1000)  # (+) on the coin bar at level 1: 1000 coins for 10 EP
    cash, coins = player.saved()[0]["cash"], player.saved()[1]["coins"]
    assert (cash, coins) == (5, 2000)

    reloaded = player.call('UserService.initUser')[0]["data"]  # reloading the page
    assert reloaded["userInfo"]["player"]["cash"] == 5
    assert reloaded["userInfo"]["world"]["resources"]["coins"] == 2000


def test_empire_points_never_go_negative(game_server):
    player = Player(*game_server).start()

    player.buy('VR00', 1000)  # 10 of the 15 EP
    player.buy('VR00', 1000)  # only 5 EP left: refused
    player.buy('RS08', 1)

    assert player.saved()[0]["cash"] == 5
    assert player.saved()[1]["coins"] == 6000


def test_get_empire_points_adds_10000_up_to_the_game_limit(game_server):
    player = Player(*game_server).start()

    player.get('/gazillionaire')
    assert player.saved()[0]["cash"] == 15 + 10000

    player.get('/patch/user_object/userInfo/player/cash/int/2147480000')  # save editor
    player.get('/gazillionaire')
    assert player.saved()[0]["cash"] == 2147483647


def test_get_empire_points_during_a_game_request_is_not_lost(game_server, monkeypatch):
    player = Player(*game_server).start()
    slow_buy = empires_server.buy_item_response

    def buy_item_response(param):  # a game request that takes a while
        time.sleep(1)
        return slow_buy(param)

    monkeypatch.setattr(empires_server, "buy_item_response", buy_item_response)

    game = threading.Thread(target=player.buy, args=('VR00', 100))
    game.start()
    time.sleep(0.3)
    player.get('/gazillionaire')  # clicking "Get Empire Points" while the game request runs
    game.join()

    assert player.saved()[0]["cash"] == 15 - 1 + 10000
    assert player.saved()[1]["coins"] == 5000 + 100


# -- a batch the client sends again must not be carried out twice ------------------------------------------------------

def send_batch(player, retry, sequence, *calls):
    """Sends (function name, params...) calls in one batch, like the client's TransactionManager does."""
    envelope = remoting.Envelope(3)
    envelope.bodies = [('/%d' % (sequence + retry), remoting.Request('BaseService.dispatchBatch', body=[
        {'flashRevision': None},
        [{'transaction': None, 'sequence': sequence + i, 'stamp': 1798797581160.5 + sequence, 'params': list(params),
          'functionName': name} for i, (name, *params) in enumerate(calls)], retry], envelope=envelope))]
    request = urllib.request.Request(f"http://127.0.0.1:{player.port}/127.0.0.1flashservices/gateway.php",
                                     data=remoting.encode(envelope).getvalue(),
                                     headers={'Content-Type': 'application/x-amf'})
    target, body = remoting.decode(player.opener.open(request).read()).bodies[0]
    return target, body.body['data']


def saved_session(player):
    [sid] = [c.value for c in player.cookies if c.name == "session"]
    [(data,)] = sqlite3.connect(player.db_path).execute("select data from sessions where session_id = ?",
                                                         ("session:" + sid,)).fetchall()
    return empires_server.decode_objects(msgspec.msgpack.Decoder().decode(data))


def saved_world(player):
    return saved_session(player)['user_object']["userInfo"]["world"]


def place_house(position):
    return 'WorldService.performAction', 'place', {'id': 0, 'itemName': 'Brick House', 'position': position}, \
        [{'isGift': True, 'referenceItem': None}]


def houses(world):
    return [(e["id"], e["position"]) for e in world["objects"] if e["itemName"] == 'Brick House']


def test_resent_batch_is_carried_out_once(game_server):
    player = Player(*game_server).start()
    first_id = saved_world(player)["globalObjectId"] + 1

    target, answer = send_batch(player, 0, 20, place_house('90,90,0'))
    resent_target, resent_answer = send_batch(player, 1, 20, place_house('90,90,0'))  # the answer got lost

    assert houses(saved_world(player)) == [(first_id, '90,90,0')]
    assert resent_answer[0]["data"]["id"] == answer[0]["data"]["id"] == first_id
    assert target != resent_target  # answers the new request


def test_next_batch_after_a_resend_is_carried_out(game_server):
    player = Player(*game_server).start()
    first_id = saved_world(player)["globalObjectId"] + 1

    send_batch(player, 0, 20, place_house('90,90,0'))
    send_batch(player, 1, 20, place_house('90,90,0'))
    send_batch(player, 0, 21, place_house('95,95,0'))

    assert houses(saved_world(player)) == [(first_id, '90,90,0'), (first_id + 1, '95,95,0')]


@pytest.mark.parametrize("crash_at", [1, 2])
def test_failed_batch_leaves_the_save_alone_and_works_when_resent(game_server, monkeypatch, crash_at):
    player = Player(*game_server).start()
    before = saved_world(player)
    click_next_state, calls = empires_server.click_next_state, []

    def crash_once(*args, **kwargs):
        calls.append(1)
        if len(calls) == crash_at:
            raise RuntimeError("test crash")
        return click_next_state(*args, **kwargs)

    monkeypatch.setattr(empires_server, "click_next_state", crash_once)
    batch = place_house('90,90,0'), place_house('95,95,0')

    with pytest.raises(Exception):
        send_batch(player, 0, 20, *batch)
    assert saved_world(player) == before  # not even the first house or the id counter

    send_batch(player, 1, 20, *batch)
    first_id = before["globalObjectId"] + 1
    assert houses(saved_world(player)) == [(first_id, '90,90,0'), (first_id + 1, '95,95,0')]


def test_id_counter_is_never_behind_the_objects_after_loading(game_server):
    player = Player(*game_server).start()
    highest = max(e["id"] for e in saved_world(player)["objects"])
    player.get('/patch/user_object/userInfo/world/globalObjectId/int/%d' % (highest - 1))

    data = player.call('UserService.initUser')[0]["data"]

    assert data["userInfo"]["world"]["globalObjectId"] == highest


# -- Bombing Run: the answer to a bomb must not overtake the falling bomb ----------------------------------------------

def same_prize(encoded, code):
    """Whether the prize the client was told beforehand (XOR-encoded with one key per player) is this item code."""
    return len(encoded) == len(code) and len({number ^ ord(char) for number, char in zip(encoded, code)}) == 1


def test_bomb_answer_arrives_after_the_bomb_landed_and_before_the_ground_moves_on():
    bomb_drop_time, pause = 3.644, 2.0  # PlayBomberGame.BOMB_DROP_TIME, pauseGame
    assert bomb_drop_time + 0.1 < empires_server.BOMBER_ANSWER_DELAY_SECONDS < bomb_drop_time + pause - 1


def test_bomb_gives_the_prize_shown_on_its_crate(game_server, monkeypatch):
    monkeypatch.setattr(empires_server, "BOMBER_ANSWER_DELAY_SECONDS", 0.5)
    player = Player(*game_server).start()
    [told] = player.call('MiniGameService.loadGame')

    for _ in range(2):  # the two free bombs of the day
        started = time.monotonic()
        [answer] = player.call('MiniGameService.dropBomb')
        assert time.monotonic() - started >= 0.5
        assert same_prize(told["data"]["sr"], answer["data"]["reward"]["itemCode"])
        told = answer

    assert player.saved()[0]["bombTierReached"] == 2


def test_falling_bomb_is_saved_at_once_and_does_not_hold_up_other_requests(game_server, monkeypatch):
    monkeypatch.setattr(empires_server, "BOMBER_ANSWER_DELAY_SECONDS", 3.0)
    player, other = Player(*game_server).start(), Player(*game_server).start()
    player.call('MiniGameService.loadGame')
    started = time.monotonic()
    bomb = threading.Thread(target=player.call, args=('MiniGameService.dropBomb',))
    bomb.start()
    while player.saved()[0]["bombTierReached"] == 0 and time.monotonic() - started < 2.5:
        time.sleep(0.05)
    other.buy("VR00", 100)

    assert player.saved()[0]["bombTierReached"] == 1
    assert time.monotonic() - started < 2.5
    assert bomb.is_alive()  # its answer is still on the way
    bomb.join(5)
    assert not bomb.is_alive()


def test_one_click_uses_up_one_bomb_after_closing_the_game_while_a_bomb_fell(game_server, monkeypatch):
    monkeypatch.setattr(empires_server, "BOMBER_ANSWER_DELAY_SECONDS", 0.3)
    player = Player(*game_server).start()
    player.call('MiniGameService.loadGame')
    player.call('MiniGameService.dropBomb')
    player.call('MiniGameService.stop', 900)  # waited for the bomb's answer
    player.call('MiniGameService.loadGame')  # "Keep Playing"
    bombs = player.saved()[0]["inventory"]["items"]["MGB0"]

    [first] = player.call('MiniGameService.dropBomb')
    [double] = player.call('MiniGameService.dropBomb')

    assert first["data"]["reward"] != "0"
    assert double["data"]["reward"] == "0"
    assert player.saved()[0]["inventory"]["items"]["MGB0"] == bombs - 1

    player.start()  # the page is loaded again: no doubles any more
    assert "bomber_double_clicks" not in saved_session(player)


def test_bombs_count_when_the_game_was_closed_after_the_bomb_landed(game_server, monkeypatch):
    monkeypatch.setattr(empires_server, "BOMBER_ANSWER_DELAY_SECONDS", 0.1)
    monkeypatch.setattr(empires_server, "BOMBER_QUEUED_CALL_SECONDS", 0.5)
    player = Player(*game_server).start()
    player.call('MiniGameService.loadGame')
    player.call('MiniGameService.stop', 900)
    player.call('MiniGameService.loadGame')

    for _ in range(2):  # a quick second bomb is not a double
        [answer] = player.call('MiniGameService.dropBomb')
        assert answer["data"]["reward"] != "0"
