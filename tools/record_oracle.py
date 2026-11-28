"""Record oracle fixtures from the python server for the Godot simulation port.

Runs the real server functions (empires-server.py, quest_engine, state_machine, battle_engine) inside a
flask test request context with a frozen clock, a fixed offline uid and no other saves, then dumps
each call's response and the resulting session to JSON. The Godot tests replay the same calls and
deep-compare.

Run inside `conda activate empires-env` from the repo root:
    python tools/record_oracle.py            # template + fixtures
    python tools/record_oracle.py --template # only data/sim/new_user_template.json
"""
import argparse
import copy
import json
import os
import sys
import types
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_TEMPLATE = ROOT / "empires-godot" / "data" / "sim" / "new_user_template.json"
OUT_FIXTURES = ROOT / "empires-godot" / "tests" / "fixtures"
OFFLINE_UID = 100001
NOW0 = 1_700_000_000.0
VOLATILE = ("backup", "saved_on")

os.chdir(ROOT)
sys.path.insert(0, str(ROOT))
_stdout = sys.stdout
sys.stdout = open(os.devnull, "w")  # the server modules print a lot
try:
    from flask import Flask, session
    srv = __import__("empires-server")
    import game_settings
    import quest_engine
    import save_engine
    import state_machine
    import battle_engine
finally:
    sys.stdout = _stdout

_now = [NOW0]


class FakeDateTime:
    class _T:
        def __init__(self, t):
            self.t = t

        def timestamp(self):
            return self.t

    @classmethod
    def now(cls):
        return cls._T(_now[0])


def patch():
    battle_engine.report_battle_log = lambda *a, **k: None
    for m in (srv, game_settings, quest_engine, save_engine, state_machine, battle_engine):
        if hasattr(m, "datetime"):
            m.datetime = FakeDateTime
        if hasattr(m, "get_zid"):
            m.get_zid = lambda: OFFLINE_UID
        if hasattr(m, "get_saves"):
            m.get_saves = lambda: []
    srv.sleep = lambda *_: None
    srv.report_tutorial_step = lambda *a, **k: None


def snapshot():
    return {k: copy.deepcopy(v) for k, v in session.items() if k not in VOLATILE}


def jsonable(o):
    import msgspec
    return json.loads(msgspec.json.encode(o, enc_hook=lambda x: x.__dict__ if hasattr(x, "__dict__") else str(x)))


def call(name, params):
    sys.stdout = open(os.devnull, "w")
    try:
        if name == "UserService.initUser":
            return srv.user_response()
        if name == "UserService.tutorialProgress":
            return srv.tutorial_response(params[0], 0, "")
        if name == "WorldService.performAction":
            p = [params[0], types.SimpleNamespace(**params[1]), params[2]]
            return srv.perform_world_response(p)
        table = {
            "UserService.setSeenFlag": lambda: srv.seen_flag_response(params[0]),
            "WorldService.genericString": lambda: srv.generic_string_response(params[0]),
            "UserService.streakBonus": lambda: srv.streak_bonus_response(params[0]),
            "UserService.setWorldName": lambda: srv.world_name_response(params[0]),
            "WorldService.fullScreen": lambda: srv.full_screen_response(),
            "WorldService.viewZoom": lambda: srv.view_zoom_response(params[0].get("zoom")),
            "UserService.buyItem": lambda: srv.buy_item_response(params[0]),
            "UserService.buyExpansion": lambda: srv.buy_expansion_response(params[0]),
            "UserService.purchaseEnergyRefill": lambda: srv.purchase_energy_refill_response(params[0]),
            "WorldService.select": lambda: srv.select_response(params[0]),
            "WorldService.addFleet": lambda: srv.add_fleet_response(params[0]),
            "WorldService.loadWorld": lambda: srv.load_world_response(params),
            "RequestService.crewRequest": lambda: srv.crew_request_response(params),
            "WorldService.spawnFleet": lambda: srv.spawn_fleet(params[0]),
            "WorldService.resolveBattle": lambda: srv.battle_complete_response(params[0]),
            "WorldService.assignConsumable": lambda: srv.assign_consumable_response(params[0]),
            "WorldService.beginNextCampaign": lambda: srv.next_campaign_response(params[0]),
            "PVPService.getUsersInvaderChallenges": lambda: srv.invader_response(),
        }
        return table[name]()
    finally:
        sys.stdout = _stdout


