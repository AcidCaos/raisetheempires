#TO RUN TESTS RUN empires_test.py

import json

import battle_engine
import pytest
from flask import Flask, session, g
from pathlib import Path


app = Flask(__name__)
app.secret_key = 'test'

TEST_DIR = Path(__file__).parent

def test_init_battle():
    run_init_battle({'id': [0, 0], 'fleet': 'fleet14_2341959767162880', 'target': 'fleet15_2341959767162880', 'ch': 4858,
     'map': 'C037'})


def test_init_battle_consumable():
    run_init_battle({'id': 1, 'ch': 3207, 'level': 0, 'name': 'fleet15_2341959767162880', 'fleet': None, 'map': 'C037', 'code': 'N04'})


def test_init_battle_ai_consumable():
    # AI consumable
    run_init_battle({'id': 0, 'ch': 1329, 'level': 0, 'name': 'AI', 'fleet': None, 'map': 'C037', 'code': None})


def test_init_battle_ai():
    run_init_battle({'fleet': 'fleet14_2341959767162880', 'target': 'fleet15_2341959767162880', 'ch': 4861, 'map': 'C037'})


def test_init_battle_ally_consumable():
    run_init_battle({'id': 27, 'ch': 3416, 'level': 90, 'name': '123', 'fleet': 'fleet15_2341959767162880', 'map': 'C037', 'code': 'A0A'})


def test_init_battle_self_consumable():
    run_init_battle({'id': 0, 'ch': 3210, 'level': 0, 'name': 'fleet14_2341959767162880', 'fleet': None, 'map': 'C037', 'code': 'N06'})


def test_init_battle_invade():
    run_init_battle_invade({'target': 'FleetName', 'ch': 4673, 'attackHostId': '1207348428048663', 'id': [0, 0], 'fleet': 'fleet14_2341959767162880', 'map': None})


def test_init_battle_ai_invade():
    run_init_battle_invade({'fleet': 'fleet14_2341959767162880', 'target': 'FleetName', 'ch': 4673, 'attackHostId': '6709797546928099', 'map': None})


def test_init_battle_invade_consumable():
    run_init_battle_invade({'id': 0, 'ch': 2065, 'level': 0, 'name': 'FleetName', 'fleet': None, 'map': None, 'code': 'N04'})


def test_init_battle_invade_self_consumable():
    run_init_battle_invade({'id': 3, 'ch': 2985, 'level': 0, 'name': 'fleet14_2341959767162880', 'fleet': None, 'map': None, 'code': 'N02'})


def test_init_battle_ai_invade_consumable():
    # AI consumable
    run_init_battle_invade({'id': 0, 'ch': 1329, 'level': 0, 'name': 'AI', 'fleet': None, 'map': None, 'code': None})


#lvl 20 wave survival mode
# attack 1
#  fleets before {'fleet1_3398563345700246': None, 'fleet3_3398563345700246': None, 'fleet5_3398563345700246': None, 'fleet7_3398563345700246': None, 'fleet9_3398563345700246': None, 'fleet11_3398563345700246': None, 'FleetName': {'type': 'army', 'uid': 1, 'name': 'FleetName', 'status': 4096, 'target': '', 'consumables': [], 'inventory': [], 'playerLevel': 20, 'specialBits': None, 'lost': None, 'lastUnitLost': None, 'lastIndexLost': None, 'allies': None, 'battleTarget': None, 'battleTimestamp': None, 'ransomRandom': None, 'ransomResource': None, 'ransomAmount': None, 'units': ['V04,,,,', 'U05,,,,', 'SU03,,,,', 'V62,,,,'], 'store': [0], 'fleets': [], 'upgrades': None, 'hp': None, 'invader': True}, 'fleet12_3398563345700246': ['UN33,780,0,0,0', 'UN33,780,0,1,0', 'UN06,740,0,2,0', 'UN06,740,0,3,0', 'V06,180,1,4,0']}
# {'ch': 3833, 'fleet': 'fleet12_3398563345700246', 'target': 'FleetName', 'map': None, 'id': [0, 0]}
# def 1
# {'fleet': None, 'level': 0, 'id': 0, 'ch': 1221, 'map': None, 'name': 'AI', 'code': None}
# {'fleet1_3398563345700246': None, 'fleet3_3398563345700246': None, 'fleet5_3398563345700246': None, 'fleet7_3398563345700246': None, 'fleet9_3398563345700246': None, 'fleet11_3398563345700246': None, 'FleetName': {'type': 'army', 'uid': 1, 'name': 'FleetName', 'status': 4096, 'target': '', 'consumables': [], 'inventory': [], 'playerLevel': 20, 'specialBits': None, 'lost': None, 'lastUnitLost': None, 'lastIndexLost': None, 'allies': None, 'battleTarget': None, 'battleTimestamp': None, 'ransomRandom': None, 'ransomResource': None, 'ransomAmount': None, 'units': ['V04,,,,', 'U05,,,,', 'SU03,,,,', 'V62,,,,'], 'store': [0], 'fleets': [], 'upgrades': None, 'hp': None, 'invader': True}, 'fleet12_3398563345700246': ['UN33,780,0,0,0', 'UN33,780,0,1,0', 'UN06,740,0,2,0', 'UN06,740,0,3,0', 'V06,180,1,4,0']}
#



def test_init_battle_first_quest():
    run_init_battle_dynamic(
        {'id': [0, 0], 'fleet': 'fleet1_2341959767162880', 'target': 'Q6016', 'ch': 3027, 'map': None},
        [lambda s: s.setdefault('quests', default=[
            {'name': 'Q6016', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0531', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0516', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1}]),
         lambda s: s.setdefault('user_object', default={'userInfo': {'world': {'research': {}}}})],
        'friendlies_first_quest.json', [30], 'baddies_first_quest.json', [25], []
    )


