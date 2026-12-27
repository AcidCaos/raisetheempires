"""Reference data for SettingsTest.  Usage (cwd = game folder):
  cd /tmp/appfiles2/game && PYTHONPATH= python3 -S /tmp/jrte/tools/gen_settings_ref.py [--stub] OUT.json
--stub replaces the quest_engine functions used by state_machine/save_migration by logging no-ops."""
import sys, os, json, hashlib, random, copy, datetime as dtmod, base64, io, contextlib
sys.path.insert(0, 'pydeps'); sys.path.insert(0, '.')
STUB = '--stub' in sys.argv
OUT = [a for a in sys.argv[1:] if not a.startswith('--')][0]
CORPUS = '/tmp/jrte/corpus/c1.jsonl'

with contextlib.redirect_stdout(io.StringIO()):
    import flask
    import game_settings as gs, quest_settings as qs, state_machine as sm, save_engine as se
    import save_migration as smig, language_settings as ls, quest_engine as qe

sys.excepthook = sys.__excepthook__
# ---------------------------------------------------------------- helpers
def tag(o):
    if o is None or isinstance(o, (bool, int, str)): return o
    if isinstance(o, float): return {"$t": "float", "v": repr(o)}
    if isinstance(o, dict):
        if all(isinstance(k, str) for k in o):
            d = {k: tag(v) for k, v in o.items()}
            if "$t" in d: return {"$t": "dict", "items": [[k, tag(v)] for k, v in o.items()]}
            return d
        return {"$t": "dict", "items": [[tag(k), tag(v)] for k, v in o.items()]}
    if isinstance(o, list): return [tag(v) for v in o]
    if isinstance(o, tuple): return {"$t": "tuple", "v": [tag(v) for v in o]}
    if isinstance(o, dtmod.datetime): return {"$t": "datetime", "v": o.isoformat()}
    if isinstance(o, (bytes, bytearray)): return {"$t": "bytes", "v": base64.b64encode(bytes(o)).decode()}
    return {"$t": "repr", "cls": type(o).__name__, "v": repr(o)[:500]}

def untag(o):
    if isinstance(o, list): return [untag(x) for x in o]
    if isinstance(o, dict):
        t = o.get("$t")
        if t == "float": return float(o["v"])
        if t == "dict": return {untag(k): untag(v) for k, v in o["items"]}
        if t == "tuple": return tuple(untag(x) for x in o["v"])
        if t == "datetime": return dtmod.datetime.fromisoformat(o["v"])
        if t == "bytes": return base64.b64decode(o["v"])
        if t == "repr": return {"$repr": o["cls"], "v": o["v"]}
        return {k: untag(v) for k, v in o.items()}
    return o

def md5(o):  # of json.dumps(tag(o))
    return hashlib.md5(json.dumps(tag(o)).encode()).hexdigest()

def fh(x): return repr(x)

class Sess(dict):
    sid = 'x'
S = Sess()
FIXED = [dtmod.datetime(2026, 12, 6, 9, 0, 0)]
class FakeDT(dtmod.datetime):
    @classmethod
    def now(cls, tz=None): return FIXED[0]
LOG = []
for name in ('game_settings', 'state_machine', 'save_engine', 'save_migration', 'quest_engine', 'battle_engine'):
    m = sys.modules.get(name)
    if m is None: continue
    if hasattr(m, 'session'): m.session = S
    if getattr(m, 'datetime', None) is dtmod.datetime: m.datetime = FakeDT

if STUB:
    def _s(name):
        def f(*a):
            LOG.append(name); return name
        return f
    def hwsc(meta, state, state_machine, game_item, step, previous_state, r1, r2):
        LOG.append("hwsc|%s|%s|%s|%s|%s|%s" % (state.get('-stateName'), game_item.get('-name'), step,
                                               previous_state.get('-stateName'), r1, r2))
    sm.handle_world_state_change = hwsc
    def roll():
        LOG.append("roll"); return random.random()
    sm.roll_reward_random_float = roll
    sm.handle_quest_progress = lambda meta, f: LOG.append("hqp")
    sm.progress_upgrades_count = lambda: "puc"
    sm.progress_resource_added_count = lambda state, prefix: "prac" + prefix
    sm.activate_unlocked_quests = lambda nq, meta: LOG.append("auq")
    sm.merge_quest_progress = lambda nq, l, label: LOG.append("mqp|" + label)
    smig.handle_quest_progress = lambda meta, f: LOG.append("hqp")