def record(name, steps, initial=None):
    app = Flask(__name__)
    app.secret_key = "oracle"
    out = {"name": name, "initial_session": initial or {}, "steps": []}
    with app.test_request_context():
        session.clear()
        session.update(copy.deepcopy(initial or {}))
        for st in steps:
            if callable(st):
                st = st()
                if st is None:
                    continue
            _now[0] = st.get("now", _now[0])
            try:
                resp = call(st["call"], st.get("params", []))
                err = None
            except Exception as e:  # recorded so the port can match server failures
                resp, err = None, f"{type(e).__name__}: {e}"
            out["steps"].append(jsonable({"call": st["call"], "params": st.get("params", []), "now": _now[0],
                                          "response": resp, "error": err, "session": snapshot()}))
            if err:
                break
    OUT_FIXTURES.mkdir(parents=True, exist_ok=True)
    (OUT_FIXTURES / f"{name}.json").write_text(json.dumps(out, indent=1), encoding="utf-8")
    print(f"[oracle] {name}: {len(out['steps'])} steps" + (f" (stopped: {out['steps'][-1]['error']})" if out["steps"] and out["steps"][-1]["error"] else ""))
    return out


def write_template():
    _now[0] = NOW0
    sys.stdout = open(os.devnull, "w")
    try:
        user = srv.init_user()
    finally:
        sys.stdout = _stdout
    user = copy.deepcopy(user)
    user["userInfo"]["world"]["objects"] = []
    user["userInfo"]["world"]["roadData"] = []
    user["neighbors"] = []
    OUT_TEMPLATE.parent.mkdir(parents=True, exist_ok=True)
    OUT_TEMPLATE.write_text(json.dumps(jsonable(user), indent=1), encoding="utf-8")
    print(f"[oracle] template -> {OUT_TEMPLATE.relative_to(ROOT)}")


def act(step, obj, extra=None, now=None):
    st = {"call": "WorldService.performAction", "params": [step, obj, [extra or {}]]}
    if now is not None:
        st["now"] = now
    return st


def last_id():
    return session["user_object"]["userInfo"]["world"]["globalObjectId"]


def obj_in_lit_area(prefix):
    for o in session["user_object"]["userInfo"]["world"]["objects"]:
        x, y = (int(v) for v in o["position"].split(",")[:2])
        if o["itemName"].startswith(prefix) and 48 <= x <= 63 and 48 <= y <= 71:
            return o
    return None


def home_island_steps():
    t = NOW0
    s = [{"call": "UserService.initUser", "now": t},
         {"call": "UserService.tutorialProgress", "params": ["tut_step_startSpeech"], "now": t + 1},
         act("place", {"id": 0, "itemName": "Barracks 01", "position": "50,62,0"}, now=t + 10)]
    for k in range(3):
        s.append(lambda k=k: act("setState", {"id": last_id(), "itemName": "Barracks 01", "position": "50,62,0"}, now=t + 20 + k * 5))
    # train cadets (contract) and collect them later
    s.append(lambda: act("setState", {"id": last_id(), "itemName": "Barracks 01", "position": "50,62,0"}, {"referenceItem": "U01"}, now=t + 60))
    s.append(lambda: act("setState", {"id": last_id(), "itemName": "Barracks 01", "position": "50,62,0"}, now=t + 300))
    # clear a tree in the starting area
    def tree_click():
        o = obj_in_lit_area("tree")
        return act("setState", {"id": o["id"], "itemName": o["itemName"], "position": o["position"]}, now=t + 320) if o else None
    def tree_clear():
        o = obj_in_lit_area("tree")
        return act("clear", {"id": o["id"], "itemName": o["itemName"], "position": o["position"]}, now=t + 325) if o else None
    s += [tree_click, tree_clear]
    # houses
    s.append(act("place", {"id": 0, "itemName": "Small Island Hut", "position": "48,58,0"}, now=t + 400))
    for k in range(3):
        s.append(lambda k=k: act("setState", {"id": last_id(), "itemName": "Small Island Hut", "position": "48,58,0"}, now=t + 410 + k * 5))
    s.append(act("setState", {"id": 6011, "itemName": "Small Island Hut", "position": "52,55,0"}, now=t + 600))
    # farm: build, plant corn, harvest
    s.append(act("place", {"id": 0, "itemName": "Small Farm", "position": "60,66,0"}, now=t + 700))
    for k in range(3):
        s.append(lambda k=k: act("setState", {"id": last_id(), "itemName": "Small Farm", "position": "60,66,0"}, now=t + 710 + k * 5))
    s.append(lambda: act("setState", {"id": last_id(), "itemName": "Small Farm", "position": "60,66,0"}, {"referenceItem": "SG"}, now=t + 740))
    s.append(lambda: act("setState", {"id": last_id(), "itemName": "Small Farm", "position": "60,66,0"}, now=t + 1200))
    # misc services seen in the first 24 minutes
    s += [{"call": "UserService.setSeenFlag", "params": ["introCine"], "now": t + 1300},
          {"call": "WorldService.fullScreen", "now": t + 1310},
          {"call": "WorldService.viewZoom", "params": [{"zoom": 0.25}], "now": t + 1320},
          {"call": "WorldService.viewZoom", "params": [{"zoom": 0.5}], "now": t + 1330},
          {"call": "UserService.setWorldName", "params": ["Oracle Empire"], "now": t + 1340},
          {"call": "UserService.buyItem", "params": [{"code": "S6", "amount": 1}], "now": t + 1350},
          {"call": "UserService.streakBonus", "params": [{"amount": 100}], "now": t + 1360},
          {"call": "UserService.buyExpansion", "params": [{"index": 92}], "now": t + 1370},
          {"call": "WorldService.select", "params": [{"itemCode": "Z11"}], "now": t + 1380},
          act("place", {"id": 0, "itemName": "infantry01", "position": "56,60,0"}, {"isGift": True}, now=t + 1390),
          act("move", {"id": 6018, "itemName": "infantry01", "position": "57,58,0"}, now=t + 1400),
          {"call": "WorldService.loadWorld", "params": ["-1", 0, None], "now": t + 1500},
          {"call": "UserService.purchaseEnergyRefill", "params": [{}], "now": t + 1600},
          {"call": "UserService.initUser", "now": t + 5000}]
    return s