def test_init_battle_ai_first_quest():
    run_init_battle_dynamic(
        {'fleet': 'fleet1_2341959767162880', 'target': 'Q6016', 'ch': 3028, 'map': None},
        [lambda s: s.setdefault('quests', default=[
            {'name': 'Q6016', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0531', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0516', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1}]),
         lambda s: s.setdefault('user_object', default={'userInfo': {'world': {'research': {}}}})],
        'friendlies_first_quest.json', [30], 'baddies_first_quest.json', [25], []
    )


def test_init_battle_second_quest():
    run_init_battle_dynamic(
        {'id': [1, 0], 'fleet': 'fleet3_2341959767162880', 'target': 'Q6019', 'ch': 3069, 'map': None},
        [lambda s: s.setdefault('quests', default=[
            {'name': 'Q6019', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0633', 'complete': True, 'expired': False, 'progress': [1, 2, 1], 'completedTasks': 7},
            {'name': 'Q0676', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0521', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0691', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0671', 'complete': True, 'expired': False, 'progress': [2, 2], 'completedTasks': 3},
            {'name': 'Q0571', 'complete': True, 'expired': False, 'progress': [1, 1], 'completedTasks': 3},
            {'name': 'Q0591', 'complete': True, 'expired': False, 'progress': [4], 'completedTasks': 1},
            {'name': 'Q1098', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q6011', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0611', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q6016', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0531', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0516', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1}]),
         lambda s: s.setdefault('user_object', default={'userInfo': {'world': {'research': {}}}})],
        'friendlies_second_quest.json', [30, 40], 'baddies_second_quest.json', [50], []
    )


def test_init_battle_ai_second_quest():
    run_init_battle_dynamic(
        {'fleet': 'fleet3_2341959767162880', 'target': 'Q6019', 'ch': 3070, 'map': None},
        [lambda s: s.setdefault('quests', default=[
            {'name': 'Q6019', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0633', 'complete': True, 'expired': False, 'progress': [1, 2, 1], 'completedTasks': 7},
            {'name': 'Q0676', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0521', 'complete': False, 'expired': False, 'progress': [0], 'completedTasks': 0},
            {'name': 'Q0691', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0671', 'complete': True, 'expired': False, 'progress': [2, 2], 'completedTasks': 3},
            {'name': 'Q0571', 'complete': True, 'expired': False, 'progress': [1, 1], 'completedTasks': 3},
            {'name': 'Q0591', 'complete': True, 'expired': False, 'progress': [4], 'completedTasks': 1},
            {'name': 'Q1098', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q6011', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0611', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q6016', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0531', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1},
            {'name': 'Q0516', 'complete': True, 'expired': False, 'progress': [1], 'completedTasks': 1}]),
         lambda s: s.setdefault('user_object', default={'userInfo': {'world': {'research': {}}}})],
        'friendlies_second_quest.json', [30, 40], 'baddies_second_quest.json', [50], []
    )


def run_init_battle(params):
    with app.test_request_context():
        setup_session()

        friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables = \
            battle_engine.init_battle(params)

        assert_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths)
        log_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths)


def run_init_battle_invade(params):
    with app.test_request_context():
        setup_session_invade()

        friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables = \
            battle_engine.init_battle(params)

        assert_result_invade(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths)
        log_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths)


def run_init_battle_dynamic(params, setup_session_funcs, expected_friendlies_json, expected_friendly_strengths, expected_baddies_json,
                          expected_baddie_strengths, expected_active_consumables):
    with app.test_request_context():
        for setup_session_func in setup_session_funcs:
            setup_session_func(session)

        friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables = \
            battle_engine.init_battle(params)

        assert_dynamic_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths, expected_friendlies_json, expected_friendly_strengths, expected_baddies_json,
                          expected_baddie_strengths, expected_active_consumables)
        log_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths)



def log_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths):
    print("friendlies", repr(friendlies))
    print("friendly_strengths", repr(friendly_strengths))
    print("baddies", repr(baddies))
    print("baddie_strengths", repr(baddie_strengths))
    print("active_consumables", repr(active_consumables))


def log_result_battle(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths, player_turn):
    print("friendly unit id", repr(friendlies))
    print("friendly_strengths", repr(friendly_strengths))
    print("baddy unit id", repr(baddies))
    print("baddie_strengths", repr(baddie_strengths))
    print("active_consumables", repr(active_consumables))
    print("player turn", repr(player_turn))


def assert_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths):
    assert_dynamic_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths,
                          'friendlies.json', [300, 300], 'baddies.json', [120, 200, 150], [])


def assert_dynamic_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths,
                          expected_friendlies_json, expected_friendly_strengths, expected_baddies_json,
                          expected_baddie_strengths, expected_active_consumables):
    with open(TEST_DIR / expected_friendlies_json, 'r') as f:
        assert friendlies == json.load(f)
    assert friendly_strengths == expected_friendly_strengths
    with open(TEST_DIR / expected_baddies_json, 'r') as f:
        assert baddies == json.load(f)
    assert baddie_strengths == expected_baddie_strengths
    assert active_consumables == expected_active_consumables