out = {"stub": STUB}
G = gs.game_settings['settings']
items = G['items']['item']

def attempt(f, *a):
    try: return {"v": f(*a)}
    except Exception as e: return {"err": type(e).__name__}

# ---------------------------------------------------------------- lookups
names = sorted(set(e['-name'] for e in items)) + ['__none__', None, 5]
r = {}
for n in names:
    x = attempt(gs.lookup_item_by_name, n)
    r[json.dumps(n)] = {"err": x["err"]} if "err" in x else {"h": md5(x["v"])}
out["by_name"] = r
codes = sorted(set(e['-code'] for e in items)) + ['__none__', None]
r = {}
for n in codes:
    x = attempt(gs.lookup_item_by_code, n)
    r[json.dumps(n)] = {"err": x["err"]} if "err" in x else {"h": md5(x["v"])}
out["by_code"] = r
types = sorted(set(e['-type'] for e in items)) + ['nope']
out["by_type"] = {t: [e['-code'] + "/" + e['-name'] for e in gs.lookup_items_by_type(t)] for t in types}
out["by_type_sub"] = {}
for t in types[:12]:
    subs = sorted(set(e.get('-subtype') or '' for e in items if e['-type'] == t)) + [None, 'zz']
    for s in subs:
        out["by_type_sub"][json.dumps([t, s])] = [e['-code'] for e in gs.lookup_items_by_type_and_subtype(t, s)]
ucs = sorted(set(e.get('-unitClass') for e in items if e.get('-unitClass'))) + [None, 'zz']
out["by_unit_class"] = {json.dumps(u): [e['-code'] + "/" + e['-name'] for e in gs.lookup_items_by_unit_class(u)] for u in ucs}
out["workers_yield"] = [e['-code'] for e in gs.lookup_items_with_workers_yield()]
refs = [{"referenceItem": e['-code'] + ":x"} for e in items[:5]] + [None, {}, {"referenceItem": ""}, {"referenceItem": None}, {"referenceItem": "zzz:1"}]
out["reference_item"] = [{"err": x["err"]} if "err" in (x := attempt(gs.lookup_reference_item, c)) else {"h": md5(x["v"])} for c in refs]
out["reference_item_in"] = [tag(c) for c in refs]

vr = [e['-name'] for e in G['visitorRewards']['reward']] + ['nope', None]
out["visitor_reward"] = {json.dumps(n): ({"err": x["err"]} if "err" in (x := attempt(gs.lookup_visitor_reward, n)) else {"h": md5(x["v"])}) for n in vr}
ctn = [e['-name'] for e in items if '-crewTemplate' in e][:400] + ['nope']
out["crew_template"] = {n: ({"err": x["err"]} if "err" in (x := attempt(gs.lookup_crew_template, n)) else {"h": md5(x["v"])}) for n in ctn}
sets = G['survivalModeSets']['set']
wv = []
for st in sets:
    for w in st['wave'][:3]:
        wv.append([st.get('-name'), w['-index']])
wv += [['nope', 1], [sets[0].get('-name'), 9999]]
out["wave"] = {json.dumps(k): ({"err": x["err"]} if "err" in (x := attempt(gs.lookup_wave, k[0], k[1])) else {"h": md5(x["v"])}) for k in wv}
out["wave_in"] = wv

# state machines with all define variants
sms = {}
for e in items:
    if 'stateMachineValues' in e:
        smv = e['stateMachineValues']
        rv = None
        key = e['-name'] + "|" + e['-code']
        x = attempt(lambda: gs.lookup_state_machine(smv['-stateMachineName'], smv.get('define', []), None))
        sms[key] = {"err": x["err"]} if "err" in x else {"h": md5(x["v"])}
        # with reference values of some other item
        for o in items[:40]:
            if 'referenceValues' in o and isinstance(o['referenceValues'], dict) and 'define' in o['referenceValues']:
                x = attempt(lambda: gs.lookup_state_machine(smv['-stateMachineName'], smv.get('define', []), o['referenceValues'].get('define')))
                sms[key + "|ref" + o['-code']] = {"err": x["err"]} if "err" in x else {"h": md5(x["v"])}
                break
