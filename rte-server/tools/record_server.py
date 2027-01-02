"""Runs the Python game server and records every gateway call for Java parity testing.

Each record (one JSON line in $RTE_CORPUS) holds:
  req_b64      raw AMF request bytes            resp_b64   raw AMF response bytes
  session_before / session_after                 (tagged JSON, see tag())
  now          fixed datetime.now() for the call seed  random.seed() used for the call
Usage: python -S record_server.py <game_dir> <port> <corpus.jsonl>
"""
import base64, datetime as _dtmod, json, os, random, sys, threading
sys.path.insert(0, '/tmp/apk/EmpiresAndAllies/app/src/main/python')

GAME, PORT, OUT = sys.argv[1], int(sys.argv[2]), sys.argv[3]
sys.path.insert(0, os.path.join(GAME, 'pydeps'))

_fixed = {'now': None}
class FakeDT(_dtmod.datetime):
    @classmethod
    def now(cls, tz=None):
        return _fixed['now'] if _fixed['now'] is not None else _dtmod.datetime.now(tz)

def tag(o):
    """JSON with explicit types so Java can rebuild the exact Python value."""
    if o is None or isinstance(o, (bool, int, str)):
        return o
    if isinstance(o, float):
        return {"$t": "float", "v": repr(o)}  # keep 1.0 vs 1, inf, nan
    if isinstance(o, dict):
        if all(isinstance(k, str) for k in o):
            d = {k: tag(v) for k, v in o.items()}
            if "$t" in d: return {"$t": "dict", "items": [[k, tag(v)] for k, v in o.items()]}
            return d
        return {"$t": "dict", "items": [[tag(k), tag(v)] for k, v in o.items()]}
    if isinstance(o, list):
        return [tag(v) for v in o]
    if isinstance(o, tuple):
        return {"$t": "tuple", "v": [tag(v) for v in o]}
    if isinstance(o, _dtmod.datetime):
        return {"$t": "datetime", "v": o.isoformat()}
    if isinstance(o, (bytes, bytearray)):
        return {"$t": "bytes", "v": base64.b64encode(bytes(o)).decode()}
    if hasattr(o, "__struct_fields__"):
        return {"$t": "struct", "cls": type(o).__name__,
                "fields": {f: tag(getattr(o, f)) for f in o.__struct_fields__}}
    return {"$t": "repr", "cls": type(o).__name__, "v": repr(o)[:500]}

import flask
_orig = flask.Flask.full_dispatch_request
_lock = threading.Lock()
_n = [0]
_patched = [False]

def _patch_clock():
    if _patched[0]: return
    for name in ('__main__', 'battle_engine', 'quest_engine', 'game_settings', 'state_machine',
                 'save_migration', 'save_engine', 'logger'):
        m = sys.modules.get(name)
        if m is not None and getattr(m, 'datetime', None) is _dtmod.datetime:
            m.datetime = FakeDT
    _patched[0] = True

def full_dispatch_request(self):
    req = flask.request
    if not req.path.endswith('gateway.php'):
        return _orig(self)
    with _lock:
        _patch_clock()
        _n[0] += 1
        seed = _n[0]
        now = _dtmod.datetime.now()
        _fixed['now'] = now
        random.seed(seed)
        body = req.get_data()
        before = json.loads(json.dumps(tag(dict(flask.session))))
        try:
            resp = _orig(self)
        finally:
            _fixed['now'] = None
        after = tag(dict(flask.session))
        rec = {"sid": getattr(flask.session, "sid", None), "n": seed, "seed": seed, "now": now.isoformat(),
               "req_b64": base64.b64encode(body).decode(),
               "resp_b64": base64.b64encode(resp.get_data()).decode(),
               "session_before": before, "session_after": after}
        with open(OUT, 'a') as f:
            f.write(json.dumps(rec) + "\n")
        return resp

flask.Flask.full_dispatch_request = full_dispatch_request
import android_main
android_main.start(GAME, PORT, os.path.join(os.path.dirname(GAME), 'cache', 'tmp'))