def assert_result_invade(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths):
    assert_dynamic_result(active_consumables, baddie_strengths, baddies, friendlies, friendly_strengths,
                          'friendlies_invade.json', [180.0, 180.0, 780, 780, 340], 'baddies_invade.json',
                          [40, 40, 30, 30, 30],
                          [({'-name': 'consumable75', '-type': 'consumable', '-subtype': 'consumable',
                             '-storable': 'true', '-buyable': 'true', '-code': 'N75', '-version': '2',
                             'requiredLevel': '10', 'cost': {'-cash': '30'}, 'tooltip': {'-type': 'consumable'},
                             'consumable': {'-duration': '0', '-energy': '0', '-type': 'all',
                                            '-diweapon': 'DefenseShield', '-postWait': '1s',
                                            '-givesAbility': 'shield'}, 'image': [
                                  {'-name': 'icon',
                                   '-url': 'assets/game/consumables/ConsumablesUI.swf/Shield_01_96.png'},
                                  {'-name': 'cursor',
                                   '-url': 'assets/game/consumables/ConsumablesUI.swf/Shield_01_49.png'}],
                             'loc': {'-sentenceName': 'true'},
                             'requiredExperiment': {'-name': 'empires_consumable_2', '-variants': '3'}},
                            ('ally', 0), 9999999),
                           ({'-name': 'consumable75', '-type': 'consumable', '-subtype': 'consumable',
                             '-storable': 'true', '-buyable': 'true', '-code': 'N75', '-version': '2',
                             'requiredLevel': '10', 'cost': {'-cash': '30'}, 'tooltip': {'-type': 'consumable'},
                             'consumable': {'-duration': '0', '-energy': '0', '-type': 'all',
                                            '-diweapon': 'DefenseShield', '-postWait': '1s',
                                            '-givesAbility': 'shield'}, 'image': [
                                   {'-name': 'icon',
                                    '-url': 'assets/game/consumables/ConsumablesUI.swf/Shield_01_96.png'},
                                   {'-name': 'cursor',
                                    '-url': 'assets/game/consumables/ConsumablesUI.swf/Shield_01_49.png'}],
                             'loc': {'-sentenceName': 'true'},
                             'requiredExperiment': {'-name': 'empires_consumable_2', '-variants': '3'}},
                            ('ally', 1), 9999999)])


def setup_session():
    session["fleets"] = {'fleet1_2341959767162880': None, 'fleet3_2341959767162880': None,
                         'fleet5_2341959767162880': None,
                         'fleet7_2341959767162880': None, 'fleet9_2341959767162880': None,
                         'fleet11_2341959767162880': None,
                         'fleet13_2341959767162880': None,
                         'fleet15_2341959767162880': {'-U58': '1', '-SU02': '1', '-U63': '1'},
                         'fleet14_2341959767162880': ['UB96,300,0,0,0', 'UB96,300,0,1,0'],
                         'ally_fleet14_2341959767162880': ['123']}
    setup_user_object()
    session.sid = "0"


def setup_session_invade():
    session["fleets"] = {'fleet1_2341959767162880': None, 'fleet3_2341959767162880': None,
                         'fleet5_2341959767162880': None,
                         'fleet7_2341959767162880': None, 'fleet9_2341959767162880': None,
                         'fleet11_2341959767162880': None,
                         'fleet13_2341959767162880': None,
                         'FleetName': {'type': 'army', 'uid': '6709797546928099', 'name': 'FleetName',
                                                      'status': 0, 'target': '',
                                                      'consumables': [], 'inventory': [], 'playerLevel': 1,
                                                      'specialBits': None, 'lost': None,
                                                      'lastUnitLost': None, 'lastIndexLost': None, 'allies': None,
                                                      'battleTarget': None,
                                                      'battleTimestamp': None, 'ransomRandom': None,
                                                      'ransomResource': None,
                                                      'ransomAmount': None,
                                                      'units': ['V61,,,,', 'V61,,,,', 'U01,,,,', 'U01,,,,', 'U01,,,,'],
                                                      'store': [0], 'fleets': [], 'upgrades': None, 'hp': None,
                                                      'invader': False},
                         'fleet14_2341959767162880': ['V06,180,1,0,0', 'V06,180,1,1,0', 'UN33,780,0,2,0',
                                                      'UN33,780,0,3,0', 'UL61,340,0,4,0']}

    setup_user_object()
    session.sid = "0"


def setup_user_object():
    session['user_object'] = {'userInfo': {'world': {'campaign': {'current': 'camp001', 'active': {
        'C000': {'status': 2097152, 'fleets': []}, 'C003': {'status': 5242880, 'fleets': []},
        'C004': {'status': 6291456, 'fleets': []}, 'C005': {'status': 7340032, 'fleets': []},
        'C006': {'status': 7340032, 'fleets': []}, 'C007': {'status': 5242880, 'fleets': []},
        'C008': {'status': 7340032, 'fleets': []}, 'C009': {'status': 7340032, 'fleets': []},
        'C010': {'status': 7340032, 'fleets': []}, 'C011': {'status': 8388608, 'fleets': []},
        'C012': {'status': 7340032, 'fleets': []}, 'C013': {'status': 7340032, 'fleets': []},
        'C014': {'status': 7340032, 'fleets': []}, 'C015': {'status': 8388608, 'fleets': []},
        'C016': {'status': 8388608, 'fleets': []}, 'C017': {'status': 9437184, 'fleets': []},
        'C018': {'status': 9437184, 'fleets': []}, 'C019': {'status': 9437184, 'fleets': []},
        'C020': {'status': 9437184, 'fleets': []}, 'C021': {'status': 8388608, 'fleets': []},
        'C022': {'status': 8388608, 'fleets': []}, 'C023': {'status': 8388608, 'fleets': []},
        'C024': {'status': 9437184, 'fleets': []}, 'C025': {'status': 8388608, 'fleets': []},
        'C026': {'status': 9437184, 'fleets': []}, 'C027': {'status': 9437184, 'fleets': []},
        'C028': {'status': 8388608, 'fleets': []}, 'C029': {'status': 9437184, 'fleets': []},
        'C030': {'status': 8388608, 'fleets': []}, 'C031': {'status': 8388608, 'fleets': []},
        'C032': {'status': 9437184, 'fleets': []}, 'C033': {'status': 9437184, 'fleets': []},
        'C034': {'status': 8388608, 'fleets': []}, 'C035': {'status': 9437184, 'fleets': []},
        'C036': {'status': 8388608, 'fleets': []}, 'C037': {'status': 2097152, 'fleets': []}}, 'mastery': {}}}}}
    session['user_object']["userInfo"]["world"]["research"] = {'U43': ['XD01', 'XA01', 'XT01'], 'U45': ['XD01'],
                                                               'U44': ['XD01'], 'U72': ['XD01', 'XA01'],
                                                               'U48': ['XD02', 'XA02', 'XT02', 'XS02', 'XC02',
                                                                       'XR02'], 'U15': ['XD04'],
                                                               'V06': ['XD05', 'XT05', 'XA05', 'XC05', 'XR05',
                                                                       'XS05'],
                                                               'U60': ['XD04', 'XT04', 'XA04', 'XC04', 'XS04',
                                                                       'XR04']}


