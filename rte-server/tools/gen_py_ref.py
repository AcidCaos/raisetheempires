"""Generates CPython reference data for PyRuntimeTest -> /tmp/jrte/test/ref/py_ref.json"""
import json, random, math, datetime, base64, struct, sys
out = {}

def fh(x): return x.hex() if math.isfinite(x) else repr(x)

# ---- random
rnd = []
seeds = [0, 1, 2, 3, 42, 12345, 99999, 2**31, 2**32, 2**32 + 7, 2**40 + 5, 2**62 + 12345, -7, -2**33, 2**63 - 1]
for s in seeds:
    random.seed(s)
    ops = []
    def rec(name, args, val): ops.append({"op": name, "args": args, "v": val})
    for _ in range(3): rec("random", [], fh(random.random()))
    for k in (1, 5, 17, 31, 32, 33, 48, 53, 63): rec("getrandbits", [k], random.getrandbits(k))
    for n in (1, 2, 3, 10, 100, 1000, 2**31, 2**40 + 3, 7): rec("randrange1", [n], random.randrange(n))
    for a, b in ((5, 100), (-10, 10), (0, 2**33)): rec("randrange2", [a, b], random.randrange(a, b))
    for a, b, c in ((0, 1000, 7), (10, 0, -3), (-50, 50, 5)): rec("randrange3", [a, b, c], random.randrange(a, b, c))
    for a, b in ((1, 6), (0, 0), (-5, 5)): rec("randint", [a, b], random.randint(a, b))
    lst = list(range(100, 117))
    for _ in range(4): rec("choice", [lst], random.choice(lst))
    rec("choices_nw", [lst, 6], random.choices(lst, k=6))
    rec("choices_w", [lst[:5], [1, 3, 0, 2.5, 10], 8], random.choices(lst[:5], weights=[1, 3, 0, 2.5, 10], k=8))
    rec("choices_w", [lst, [i + 1 for i in range(17)], 20], random.choices(lst, weights=[i + 1 for i in range(17)], k=20))
    l2 = list(range(20)); random.shuffle(l2); rec("shuffle", [list(range(20))], l2)
    l3 = list(range(3)); random.shuffle(l3); rec("shuffle", [list(range(3))], l3)
    rec("uniform", [1.5, 9.25], fh(random.uniform(1.5, 9.25)))
    rec("sample", [list(range(30)), 4], random.sample(range(30), 4))
    rec("sample", [list(range(30)), 12], random.sample(range(30), 12))
    rec("sample", [list(range(500)), 10], random.sample(range(500), 10))
    for _ in range(1500): random.random()   # cross a state regeneration boundary
    ops.append({"op": "burn", "args": [1500], "v": 0})
    rec("random", [], fh(random.random()))
    out.setdefault("random", []).append({"seed": s, "ops": ops})

# ---- float repr / str
random.seed(7)
fl = [0.0, -0.0, 1.0, 0.1, 0.5, 1e20, 1e16, 1e15, 123456789012345678.0, 1e-4, 1e-5, 1.5e-7, 5e-324, 1.7976931348623157e308,
      float('inf'), float('-inf'), float('nan'), 100.0, 2.5, 0.3, 1/3, 2/3, 1e22, 1e23, 9007199254740993.0, 12345.678, -42.125]
for _ in range(3000):
    e = random.randint(-30, 30)
    fl.append(random.random() * 10**e * random.choice([1, -1]))
for _ in range(500):
    fl.append(struct.unpack('<d', struct.pack('<Q', random.getrandbits(64)))[0])
fl = [x for x in fl]
out["floats"] = [[fh(x), repr(x), json.dumps(x)] for x in fl]

# ---- round
rr = []
vals = [0.5, 1.5, 2.5, -0.5, -1.5, 0.4, -0.4, 2.675, 1.005, 0.125, 0.375, 1234.5678, -99.995, 1e15 + 0.5, 3.14159, 2.5e-5]
for _ in range(300): vals.append(round(random.uniform(-1000, 1000), random.randint(0, 6)))
for x in vals:
    for n in (0, 1, 2, 3):
        rr.append([fh(x), n, fh(round(x, n))])
    rr.append([fh(x), None, round(x)])