out["state_machines"] = sms
out["raw_sm"] = {s['-name']: ({"err": x["err"]} if "err" in (x := attempt(gs.lookup_raw_state_machine, s['-name'])) else {"h": md5(x["v"])}) for s in G['stateMachines']['stateMachine']}
out["raw_sm_err"] = attempt(gs.lookup_raw_state_machine, 'nope')

# repl_dict direct
cases = [({"a": "x$A$y", "b": {"c": "v:$B", "d": ["q"]}}, {"$A": "1", "$B": "2"})]
rd = []
for d, rep in [({"a": "pre:$A:post", "b": "$A", "c": {"e": "k:$B"}, "f": [{"g": "$A$B"}], "h": "no"}, {"$A": "1", "$B": "2"}),
               ({"a": "ab:cd", "b": "$Z:cd", "c": "$Z"}, {"$Z": "zz"}),
               ({"a": "$Q:w"}, {"$Q": ""}),
               ({"a": "$Q"}, {})]:
    d = copy.deepcopy(d); x = attempt(gs.repl_dict, d, rep)
    rd.append({"in": [tag(d), rep], "out": tag(d)} if False else {"d": copy.deepcopy(d)})
rd = []
for d, rep in [({"a": "pre:$A:post", "b": "$A", "c": {"e": "k:$B"}, "f": [{"g": "$A$B"}], "h": "no"}, {"$A": "1", "$B": "2"}),
               ({"a": "ab:cd", "b": "$Z:cd", "c": "$Z"}, {"$Z": "zz"}),
               ({"a": "$Q:w"}, {"$Q": ""}),
               ({"a": "$Q"}, {}), ({"a": "x$A:y", "b": "$A:"}, {"$A": "k:"})]:
    inp = copy.deepcopy(d)
    x = attempt(gs.repl_dict, d, rep)
    rd.append({"in": inp, "rep": rep, "out": d, "err": x.get("err")})
out["repl_dict"] = rd

# urls
urls = gs.fetch_urls()
out["urls"] = {"n": len(urls), "h": hashlib.md5(json.dumps(urls).encode()).hexdigest()}
out["allies"] = {k: md5(v) for k, v in gs.allies.items()}
out["allies_keys"] = sorted(gs.allies.keys())
out["initial_island"] = md5(gs.initial_island)
out["game_settings_h"] = md5(gs.game_settings)

# zid
out["zid"] = {}
for sid in ["abc", "", "7f3a9c2e-1b4d-4e8a-9f60-aa11bb22cc33", "ÄÖü-sid", "x" * 200, "dGhpcyBpcyBhIHNlc3Npb24gaWQ"]:
    S.sid = sid
    out["zid"][sid] = gs.get_zid()
S.sid = 'x'

# quest settings
out["quests"] = {"sequels": md5(qs.sequels), "prequels": md5(qs.prequels), "debut": md5(qs.debut_quests),
                 "titles": md5(qs.quest_titles), "n_titles": len(qs.quest_titles),
                 "n_lang": len(qs.language_strings), "lang": md5(qs.language_strings),
                 "settings": md5(qs.quest_settings)}
out["lang_sample"] = {k: v for k, v in list(ls.language_strings().items())[:5]}

# corpus sessions
recs = [json.loads(l) for l in open(CORPUS)]
sessions = []
for rec in recs:
    sb = rec['session_before']
    if isinstance(sb, dict) and 'user_object' in sb: sessions.append((rec['now'], sb))
out["n_sessions"] = len(sessions)

def fresh(i):
    return untag(sessions[i][1])

# validate / friends / ids
saves = [fresh(i) for i in range(len(sessions))]
# some broken variants
b1 = fresh(0); b1['user_object']['userInfo']['player']['level'] = 'x'
b2 = fresh(0); del b2['user_object']['userInfo']['player']['uid']
b3 = fresh(0); b3['user_object']['userInfo']['player']['level'] = -9
b4 = fresh(0); b4['profilePic'] = 'p.png'
b5 = fresh(0); b5['user_object']['userInfo']['world']['resources']['coins'] = 1.5
b6 = fresh(0); b6['user_object']['userInfo']['player']['uid'] = True
blank = {'x': 1}
allsaves = saves[:6] + [b1, b2, b3, b4, b5, b6]
out["validate"] = [[se.validate_save(s), se.validate_save(s, True)] for s in allsaves] + [[se.validate_save(blank), se.validate_save(blank, True)]]
out["friends"] = md5(gs.get_sessions_friends(allsaves))
out["friends_empty"] = md5([gs.get_sessions_friends([]), gs.get_sessions_friends(None)])
out["ids"] = gs.get_sessions_id(allsaves)