def test_assign_consumable_response_consumable(monkeypatch):
    run_assign_consumable_response(monkeypatch,
                                   {'id': 1, 'ch': 3207, 'level': 0, 'name': 'fleet15_2341959767162880', 'fleet': None,
                                    'map': 'C037', 'code': 'N04'}, None, [300, 300], None, [120, 170, 150], [], True)


def test_assign_consumable_response_shrapnel(monkeypatch):
    run_assign_consumable_response(monkeypatch,
                                   {'id': 1, 'ch': 3207, 'level': 0, 'name': 'fleet15_2341959767162880',
                                    'fleet': None,
                                    'map': 'C037', 'code': 'N80'}, None, [300, 300], None, [116, 170, 147], [],
                                   True)


def test_assign_consumable_response_shrapnel_removed_dead(monkeypatch):
    run_assign_consumable_response(monkeypatch,
                                   {'id': 2, 'ch': 3207, 'level': 0, 'name': 'fleet15_2341959767162880',
                                    'fleet': None,
                                    'map': 'C037', 'code': 'N80'}, None, [300, 300], None, [116, 0, 120], [],
                                   True,  setup_session_funcs= [lambda s: s.setdefault('battle', default=([300, 300], [120, 0, 150], [], battle_engine.BattleContext()))])


def test_assign_consumable_response_shrapnel_unit_dead(monkeypatch):
    run_assign_consumable_response(monkeypatch,
                                   {'id': 1, 'ch': 3207, 'level': 0, 'name': 'fleet15_2341959767162880',
                                    'fleet': None,
                                    'map': 'C037', 'code': 'N80'}, None, [300, 300], None, [116, 0, 147], [],
                                   True,  setup_session_funcs= [lambda s: s.setdefault('battle', default=([300, 300], [120, 30, 150], [], battle_engine.BattleContext()))])


def test_assign_consumable_response_ally_power_rolls_target_before_damage(monkeypatch):
    # The client rolls the random target of an ally power-up before the power-up does damage, also when it hits every
    # unit and kills some. Skipping that roll leaves the random seeds out of sync with the client.
    rolls = []

    def roll_random_between_mock(a, b):
        rolls.append((a, b))
        return 0

    def roll_random_float_mock():
        rolls.append("float")
        return 0

    monkeypatch.setattr(battle_engine, "roll_random_between", roll_random_between_mock)
    monkeypatch.setattr(battle_engine, "roll_random_float", roll_random_float_mock)
    monkeypatch.setattr(battle_engine, "lookup_items_by_type_and_subtype",
                        lambda t, s: [battle_engine.lookup_item_by_code("N36")])  # PoisonGas, 15 damage to every enemy
    monkeypatch.setattr(battle_engine, "report_battle_log", lambda *args: None)
    with app.test_request_context():
        setup_session()
        session['user_object']["userInfo"]["player"] = {"inventory": {"items": {}}, "tutorialProgress": "tut_step_powerUpPowerUsed",
                                                        "energy": 35, "energyMax": 35, "lastEnergyCheck": 0, "level": 90}
        session["quests"] = []
        session["battle"] = ([300, 300], [5, 170, 5], [], battle_engine.BattleContext())

        battle_engine.assign_consumable_response({'id': 0, 'ch': 3416, 'level': 95, 'name': '-1',
                                                  'fleet': 'fleet15_2341959767162880', 'map': 'C037', 'code': 'A0A'})

        baddie_strengths = session["battle"][1]
        assert baddie_strengths[0] == 0 and baddie_strengths[2] == 0 and baddie_strengths[1] > 0
        assert rolls == [(0, 0), (0, 2)]  # pick the power-up, then the target out of the 3 units alive before the gas


def test_get_random_live_unit_index_prefers_damaged_for_heals(monkeypatch):
    rolls = []

    def roll_random_between_mock(a, b):
        rolls.append((a, b))
        return b

    monkeypatch.setattr(battle_engine, "roll_random_between", roll_random_between_mock)
    monkeypatch.setattr(battle_engine, "get_unit_max_strength", lambda unit, ally, params=None: 300)
    units = [{}, {}, {}, {}]
    # one damaged unit: no roll, like the client
    assert battle_engine.get_random_live_unit_index([300, 0, 250, 300], units, True, True, None) == 2
    assert rolls == []
    # nobody damaged: random over every live unit
    assert battle_engine.get_random_live_unit_index([300, 0, 300, 300], units, True, True, None) == 3
    assert rolls == [(0, 2)]
    # single live unit: no roll
    assert battle_engine.get_random_live_unit_index([0, 0, 300, 0], units, False, False, None) == 2
    assert rolls == [(0, 2)]


def test_js_round_rounds_halves_up_like_the_client():
    assert [battle_engine.js_round(n) for n in (0.5, 1.5, 2.5, 0.499, 1.816)] == [1, 2, 3, 0, 2]


def test_ai_best_attack_rounds_like_the_client(monkeypatch):
    # Survival wave 20: one enemy left, five equal player units, first roll 0.125 -> 0.125 * 4 = 0.5. The client's
    # Math.round picks player unit 1, Python's round() picked unit 0 ("unit IDs out of sync: player(0,1) enemy(2,2)")
    floats = iter([0.125, 0.476, 0.593])
    monkeypatch.setattr(battle_engine, "roll_random_float", lambda: next(floats))
    monkeypatch.setattr(battle_engine, "roll_random_between", lambda a, b: 0.454 * (b - a) + a)
    monkeypatch.setattr(battle_engine, "get_hit_chance", lambda attacker, defender: 1)
    monkeypatch.setattr(battle_engine, "is_stunned", lambda target, active_consumables: False)
    players = [{}] * 5
    baddies = [{}] * 4
    assert battle_engine.ai_best_attack(players, [1251, 693, 900, 900, 900], baddies, [0, 0, 85, 0], []) == (2, 1, 1)


