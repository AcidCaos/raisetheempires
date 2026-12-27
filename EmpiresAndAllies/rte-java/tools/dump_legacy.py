"""Dump flask-session rows (+ expected decode, tagged like record_server.tag) for LegacyImportTest.
usage: dump_legacy.py out.jsonl save.db [save.db ...]"""
import sys, json, base64, sqlite3, pickle, datetime
sys.path.insert(0, '/tmp/appfiles2/game/pydeps')
sys.path.insert(0, '/tmp/apk/EmpiresAndAllies/rte-pydeps')
import msgpack as _mp
from msgspec import msgpack as shim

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
    if isinstance(o, datetime.datetime): return {"$t": "datetime", "v": o.isoformat()}
    if isinstance(o, (bytes, bytearray)): return {"$t": "bytes", "v": base64.b64encode(bytes(o)).decode()}
    return {"$t": "repr", "cls": type(o).__name__, "v": repr(o)[:500]}

def plain(o):  # ASObject (dict subclass) -> dict
    if isinstance(o, dict): return {k: plain(v) for k, v in o.items()}
    if isinstance(o, list): return [plain(v) for v in o]
    if isinstance(o, tuple): return tuple(plain(v) for v in o)
    return o

out = open(sys.argv[1], 'w')
n = 0
def emit(sid, blob, exp):
    global n
    out.write(json.dumps({"sid": sid, "blob": base64.b64encode(blob).decode(), "expected": tag(exp)}) + "\n"); n += 1

for p in sys.argv[2:]:
    c = sqlite3.connect(p)
    for sid, d in c.execute('select session_id,data from sessions'):
        d = bytes(d) if not isinstance(d, str) else d.encode('latin1')
        exp = plain(pickle.loads(d) if d[:1] == b"\x80" else shim.decode(d))
        emit(sid, d, exp)
        # extra formats from the same value
        emit(sid + "#mp", _mp.packb(exp, use_bin_type=True, default=lambda o: o.isoformat()), shim.decode(_mp.packb(exp, use_bin_type=True, default=lambda o: o.isoformat())))
        emit(sid + "#p2", pickle.dumps(exp, protocol=2), exp)
        emit(sid + "#p3", pickle.dumps(exp, protocol=3), exp)
        emit(sid + "#p5", b"\xc1RTEPKL1" + pickle.dumps(exp, protocol=5), exp)
# synthetic edge values
edge = {"i": [0, 1, -1, 127, 128, 255, 256, 65535, 65536, -32, -33, -129, -32769, 2**31, -2**31-1, 2**40, -2**40, 2**62],
        "f": [0.0, 1.5, -2.25, 1e300], "s": ["", "é", "日本", "x" * 40, "y" * 300], "n": None, "t": True, "u": False,
        "b": b"\x00\x01\xff", "d": {1: "a", "k": {"z": []}}, "tup": (1, "a"),
        "dt": datetime.datetime(2025, 3, 4, 5, 6, 7, 123456), "big": list(range(70000))[:70], "nested": [[[]]]}
for proto in (2, 3, 4, 5):
    emit("edge-p%d" % proto, pickle.dumps(edge, protocol=proto), edge)
e2 = dict(edge); e2["tup"] = list(e2["tup"]); e2["dt"] = e2["dt"].isoformat(); e2["b"] = b"\x00\x01\xff"
mp = _mp.packb(e2, use_bin_type=True)
emit("edge-mp", mp, shim.decode(mp))
print("rows", n)
