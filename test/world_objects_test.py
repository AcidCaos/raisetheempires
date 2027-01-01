"""Buildings, units and decorations on the island: selling, moving and placing must not leave copies behind."""
import json
from pathlib import Path

import pytest
from flask import Flask, session

empires_server = __import__('empires-server')
from game_settings import sell_price

app = Flask(__name__)
app.secret_key = 'test'

TEST_DIR = Path(__file__).parent


class WorldObject:
    """The object part of a performAction call."""

    def __init__(self, id, item_name, position):
        self.id, self.itemName, self.position = id, item_name, position


def saved_object(id, item_name, position, state='0'):
    return {"id": id, "itemName": item_name, "position": position, "referenceItem": None, "state": state}


@pytest.fixture
def world():
    with app.test_request_context():
        with open(TEST_DIR / 'init_user.json', 'r') as f:
            session['user_object'] = json.load(f)
        session['quests'] = []
        world = session['user_object']["userInfo"]["world"]
        world["objects"] = []
        world["resources"]["coins"] = 1000
        yield world


def action(step, id, item_name, position, *params):
    return empires_server.perform_world_response([step, WorldObject(id, item_name, position), list(params)])


def ids(world):
    return [e["id"] for e in world["objects"]]


@pytest.mark.parametrize("hidden,state", [('tree51', '3'), ('rock02', '3'), ('bush 01', '3'), ('Tarmack', '0')])
def test_selling_removes_the_sold_object_not_another_one_on_the_same_tile(world, hidden, state):
    world["objects"] = [saved_object(3001, hidden, '50,64,0', state), saved_object(10170, 'Brick House', '50,64,0', '8')]

    action('sell', 10170, 'Brick House', '50,64,0')

    assert ids(world) == [3001]


def test_selling_one_of_two_equal_objects_on_a_tile_removes_the_right_one(world):
    world["objects"] = [saved_object(10001, 'Hedge 01', '5,5,0'), saved_object(10002, 'Hedge 01', '5,5,0')]

    action('sell', 10002, 'Hedge 01', '5,5,0')

    assert ids(world) == [10001]


def test_selling_with_an_id_of_another_item_uses_the_position(world):
    world["objects"] = [saved_object(10001, 'Brick House', '1,1,0', '8'), saved_object(10002, 'Hedge 01', '5,5,0')]

    action('sell', 10001, 'Hedge 01', '5,5,0')

    assert ids(world) == [10001]


def test_selling_something_that_is_gone_changes_nothing(world):
    world["objects"] = [saved_object(3001, 'tree51', '50,64,0', '3')]

    action('sell', 10170, 'Brick House', '50,64,0')

    assert ids(world) == [3001]
    assert world["resources"]["coins"] == 1000


@pytest.mark.parametrize("item_name,price", [('Hedge 01', 1), ('Brick House', 175)])
def test_selling_pays_what_the_client_shows(world, item_name, price):
    world["objects"] = [saved_object(10001, item_name, '5,5,0', '8')]

    action('sell', 10001, item_name, '5,5,0')

    assert world["resources"]["coins"] == 1000 + price


def test_sell_price_of_an_item_bought_with_empire_points():
    assert sell_price({"cost": {"-cash": "15"}}) == 22  # cashCoinsBackRatio 1.5, rounded down
    assert sell_price({}) == 0


def test_moved_object_is_sold_at_its_new_place(world):
    world["objects"] = [saved_object(3001, 'tree51', '60,54,0', '3'), saved_object(10001, 'Hedge 01', '5,5,0')]

    action('move', 10001, 'Hedge 01', '60,54,0', {"x": 60, "y": 54, "direction": 0})
    assert world["objects"][1]["position"] == '60,54,0'
    action('sell', 10001, 'Hedge 01', '60,54,0')

    assert ids(world) == [3001]


# -- Titan Lab --------------------------------------------------------------------------------------------------------