def record_rng():
    """10k draws of both MWC streams from quest_engine (bit-exact golden for sim.gd)."""
    app = Flask(__name__)
    app.secret_key = "oracle"
    out = []
    with app.test_request_context():
        for seeds in [(5445, 844), (484584, 7549), (1, 1), (4294967295, 123456789)]:
            session["user_object"] = {"userInfo": {"world": {"randSeedW": seeds[0], "randSeedZ": seeds[1],
                                                             "rewardRandSeedW": seeds[0], "rewardRandSeedZ": seeds[1]}}}
            sys.stdout = open(os.devnull, "w")
            try:
                ints = [quest_engine.roll_random() for _ in range(2500)]
                floats = [quest_engine.roll_reward_random_float() for _ in range(2500)]
            finally:
                sys.stdout = _stdout
            out.append({"w": seeds[0], "z": seeds[1], "ints": ints, "floats": floats})
    OUT_FIXTURES.mkdir(parents=True, exist_ok=True)
    (OUT_FIXTURES / "rng.json").write_text(json.dumps(out), encoding="utf-8")
    print("[oracle] rng: 4 seeds x 5000 draws")


def battle_steps():
    t = NOW0
    uid = str(OFFLINE_UID)
    player = "fleet0_" + uid
    s = [{"call": "UserService.initUser", "now": t},
         {"call": "WorldService.spawnFleet", "params": [{"code": "Q6016", "fleet": "fleet1_" + uid}], "now": t + 5},
         {"call": "WorldService.addFleet", "params": [{"name": player, "units": ["U01,,,,"], "type": "army", "uid": uid, "status": 0}], "now": t + 6}]
    state = {"started": False}

    def turn(params, now):
        def f():
            if state["started"] and session.get("battle") is None:
                return None
            state["started"] = True
            return {"call": "WorldService.resolveBattle", "params": [dict(params)], "now": now}
        return f
    # first invasion (quest fleet, scripted 1 cadet vs BD3)
    for k in range(8):
        s.append(turn({"target": "Q6016", "fleet": player, "id": [0, 0]}, t + 10 + k * 4))
        s.append(turn({"target": "Q6016", "fleet": player}, t + 12 + k * 4))
    # Krunsch: Cape Pleasant island 1 then 2 with an ally strike
    def campaign(island_now):
        def f():
            state["started"] = False
            session["battle"] = None
            return {"call": "WorldService.beginNextCampaign", "params": [{"map": "C000"}], "now": island_now}
        return f
    for rnd, base in ((0, t + 100), (1, t + 300)):
        s.append(campaign(base))
        s.append({"call": "WorldService.addFleet", "params": [{"name": player, "units": ["V61,,,,", "U01,,,,", "U01,,,,"], "type": "army", "uid": uid, "status": 0}], "now": base + 1})
        if rnd == 0:
            s.append({"call": "UserService.buyItem", "params": [{"code": "N04", "amount": 1}], "now": base + 2})
            s.append({"call": "WorldService.assignConsumable", "params": [{"code": "N04", "name": "fleet1_" + uid, "id": 0, "fleet": None, "map": "C000", "ch": 2}], "now": base + 3})
        if rnd == 1:
            s.append({"call": "WorldService.assignConsumable", "params": [{"code": "A0A", "name": "-1", "id": 0, "fleet": player, "map": "C000", "ch": 1}], "now": base + 2})
        for k in range(12):
            s.append(turn({"target": "fleet1_" + uid, "fleet": player, "id": [k % 3, 0], "map": "C000"}, base + 10 + k * 4))
            s.append(turn({"target": "fleet1_" + uid, "fleet": player, "map": "C000"}, base + 12 + k * 4))
    s.append({"call": "PVPService.getUsersInvaderChallenges", "now": t + 900})
    return s


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--template", action="store_true")
    a = ap.parse_args()
    patch()
    write_template()
    if a.template:
        return
    record_rng()
    record("home_island", home_island_steps())
    record("battles", battle_steps())


if __name__ == "__main__":
    main()