out["round"] = rr

# ---- arithmetic
ar = []
nums = [0, 1, -1, 2, -2, 3, 7, -7, 10, 100, -100, 17, 1.0, -1.0, 0.5, -0.5, 2.5, -2.5, 7.25, -7.25, 1e10, 3.0, -3.0, 0.1, 1e-3]
for a in nums:
    for b in nums:
        r = {"a": fh(a) if isinstance(a, float) else a, "af": isinstance(a, float), "b": fh(b) if isinstance(b, float) else b, "bf": isinstance(b, float)}
        def f(fn):
            try:
                v = fn()
                return {"f": isinstance(v, float), "v": fh(v) if isinstance(v, float) else v}
            except ZeroDivisionError:
                return "ZeroDivisionError"
        r["add"] = f(lambda: a + b); r["sub"] = f(lambda: a - b); r["mul"] = f(lambda: a * b)
        r["truediv"] = f(lambda: a / b); r["floordiv"] = f(lambda: a // b); r["mod"] = f(lambda: a % b)
        r["lt"] = a < b; r["eq"] = a == b; r["le"] = a <= b
        ar.append(r)
out["arith"] = ar

# ---- tagged values: repr/str/json/deepcopy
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
    if isinstance(o, bytes): return {"$t": "bytes", "v": base64.b64encode(o).decode()}
    raise TypeError
vs = [
  {"a": 1, "b": [1, 2.0, "x'y", 'q"r', None, True, False], "c": {"d": 1e20, "e": float('inf')}},
  [], {}, [[]], {"k": {}}, "héllo ☃ \U0001F600 \n\t\\ \x01 \x7f", "it's", 'say "hi"', "both ' and \"",
  [1.0, 0.1, 1e-5, 1e16, -0.0, 12345678901234567890.0], {"x": [1, [2, [3, {"y": None}]]]},
  {1: "a", 2: [3]}, {"$t": 5}, {"a": (1, 2), "b": (1,), "c": ()},
  [-5, 0, 2**53, -2**62], "\x00\x1f\x80\xffĀ ", "\ud83d" if False else "ok",
  [True, [False, None]], {"nested": {"a b": {"c": [1.5, 2.5]}}},
  {"s": "tab\there", "u": "é中文"},
]
tv = []
for v in vs:
    tv.append({"tag": tag(v), "repr": repr(v), "str": str(v), "json": json.dumps(v), "len": len(v) if hasattr(v, "__len__") else None, "bool": bool(v)})
out["values"] = tv

# datetimes
out["datetimes"] = [[d.isoformat(), str(d)] for d in (datetime.datetime(2026, 12, 6, 9, 54, 4, 196979), datetime.datetime(2026, 1, 2, 3, 4, 5), datetime.datetime(1999, 12, 31, 23, 59, 59, 1))]

# compare lists
cmpv = [[1, 2], [1, 2, 3], [1, 3], [], [0], [1.0, 2], ["a"], ["b"], ["a", 1]]
out["cmp"] = [[tag(a), tag(b), a < b, a == b] for a in cmpv for b in cmpv if type(a[0] if a else 0) == type(b[0] if b else 0) or not a or not b]

# round-trip json for json.loads parity
jt = '{"a": 1, "b": [1.0, 2e5, -0.0, 1E-7, 1234567890123456789, 0.1, 100000000000000000000.0], "c": "\\u00e9\\ud83d\\ude00\\n", "d": null, "e": true, "f": {"z": 1, "a": 2, "z": 3}, "g": NaN, "h": -Infinity}'
lo = json.loads(jt)
out["loads"] = {"text": jt, "dumps": json.dumps(lo)}
json.dump(out, open('/tmp/jrte/test/ref/py_ref.json', 'w'))
print("ok", len(json.dumps(out)))