# lookup_object & friends, yield
S.clear(); S.update(fresh(1))
objs = S['user_object']['userInfo']['world']['objects']
lo = []
for o in objs[:30] + [{'id': -12345, 'itemName': 'x'}]:
    x = attempt(se.lookup_object, o['id'])
    lo.append({"err": x["err"]} if "err" in x else {"h": md5(x["v"])})
out["lookup_object"] = lo
out["lookup_object_ids"] = [o['id'] for o in objs[:30]] + [-12345]
inames = sorted(set(o['itemName'] for o in objs))[:20]
out["by_item_name"] = {n: [o['id'] for o in se.lookup_objects_by_item_name(n)] for n in inames + ['nope']}
out["by_pos"] = [[x, y, rr, [o['id'] for o in se.lookup_objects_save_by_position(S, x, y, rr)]] for x, y, rr in [(0, 0, 10), (60, 60, 20), (50, 40, 100), (0, 0, 1000), (-5, -5, 3), (70.5, 60, 9.5)]]
out["lookup_yield"] = gs.lookup_yield()
out["get_dict"] = [md5(se.get_dict(S, "user_object", "userInfo", "player")), md5(se.get_dict(S, "user_object", "nope", "x")), md5(se.get_dict(S))]

# replenish_energy / expansions
rep = []
for dt, last, en, enmax in [("2026-12-06T09:00:00", 1796547000.0, 10, 20), ("2026-12-06T09:00:00.500000", 1796540000.5, 3, 46),
                            ("2026-12-06T09:00:00", 1796547590.0, 46, 46), ("2026-12-06T09:00:00", 1796000000.0, 50, 46),
                            ("2026-12-06T09:00:00", 1796547300.0, 5, 6), ("2026-12-06T09:00:00", 1796547000, 5, 100)]:
    FIXED[0] = dtmod.datetime.fromisoformat(dt)
    S.clear(); S.update(fresh(1))
    p = S['user_object']['userInfo']['player']
    p['lastEnergyCheck'] = last; p['energy'] = en; p['energyMax'] = enmax
    gs.replenish_energy()
    rep.append({"dt": dt, "last": tag(last), "en": en, "max": enmax, "out": tag(p['energy']), "lec": tag(p['lastEnergyCheck'])})
out["replenish"] = rep
exp = []
S.clear(); S.update(fresh(1))
p = S['user_object']['userInfo']['player']
p['expansions']['data'] = [0] * 23
for idx in [0, 1, 31, 32, 33, 156, 157, 181, 206, 207, 63, 64, 700]:
    r_ = attempt(gs.unlock_expansion, idx)
    exp.append(["u", idx, r_.get("err"), list(p['expansions']['data'])])
for idx in [0, 156, 33, 31, 700, 1]:
    r_ = attempt(gs.relock_expansion, idx)
    exp.append(["r", idx, r_.get("err"), list(p['expansions']['data'])])
out["expansions"] = exp

# parse_duration
pd = []
for d in ['0', '0s', '2.0s', '5ms', '1m', '1.5h', '2d', 'rand:1d,4d', '10', '1e3', ' 5 ', '', 'x', '30s', '250ms', '3.5m']:
    x = attempt(sm.parse_duration, d)
    pd.append([d, tag(x["v"]) if "v" in x else {"err": x["err"]}])
out["parse_duration"] = pd

# randomReward
rr = []
cas = G['casino']['rewards']
for b in cas[:6]:
    for sd in (1, 2, 3):
        random.seed(sd)
        x = attempt(gs.randomReward, b['-item'])
        rr.append([b['-item'], sd, tag(x["v"]) if "v" in x else {"err": x["err"]}])