def run_assign_consumable_response(monkeypatch, params, expected_player_unit_id, expected_friendly_strengths, expected_enemy_unit_id,
                          expected_baddie_strengths, expected_active_consumables, expected_player_turn, setup_session_funcs=[]):
    friendly_strengths = None
    baddie_strengths = None
    player_turn = None
    player_unit_id = None
    enemy_unit_id = None
    active_consumables = None

    def report_battle_log_mock(a, b, c, d, e, f):
        nonlocal friendly_strengths, baddie_strengths, player_turn, player_unit_id, enemy_unit_id, active_consumables
        (friendly_strengths, baddie_strengths, player_turn, player_unit_id, enemy_unit_id, active_consumables) = (a, b, c, d, e, f);

    monkeypatch.setattr(battle_engine, "report_battle_log", report_battle_log_mock)
    with app.test_request_context():
        setup_session()
        session['user_object']["userInfo"]["player"] = {"inventory": {"items" : {}}, "tutorialProgress": "tut_step_powerUpPowerUsed", "energy" : 35, "energyMax": 35, "lastEnergyCheck": 0} # free powerup
        session["quests"] = []
        for setup_session_func in setup_session_funcs:
            setup_session_func(session)
        battle_engine.assign_consumable_response(params)

        assert_battle_result(active_consumables, baddie_strengths, enemy_unit_id, player_unit_id, friendly_strengths, player_turn, expected_friendly_strengths, expected_enemy_unit_id, expected_player_unit_id,
                          expected_baddie_strengths, expected_active_consumables, expected_player_turn)
        log_result_battle(active_consumables, baddie_strengths, enemy_unit_id, player_unit_id, friendly_strengths, player_turn)


def assert_battle_result(active_consumables, baddie_strengths, enemy_unit_id, player_unit_id, friendly_strengths, player_turn,
                          expected_friendly_strengths, expected_enemy_unit_id, expected_player_unit_id,
                          expected_baddie_strengths, expected_active_consumables, expected_player_turn):
    assert player_unit_id == expected_player_unit_id
    assert friendly_strengths == expected_friendly_strengths
    assert enemy_unit_id == expected_enemy_unit_id
    assert baddie_strengths == expected_baddie_strengths
    assert active_consumables == expected_active_consumables
    assert player_turn == expected_player_turn


def test_spawn_fleet_initial_attack():
    with app.test_request_context():
        session["fleets"] = {}

        res = battle_engine.spawn_fleet({'fleet': 'Q6019', 'code': 'Q6019'})

        assert res == {'errorType': 0, 'userId': 1,
         'metadata': {'newPVE': {'status': 2, 'pos': '52,49', 'villain': 'v18', 'quest': 'Q6019'}}, 'data': []}
        assert session["fleets"] == {}


def test_spawn_fleet_quest_based():
    with app.test_request_context():
        session["fleets"] = {}
        session.sid = "0"

        res = battle_engine.spawn_fleet({'fleet': 'quest_W228_1_3', 'code': 'QW228'})

        assert res == {'errorType': 0, 'userId': 1, 'metadata': {}, 'data': []}
        assert session["fleets"] == {'fleet1_2341959767162880': None}
        
        
def test_spawn_fleet_quest_odd_fleets():
    with app.test_request_context():
        session["fleets"] = {'fleet1_2341959767162880': None}
        session.sid = "0"

        res = battle_engine.spawn_fleet({'fleet': 'BD_QW246_01_3', 'code': 'QW246'})

        assert res == {'errorType': 0, 'userId': 1, 'metadata': {}, 'data': []}
        assert session["fleets"] == {'fleet1_2341959767162880': None, 'fleet3_2341959767162880': None}


def test_decode_unit_count_list():
    res = battle_engine.decode_unit_count_list([
        {
            "-U43": "2",
            "-PCK": "1"
        },
        {"-U43": "2"}
    ])
    assert res == ["U43", "U43", "PCK", "U43", "U43"]


def test_encode_unit_string():
    res = battle_engine.encode_unit_string("U43")
    assert res == 'U43,,,,'


def test_encode_unit_string_with_hp_shields():
    res = battle_engine.encode_unit_string("U43", hp=40, shield=1)
    assert res == 'U43,40,1,,'



def test_encode_unit_strings():
    res = battle_engine.encode_unit_strings(["U43", "U43", "PCK", "U43", "U43"])
    assert res == ["U43,,,,", "U43,,,,", "PCK,,,,", "U43,,,,", "U43,,,,"]


def test_decode_unit_string():
    res = battle_engine.decode_unit_string('U43,1,2,3,4')
    assert res == 'U43'


def test_decode_unit_strings():
    res = battle_engine.decode_unit_strings(["U43,,,,", "U43,,,,", "PCK,,,,", "U43,,,,", "U43,,,,"])
    assert res == ["U43", "U43", "PCK", "U43", "U43"]



def setup_paused_campaign_battle():
    """A campaign battle on C037 (island 2): two UB96 (one from the inventory, one standing on the island) vs three
    baddies, the second UB96 and the first baddie dead."""
    setup_session()
    zid = battle_engine.get_zid()
    player_fleet, enemy_fleet = "fleet14_%s" % zid, "fleet15_%s" % zid
    session["fleets"] = {player_fleet: ['UB96,300,0,0,0', 'UB96,300,0,1,0', 'UB96,300,0,2,0'],
                         enemy_fleet: {'-U58': '1', '-SU02': '1', '-U63': '1'},
                         "ally_" + player_fleet: ['123']}
    session['user_object']["userInfo"]["player"] = {"inventory": {"items": {"UB96": 1}}, "level": 50}
    session['user_object']["userInfo"]["world"]["objects"] = [
        {"id": 7, "itemName": battle_engine.lookup_item_by_code("UB96")["-name"], "position": "1,1,0"},
        {"id": 8, "itemName": battle_engine.lookup_item_by_code("UB96")["-name"], "position": "2,1,0"}]
    context = battle_engine.BattleContext(map_name="C037", island=2, kind="campaign", player_fleet=player_fleet,
                                          enemy_fleet=enemy_fleet)
    session["battle"] = ([250, 0, 120.5], [0, 170, 150], [], context)
    return player_fleet, enemy_fleet