def test_titan_lab_can_be_built_up_to_the_active_titan(world):
    session['user_object']["userInfo"]["player"]["level"] = 42
    world["objects"] = [saved_object(10001, 'MechLab', '50,57,0', '1')]
    lab = world["objects"][0]

    for _ in range(5):  # clearing, foundation and three construction steps
        action('setState', 10001, 'MechLab', '50,57,0', {"cancel": False})
    assert lab["state"] == '11'  # needs the eight Titan parts
    assert "data" not in lab

    action('setState', 10001, 'MechLab', '50,57,0', {"cancel": False})
    assert lab["state"] == '14'
    assert lab["data"]["playerLevel"] == 42

    session['user_object']["userInfo"]["player"]["level"] = 43
    action('setState', 10001, 'MechLab', '50,57,0', {"cancel": False})
    action('setState', 10001, 'MechLab', '50,57,0', {"cancel": False})
    assert lab["state"] == '20'
    assert lab["data"]["playerLevel"] == 42


def test_titan_lab_built_before_the_level_was_stored_gets_it_on_loading(world):
    session['user_object']["userInfo"]["player"]["level"] = 42
    world["objects"] = [saved_object(10001, 'MechLab', '50,57,0', '17'), saved_object(10002, 'Brick House', '1,1,0', '14'),
                        saved_object(10003, 'MechLab', '60,57,0', '11')]

    empires_server.store_missing_titan_lab_levels()

    assert [e.get("data") for e in world["objects"]] == [{"playerLevel": 42}, None, None]


def test_titan_name_is_saved_and_returned(world):
    answer = empires_server.titan_name_response(' Iron Duke ')

    assert answer["data"] == {"name": 'Iron Duke', "result": 0}
    assert session['user_object']["userInfo"]["titanName"] == 'Iron Duke'


def test_empty_titan_name_is_refused(world):
    session['user_object']["userInfo"]["titanName"] = 'Titan'

    assert empires_server.titan_name_response('  ')["data"]["result"] == 4  # the client asks again
    assert session['user_object']["userInfo"]["titanName"] == 'Titan'


@pytest.mark.parametrize("popup", ['PU_NameNation.swf', 'MechLabName.swf'])
def test_naming_popups_exist(popup):
    dialogs = TEST_DIR.parent / 'assets' / 'sol_assets_octdict' / 'assets' / 'displays' / 'dialogs'
    assert (dialogs / popup).read_bytes()[:3] in (b'CWS', b'FWS', b'ZWS')


# -- roads: the client only sends the new layout ----------------------------------------------------------------------

def test_road_tiles():
    assert empires_server.road_cells(["5,7|5,5", "5,5|5,5", "6,5|7,5"]) == {(5, 5), (5, 6), (5, 7), (6, 5), (7, 5)}
    assert empires_server.road_cells(None) == set()


def test_selling_a_road_pays_and_buying_one_costs_what_the_client_shows(world):
    world["roadData"] = ["5,5|5,7"]

    empires_server.sell_road_response(["5,5|5,6"])
    assert (world["roadData"], world["resources"]["coins"]) == (["5,5|5,6"], 1001)

    empires_server.buy_road_response(["5,5|5,6", "9,9|9,9"])
    assert (world["roadData"], world["resources"]["coins"]) == (["5,5|5,6", "9,9|9,9"], 981)


def test_selling_the_middle_of_a_road_splits_it_and_pays_once(world):
    world["roadData"] = ["5,5|5,7"]
    empires_server.sell_road_response(["5,5|5,5", "5,7|5,7"])
    assert world["resources"]["coins"] == 1001


def test_moving_roads_and_an_unchanged_layout_are_free(world):
    world["roadData"] = ["5,5|5,7"]
    empires_server.update_roads_response(["5,5|5,6", "8,8|8,8"])
    empires_server.sell_road_response(["5,5|5,6", "8,8|8,8"])
    empires_server.buy_road_response(["5,5|5,6", "8,8|8,8"])
    assert world["resources"]["coins"] == 1000