random.seed(1); x = attempt(gs.randomReward, 'nope'); rr.append(['nope', 1, {"err": x["err"]}])
out["random_reward"] = rr

# ---------------------------------------------------------------- stateful: state machine
def run_case(si, fn, seed, now, setup=None):
    """Runs fn() against a fresh copy of session si; returns (record)."""
    LOG.clear()
    S.clear(); S.update(fresh(si))
    FIXED[0] = dtmod.datetime.fromisoformat(now)
    ctx = {}
    if setup: setup(ctx)
    random.seed(seed)
    err = None
    try: fn(ctx)
    except Exception as e: err = type(e).__name__
    rec = {"err": err, "h": md5({"s": dict(S), "x": ctx.get("save"), "meta": ctx.get("meta")}),
           "rnd": fh(random.random()), "log": list(LOG)}
    return rec

sm_cases = []
n_ses = min(len(sessions), 8)
rng = random.Random(5)
for si in range(0, len(sessions), max(1, len(sessions) // n_ses)):
    now = sessions[si][0]
    ses = fresh(si)
    objs = ses['user_object']['userInfo']['world']['objects']
    cand = []
    for o in objs:
        try: it = gs.lookup_item_by_name(o['itemName'])
        except Exception: continue
        cand.append((o, 'stateMachineValues' in it))
    withsm = [o for o, h in cand if h]
    without = [o for o, h in cand if not h]
    picks = withsm[::max(1, len(withsm) // 14)][:14] + without[:2]
    for o in picks:
        for (dc, su, cn, off, refmode) in [(True, False, True, 0, 0), (True, False, False, 0, 0), (True, True, False, 0, 0), (False, False, True, 0, 0),
                                           (True, False, False, -86400000 * 3, 0), (False, False, True, -10_000_000, 0), (True, True, True, -5000, 1),
                                           (True, False, False, 100000, 1), (False, True, False, -2000000000, 0), (False, False, False, -86400000 * 10, 0)]:
            seed = rng.randrange(10**6)
            ts = dtmod.datetime.fromisoformat(now).timestamp()
            ref = o.get('referenceItem') if refmode == 0 else None
            case = {"si": si, "now": now, "id": o['id'], "dc": dc, "su": su, "cn": cn, "off": off, "ref": ref, "seed": seed, "kind": "click"}
            def setup(ctx, o=o, off=off, ts=ts):
                ob = [x for x in S['user_object']['userInfo']['world']['objects'] if x['id'] == o['id']][0]
                ob['lastUpdated'] = ts * 1000 + off
                ctx["meta"] = {}
            def fn(ctx, o=o, dc=dc, su=su, cn=cn, ref=ref):
                sm.click_next_state(dc, o['id'], ctx["meta"], 0, ref, su, False, None, False, None, cn)
            case.update(run_case(si, fn, seed, now, setup))
            sm_cases.append(case)
# tending
for si in range(0, len(sessions), max(1, len(sessions) // 3)):
    now = sessions[si][0]
    ses = fresh(si)
    objs = ses['user_object']['userInfo']['world']['objects']
    n = 0
    for o in objs:
        try: it = gs.lookup_item_by_name(o['itemName'])
        except Exception: continue
        if 'stateMachineValues' not in it: continue
        for tt in ("mine", "harvest", "clear", "zzz", None):
            for pb in (False, True):
                seed = 7 + n
                case = {"si": si, "now": now, "id": o['id'], "tt": tt, "pb": pb, "seed": seed, "kind": "tend"}
                def setup(ctx):
                    ctx["meta"] = {}; ctx["save"] = fresh((si + 1) % len(sessions))
                    ob = [x for x in ctx["save"]['user_object']['userInfo']['world']['objects']]
                def fn(ctx, o=o, tt=tt, pb=pb):
                    ctx["save"]['user_object']['userInfo']['world']['objects'] = S['user_object']['userInfo']['world']['objects']
                    sm.click_next_state(True, o['id'], ctx["meta"], 0, o.get('referenceItem'), False, True, ctx["save"], pb, tt, False)
                case.update(run_case(si, fn, seed, now, setup))
                sm_cases.append(case)
        n += 1
        if n >= 6: break
out["click_cases"] = sm_cases

# do_state_rewards / do_costs over every state of every state machine
state_cases = []
allstates = []
for m_ in G['stateMachines']['stateMachine']:
    for st in m_['state']:
        allstates.append(st)
rng2 = random.Random(9)
hand = [{"-xp": "100000", "-coins": "5", "-oil": "3|2", "-elementZ": "5", "-buildable": "1", "-upgrade": "1", "-energy": "-3", "-cash": "2", "-nrare0": "4", "-rare": "1"},
        {"-xp": "5000000", "-wood": "9", "-uranium": "2|1", "-socialXpGood": "3", "-socialXpBad": "1", "-aluminum": "7", "-copper": "1", "-gold": "1", "-iron": "1"},
        {}, {"-elementZ": 0, "-energy": "4"}, {"-xp": "12|3"}, {"-upgrade": "1"}, {"-buildable": "2"}, {"-xp": "40"}]
pool = hand + rng2.sample(allstates, min(160, len(allstates)))
for k, st in enumerate(pool):
    for refs in (None, "B124:units", "ZZ"):
        si = k % len(sessions)
        seed = 100 + k
        now = sessions[si][0]
        case = {"kind": "rewards", "si": si, "now": now, "state": tag(st), "ref": refs, "seed": seed, "pb": (k % 3 == 0)}
        def setup(ctx): ctx["meta"] = {}
        def fn(ctx, st=st, refs=refs, pb=(k % 3 == 0)):
            sm.do_state_rewards(copy.deepcopy(st), refs, ctx["meta"], pb)
        case.update(run_case(si, fn, seed, now, setup))
        state_cases.append(case)
    si = k % len(sessions); now = sessions[si][0]
    case = {"kind": "costs", "si": si, "now": now, "state": tag(st), "seed": 1}
    def fn2(ctx, st=st): sm.do_costs(copy.deepcopy(st))
    case.update(run_case(si, fn2, 1, now))
    state_cases.append(case)
out["state_cases"] = state_cases

# ---------------------------------------------------------------- migration
mig = []
for si in range(0, len(sessions), 3):
    now = sessions[si][0]
    for ver in ["0.02a", "0.03a", "0.04a", "0.05a", "0.05a.x", "0.06a", "0.07a", "0.08a", "0.08a_preview", "0.01a", None]:
        seed = 3 + si
        case = {"kind": "mig", "si": si, "now": now, "ver": ver, "seed": seed}
        def setup(ctx, ver=ver):
            ctx["meta"] = {}
            if ver == "0.08a_preview":
                S['user_object']['experiments'].pop('empire_mech_lab_master', None)
            if ver in ("0.02a",):
                for q in S.get('quests', []): q['complete'] = False if (hash(q.get('name', '')) % 2 == 0 and False) else q['complete']
        def fn(ctx, ver=ver):
            v = "0.08a" if ver == "0.08a_preview" else ver
            smig.migrate(ctx["meta"], v, "0.08a.2026_11_03")
        case.update(run_case(si, fn, seed, now, setup))
        mig.append(case)
for fixer in ("govt_fixer", "crew_fixer"):
    for si in range(0, len(sessions), 7):
        now = sessions[si][0]
        case = {"kind": fixer, "si": si, "now": now, "seed": 1}
        def setup(ctx):
            for k, o in enumerate(S['user_object']['userInfo']['world']['objects']):
                if k % 5 == 0: o['crewInfo'] = [1, 2, -1, 'a']
                if k % 7 == 0: o['itemName'] = 'Parliament'; o['state'] = '9'; o.pop('crewInfo', None)
                if k % 11 == 0: o['itemName'] = 'Mint'; o['state'] = 3; o.pop('crewInfo', None)
        def fn(ctx, fixer=fixer): getattr(smig, fixer)()
        case.update(run_case(si, fn, 1, now, setup))
        mig.append(case)
# create_backup
for si in (0, 3):
    now = sessions[si][0]
    case = {"kind": "backup", "si": si, "now": now, "seed": 1}
    def fn(ctx): se.create_backup("msg"); se.create_backup("msg2")
    case.update(run_case(si, fn, 1, now))
    mig.append(case)
out["mig_cases"] = mig

json.dump(out, open(OUT, 'w'))
print("wrote", OUT, "click", len(sm_cases), "states", len(state_cases), "mig", len(mig))