def test_paused_campaign_battle_survives_page_load():
    with app.test_request_context():
        player_fleet, enemy_fleet = setup_paused_campaign_battle()
        user = session['user_object']

        battle_engine.pause_current_battle()  # pause button: genericString "ExitBattle"

        assert session["battle"] is None
        assert session["paused_battles"][player_fleet]["battle"][:2] == [[250, 0, 120.5], [0, 170, 150]]
        assert user["userInfo"]["world"]["campaign"]["active"]["C037"] == {"status": 2097152 | 5, "fleets": [player_fleet, enemy_fleet]}
        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 0  # the live units are held
        assert [o.get("data") for o in user["userInfo"]["world"]["objects"]] == [{"unit": 1}, None]

        battle_engine.prepare_paused_battles_for_page_load(user)  # page load

        zid = battle_engine.get_zid()
        new_player, new_enemy = "fleet9000_%s" % zid, "fleet9001_%s" % zid
        assert list(session["paused_battles"]) == [new_player]
        assert user["userInfo"]["world"]["campaign"]["active"]["C037"]["fleets"] == [new_player, new_enemy]
        player, enemy = user["userInfo"]["world"]["fleets"]
        assert (player["name"], player["units"], player["store"]) == (new_player, ['UB96,250,0,0,', 'UB96,120.5,0,2,'], [1, 0])
        assert player["allies"] == [{"uid": "123", "s": 0}]
        assert (enemy["name"], enemy["status"], enemy["units"]) == (new_enemy, 2, ['SU02,170,0,1,', 'U63,150,0,2,'])
        assert user["userInfo"]["player"]["alliesUsed"] == [{"uid": "123", "time": 0}]

        session["battle"], session["fleets"] = None, {}  # user_response
        battle_engine.activate_battle_for({"id": [0, 1], "fleet": new_player, "target": new_enemy})  # Continue

        assert session["battle"][:2] == ([250, 0, 120.5], [0, 170, 150])
        assert session["fleets"][new_enemy] == {'-U58': '1', '-SU02': '1', '-U63': '1'}
        assert session["paused_battles"] == {}

        battle_engine.finish_battle(session["battle"][3])  # won

        assert user["userInfo"]["world"]["campaign"]["active"]["C037"] == {"status": 2097152, "fleets": []}
        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 1
        assert [o.get("data") for o in user["userInfo"]["world"]["objects"]] == [None, None]


def test_paused_battle_keeps_its_state_when_another_battle_starts():
    with app.test_request_context():
        player_fleet, enemy_fleet = setup_paused_campaign_battle()

        battle_engine.load_survival_mode({"set": "set3", "eliteMode": False})  # a new survival game meanwhile

        assert session["paused_battles"][player_fleet]["battle"][:2] == [[250, 0, 120.5], [0, 170, 150]]
        assert session["battle"] is None


def test_page_loads_keep_paused_fleet_numbers_apart():
    with app.test_request_context():
        setup_session()
        zid = battle_engine.get_zid()
        survival_fleet, campaign_fleet = "fleet9000_%s" % zid, "fleet28_%s" % zid
        session["paused_battles"] = {
            survival_fleet: {"battle": [None, None, None, battle_engine.BattleContext(kind="survival", player_fleet=survival_fleet, enemy_fleet="FleetName")]},
            campaign_fleet: {"battle": [None, None, None, battle_engine.BattleContext(map_name="C037", island=2, kind="campaign", player_fleet=campaign_fleet, enemy_fleet="fleet29_%s" % zid)]}}
        session["fleet_holds"] = {survival_fleet: "survival units", campaign_fleet: "campaign units"}
        session["survival"] = {"player_fleet": survival_fleet}

        battle_engine.rename_paused_fleets()

        new_campaign_fleet = "fleet9002_%s" % zid
        assert sorted(session["paused_battles"]) == [survival_fleet, new_campaign_fleet]
        assert session["paused_battles"][new_campaign_fleet]["battle"][3].enemy_fleet == "fleet9003_%s" % zid
        assert session["fleet_holds"] == {survival_fleet: "survival units", new_campaign_fleet: "campaign units"}
        assert session["survival"]["player_fleet"] == survival_fleet


def test_survival_continues_after_page_load():
    with app.test_request_context():
        setup_session()
        session['user_object']["userInfo"]["player"] = {"inventory": {"items": {}}, "level": 50}
        session['user_object']["userInfo"]["world"]["objects"] = []
        player_fleet = "fleet16_%s" % battle_engine.get_zid()

        assert battle_engine.load_survival_mode({"set": "set3", "eliteMode": False})["data"]["state"] == 2
        battle_engine.load_survival_mode({"playerFleetName": player_fleet, "set": None, "eliteMode": False, "playerFleet": {
            "name": player_fleet, "type": "army", "status": 2152, "units": ["V06,180,0,0,0", "UN33,780,0,1,0"]}})
        session["battle"] = ([0, 700], [20], [], session["battle"][3])  # some turns of wave 1
        battle_engine.pause_current_battle()
        battle_engine.prepare_paused_battles_for_page_load(session['user_object'])
        session["battle"], session["fleets"] = None, {}

        res = battle_engine.load_survival_mode({"set": "set3", "eliteMode": False})["data"]  # Survival Mode screen

        new_player_fleet = "fleet9000_%s" % battle_engine.get_zid()
        assert (res["state"], res["storage"]["curWave"]) == (3, 1)
        assert (res["playerFleet"]["name"], res["playerFleet"]["units"], res["playerFleet"]["status"]) == \
               (new_player_fleet, ['UN33,700,0,1,'], 2152)
        assert res["enemyWaveFleet"]["units"] == ['U01,20,0,0,']
        assert session["battle"][:2] == ([0, 700], [20])

        session["last_battle"], session["battle"] = session["battle"], None  # wave won
        session["survival"]["wave_won"] = True
        res = battle_engine.load_survival_mode({"set": None, "eliteMode": False})["data"]

        assert (res["state"], res["storage"]["curWave"], res["playerFleet"]["units"]) == (3, 2, ['UN33,700,0,1,'])
        assert session["battle"][:2] == ([0, 700], None)


