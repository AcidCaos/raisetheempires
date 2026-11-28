class_name SimUtil
extends RefCounted

# helpers that mirror python semantics used by the server code


# game_settings.simple_list: '' -> [], dict -> [dict], list -> list
static func simple_list(v: Variant) -> Array:
	if v == null:
		return []
	if v is Array:
		return v
	if v is String and v == "":
		return []
	return [v]


# python str() of a number as the save stores it (json floats that are integral print as ints)
static func s(v: Variant) -> String:
	if v is float and v == floorf(v) and absf(v) < 1e15:
		return str(int(v))
	return str(v)


static func i(v: Variant) -> int:
	if v == null:
		return 0
	if v is String:
		var t: String = v.strip_edges()
		return t.to_int() if t.is_valid_int() else int(t.to_float())
	if v is bool:
		return 1 if v else 0
	return int(v)


# python int(str(x).split('|')[0])
static func ipipe(v: Variant) -> int:
	return i(s(v).split("|")[0])


# json numbers arrive as floats; turn integral floats back into ints (recursive, in place)
static func normalize(v: Variant) -> Variant:
	if v is float:
		return int(v) if v == floorf(v) and absf(v) < 9.0e15 else v
	if v is Dictionary:
		for k in v.keys():
			v[k] = normalize(v[k])
		return v
	if v is Array:
		for idx in v.size():
			v[idx] = normalize(v[idx])
		return v
	return v


# python round(): half to even
static func py_round(x: float) -> int:
	var f := floorf(x)
	var d := x - f
	if d > 0.5:
		return int(f) + 1
	if d < 0.5:
		return int(f)
	return int(f) if int(f) % 2 == 0 else int(f) + 1


static func get_or(d: Dictionary, key: String, default: Variant) -> Variant:
	var v: Variant = d.get(key)
	return default if v == null else v


# deep comparison used by oracle tests; numbers compare by value, returns "" when equal
static func diff(a: Variant, b: Variant, path := "$") -> String:
	var an := a is int or a is float
	var bn := b is int or b is float
	if an and bn:
		return "" if absf(float(a) - float(b)) <= 1e-6 * maxf(1.0, absf(float(b))) else "%s: %s != %s" % [path, a, b]
	if a is Dictionary and b is Dictionary:
		for k in b:
			if not a.has(k):
				return "%s.%s missing" % [path, k]
		for k in a:
			if not b.has(k):
				return "%s.%s unexpected" % [path, k]
			var d := diff(a[k], b[k], "%s.%s" % [path, k])
			if d != "":
				return d
		return ""
	if a is Array and b is Array:
		if a.size() != b.size():
			return "%s: size %d != %d" % [path, a.size(), b.size()]
		for idx in a.size():
			var d := diff(a[idx], b[idx], "%s[%d]" % [path, idx])
			if d != "":
				return d
		return ""
	if typeof(a) != typeof(b) and not (a == null and b == null):
		return "%s: type %s != %s (%s vs %s)" % [path, type_string(typeof(a)), type_string(typeof(b)), a, b]
	return "" if a == b else "%s: %s != %s" % [path, a, b]


static func load_json(path: String) -> Variant:
	var f := FileAccess.open(path, FileAccess.READ)
	if f == null:
		push_error("missing " + path)
		return null
	return JSON.parse_string(f.get_as_text())