def setup_campaign_battle_with_three_ub96():
    """The client deployed three UB96: the first from the inventory, the other two from the island."""
    player_fleet, enemy_fleet = setup_paused_campaign_battle()
    session["battle"] = ([300, 300, 300], [100, 170, 150], [], session["battle"][3])
    battle_engine.remember_fleet_info(player_fleet, {"status": 104, "type": "air", "uid": str(battle_engine.get_zid())})
    battle_engine.record_fleet_sources(player_fleet, session["fleets"][player_fleet])
    g.friendly_fleet = player_fleet
    return player_fleet, enemy_fleet


def test_killed_units_leave_the_save():
    with app.test_request_context():
        player_fleet, enemy_fleet = setup_campaign_battle_with_three_ub96()
        user = session['user_object']

        battle_engine.remove_killed_player_units([300, 300, 300], [300, 0, 120])  # unit 1 (on the island) killed

        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 1
        assert [o["id"] for o in user["userInfo"]["world"]["objects"]] == [8]

        battle_engine.remove_killed_player_units([300, 0, 120], [0, 0, 0])  # the rest: battle lost
        battle_engine.finish_battle(session["battle"][3])

        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 0
        assert user["userInfo"]["world"]["objects"] == []


def test_units_killed_after_a_resume_dont_come_back_when_the_battle_ends():
    with app.test_request_context():
        player_fleet, enemy_fleet = setup_campaign_battle_with_three_ub96()
        user = session['user_object']
        battle_engine.remove_killed_player_units([300, 300, 300], [300, 0, 120])  # unit 1 killed before the pause

        battle_engine.pause_current_battle()
        battle_engine.prepare_paused_battles_for_page_load(user)
        session["battle"], session["fleets"] = None, {}
        new_player = "fleet9000_%s" % battle_engine.get_zid()
        battle_engine.activate_battle_for({"id": [0, 1], "fleet": new_player, "target": "fleet9001_%s" % battle_engine.get_zid()})

        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 0  # unit 0 held
        assert [(o["id"], o.get("data")) for o in user["userInfo"]["world"]["objects"]] == [(8, {"unit": 1})]  # unit 2 held

        g.friendly_fleet = new_player
        battle_engine.remove_killed_player_units([300, 0, 120], [300, 0, 0])  # unit 2 killed after the resume
        battle_engine.finish_battle(session["battle"][3])  # won

        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 1  # unit 0 is back
        assert user["userInfo"]["world"]["objects"] == []


def test_quest_fleet_units_are_not_the_players():
    with app.test_request_context():
        player_fleet, enemy_fleet = setup_campaign_battle_with_three_ub96()
        session["fleet_info"][player_fleet]["status"] = 1  # Fleet.QUEST
        user = session['user_object']

        battle_engine.remove_killed_player_units([300, 300, 300], [0, 0, 0])

        assert user["userInfo"]["player"]["inventory"]["items"]["UB96"] == 1
        assert len(user["userInfo"]["world"]["objects"]) == 2


def test_survival_continue_brings_back_the_units_of_the_lost_wave():
    with app.test_request_context():
        setup_session()
        session['user_object']["userInfo"]["player"] = {"inventory": {"items": {"V06": 1}}, "level": 50}
        un33 = {"id": 5, "itemName": battle_engine.lookup_item_by_code("UN33")["-name"], "position": "1,1,0"}
        session['user_object']["userInfo"]["world"]["objects"] = [dict(un33)]
        player_fleet = "fleet16_%s" % battle_engine.get_zid()
        battle_engine.load_survival_mode({"set": "set3", "eliteMode": False})
        battle_engine.load_survival_mode({"playerFleetName": player_fleet, "set": None, "eliteMode": False, "playerFleet": {
            "name": player_fleet, "type": "army", "status": 2152, "uid": str(battle_engine.get_zid()),
            "units": ["V06,180,0,0,0", "UN33,780,0,1,0"]}})
        g.friendly_fleet = player_fleet
        session["battle"] = ([0, 700], [20], [], session["battle"][3])
        battle_engine.remove_killed_player_units([180, 780], [0, 700])  # wave 1: the V06 died
        session["last_battle"], session["battle"] = session["battle"], None
        session["survival"]["wave_won"] = True
        battle_engine.load_survival_mode({"set": None, "eliteMode": False})  # wave 2
        battle_engine.remove_killed_player_units([0, 700], [0, 0])  # the UN33 died: wave 2 lost
        battle_engine.handle_loss([0, 0])

        assert session['user_object']["userInfo"]["player"]["inventory"]["items"]["V06"] == 0
        assert session['user_object']["userInfo"]["world"]["objects"] == []

        res = battle_engine.load_survival_mode({"set": None, "eliteMode": False, "continueGame": True})["data"]

        assert res["playerFleet"]["units"] == ['UN33,700,0,1,']
        assert session['user_object']["userInfo"]["world"]["objects"] == [un33]  # wave 2's loss undone
        assert session['user_object']["userInfo"]["player"]["inventory"]["items"]["V06"] == 0  # died in wave 1

        battle_engine.remove_killed_player_units([0, 700], [0, 0])  # the continued wave is lost too

        assert session['user_object']["userInfo"]["world"]["objects"] == []


def test_survival_continue_after_a_page_load_brings_back_the_whole_wave():
    with app.test_request_context():
        setup_session()
        session['user_object']["userInfo"]["player"] = {"inventory": {"items": {"V06": 1}}, "level": 50}
        un33 = {"id": 5, "itemName": battle_engine.lookup_item_by_code("UN33")["-name"], "position": "1,1,0"}
        session['user_object']["userInfo"]["world"]["objects"] = [dict(un33)]
        player_fleet = "fleet16_%s" % battle_engine.get_zid()
        battle_engine.load_survival_mode({"set": "set3", "eliteMode": False})
        battle_engine.load_survival_mode({"playerFleetName": player_fleet, "set": None, "eliteMode": False, "playerFleet": {
            "name": player_fleet, "type": "army", "status": 2152, "uid": str(battle_engine.get_zid()),
            "units": ["V06,180,0,0,0", "UN33,780,0,1,0"]}})
        g.friendly_fleet = player_fleet
        session["battle"] = ([180, 780], [20], [], session["battle"][3])
        battle_engine.remove_killed_player_units([180, 780], [0, 700])  # the V06 died
        battle_engine.prepare_paused_battles_for_page_load(session['user_object'])  # page load mid-wave
        session["battle"], session["fleets"] = None, {}
        battle_engine.load_survival_mode({"set": "set3", "eliteMode": False})  # continue the paused wave
        g.friendly_fleet = session["survival"]["player_fleet"]
        battle_engine.remove_killed_player_units([0, 700], [0, 0])  # the UN33 died: wave lost
        battle_engine.handle_loss([0, 0])

        res = battle_engine.load_survival_mode({"set": None, "eliteMode": False, "continueGame": True})["data"]

        assert res["playerFleet"]["units"] == ['V06,,0,0,', 'UN33,,0,1,']  # as wave 1 started: full strength
        assert session['user_object']["userInfo"]["player"]["inventory"]["items"]["V06"] == 1
        assert session['user_object']["userInfo"]["world"]["objects"] == [un33]


def test_used_ally_stays_used_after_a_page_load(monkeypatch):
    monkeypatch.setattr(battle_engine, "report_battle_log", lambda *args: None)
    with app.test_request_context():
        player_fleet, enemy_fleet = setup_paused_campaign_battle()
        session['user_object']["userInfo"]["player"].update(tutorialProgress="tut_step_powerUpPowerUsed", energy=35,
                                                              energyMax=35, lastEnergyCheck=0)
        session['user_object']["userInfo"]["world"].update(randSeedW=1234567, randSeedZ=7654321)
        session["quests"] = []
        session["fleets"]["ally_" + player_fleet] = ["M14"]  # a mercenary
        # the client names the fleet the power-up targets: the enemy fleet
        battle_engine.assign_consumable_response({"id": 1, "ch": 3474, "level": 50, "name": "M14", "fleet": enemy_fleet,
                                                  "map": "C037", "code": "A0A"})
        battle_engine.pause_current_battle()
        battle_engine.prepare_paused_battles_for_page_load(session['user_object'])

        player, enemy = session['user_object']["userInfo"]["world"]["fleets"]
        assert player["allies"] == [{"uid": "M14", "s": 1}]


def test_page_load_on_the_pre_battle_screen_keeps_no_battle():
    with app.test_request_context():
        setup_session()
        zid = battle_engine.get_zid()
        session['user_object']["userInfo"]["player"] = {"inventory": {"items": {}}, "level": 50}
        session['user_object']["userInfo"]["world"]["objects"] = []
        enemy_fleet = "fleet25_%s" % zid
        session["fleets"] = {enemy_fleet: {'-U58': '1'}}
        session["battle"] = (None, None, None, battle_engine.BattleContext(map_name="C037", island=2, kind="campaign",
                                                                          enemy_fleet=enemy_fleet))  # beginNextCampaign
        # an older version stashed such a battle without units; the client then hung while loading
        session["paused_battles"] = {"fleet9000_%s" % zid: {"battle": [None, None, None, battle_engine.BattleContext(
            map_name="C037", island=2, kind="campaign", player_fleet="fleet9000_%s" % zid, enemy_fleet="fleet9001_%s" % zid)],
            "player_units": [], "enemy_fleet": {'-U58': '1'}, "allies": None, "info": {}}}

        battle_engine.prepare_paused_battles_for_page_load(session['user_object'])

        assert session["paused_battles"] == {}
        assert session['user_object']["userInfo"]["world"]["fleets"] == []
        assert session['user_object']["userInfo"]["world"]["campaign"]["active"]["C037"]["fleets"] == []


def test_combat_damage_base_follows_unit_tiers():
    with app.test_request_context():
        setup_session()
        nimitzern, vintage_bomber = battle_engine.lookup_item_by_code("UM71"), battle_engine.lookup_item_by_code("U72")
        assert (battle_engine.get_unit_tier(nimitzern), battle_engine.get_unit_tier(vintage_bomber)) == (8, 1)

        session['user_object']["experiments"] = {}  # variant 0: tiers don't matter
        assert battle_engine.get_combat_damage_base(nimitzern, vintage_bomber) == 25
        assert battle_engine.get_combat_damage_base(vintage_bomber, nimitzern) == 25

        session['user_object']["experiments"] = {"empire_combat_damage": battle_engine.COMBAT_DAMAGE_VARIANT}
        assert battle_engine.get_combat_damage_base(nimitzern, vintage_bomber) == 25 + 7 * 5
        assert battle_engine.get_combat_damage_base(vintage_bomber, nimitzern) == 10  # 25 - 7 * 5, at least 10
        assert battle_engine.get_combat_damage_base(nimitzern, nimitzern) == 25



def test_same_tier_units_deal_the_same_damage_both_ways():
    with app.test_request_context():
        setup_session()
        session['user_object']["experiments"] = {"empire_combat_damage": battle_engine.COMBAT_DAMAGE_VARIANT}
        cadets, vintage_bomber = battle_engine.lookup_item_by_code("U01"), battle_engine.lookup_item_by_code("U72")
        assert (battle_engine.get_unit_tier(cadets), battle_engine.get_unit_tier(vintage_bomber)) == (1, 1)
        assert battle_engine.get_combat_damage_base(cadets, vintage_bomber) == 25
        assert battle_engine.get_combat_damage_base(vintage_bomber, cadets) == 25
