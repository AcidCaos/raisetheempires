class_name GameData
extends RefCounted

# port of game_settings.py + quest_settings.py lookups (indexed instead of linear scans)

const SETTINGS_PATH := "res://data/sim/gamesettings.json"
const QUESTS_PATH := "res://data/sim/questsettings.json"
const ALLIES_PATH := "res://data/sim/allies.json"
const INITIAL_ISLAND_PATH := "res://data/sim/initial-island.json"

static var settings: Dictionary = {}
static var items_by_name: Dictionary = {}
static var items_by_code: Dictionary = {}
static var items: Array = []
static var state_machines: Dictionary = {}
static var quests: Dictionary = {}
static var quest_list: Array = []
static var prequels: Dictionary = {}   # ordered like quest_settings.prequels
static var allies: Dictionary = {}
static var initial_island: Dictionary = {}
static var levels: Array = []
static var energy_caps: Dictionary = {}
static var _sm_cache: Dictionary = {}


static func ensure_loaded() -> bool:
	if not settings.is_empty():
		return true
	var g: Variant = SimUtil.load_json(SETTINGS_PATH)
	var q: Variant = SimUtil.load_json(QUESTS_PATH)
	if not (g is Dictionary and q is Dictionary):
		return false
	settings = g.settings
	items = SimUtil.simple_list(settings.items.item)
	for it: Dictionary in items:
		if it.has("-name"):
			items_by_name[it["-name"]] = it
		if it.has("-code"):
			items_by_code[it["-code"]] = it
	for sm: Dictionary in SimUtil.simple_list(settings.stateMachines.stateMachine):
		state_machines[sm["-name"]] = sm
	levels = SimUtil.simple_list(settings.levels.level)
	for e: Dictionary in SimUtil.simple_list(settings.energycaps.energycap):
		if not energy_caps.has(e["-level"]):
			energy_caps[e["-level"]] = e["-cap"]
	_load_quests(q)
	var a: Variant = SimUtil.load_json(ALLIES_PATH)
	allies = a if a is Dictionary else {}
	var ii: Variant = SimUtil.load_json(INITIAL_ISLAND_PATH)
	initial_island = ii if ii is Dictionary else {}
	SimUtil.normalize(initial_island)
	SimUtil.normalize(allies)
	return true


static func _load_quests(q: Dictionary) -> void:
	quest_list = SimUtil.simple_list(q.quests.quest)
	var sequels := {}
	for quest: Dictionary in quest_list:
		quests[quest["_name"]] = quest
		var names := []
		for sq: Variant in SimUtil.simple_list(quest.get("sequels", "")):
			for t: Dictionary in SimUtil.simple_list(sq.get("sequel") if sq is Dictionary else null):
				names.append(t["_name"])
		sequels[quest["_name"]] = names
	prequels = {}
	for k: String in sequels:
		for v: String in sequels[k]:
			if not prequels.has(v):
				prequels[v] = []
			prequels[v].append(k)
	for g: String in sequels:   # debut quests: no prequel
		if not prequels.has(g):
			prequels[g] = []


static func item_by_name(name: String) -> Dictionary:
	if not items_by_name.has(name):
		push_error("Could not look up item by name " + name)
		return {}
	return items_by_name[name]


static func item_by_code(code: String) -> Dictionary:
	if not items_by_code.has(code):
		push_error("Could not look up item by code " + code)
		return {}
	return items_by_code[code]


static func has_code(code: String) -> bool:
	return items_by_code.has(code)


static func reference_item(obj: Variant) -> Dictionary:
	if obj is Dictionary and obj.get("referenceItem"):
		return item_by_code(str(obj.referenceItem).split(":")[0])
	return {}


static func items_by_type(type: String) -> Array:
	return items.filter(func(e): return e.get("-type") == type)


static func items_by_type_and_subtype(type: String, subtype: String) -> Array:
	return items.filter(func(e): return e.get("-type") == type and e.get("-subtype") == subtype)


static func items_by_unit_class(unit_class: String) -> Array:
	return items.filter(func(e): return e.get("-unitClass") == unit_class)


static func items_with_workers_yield() -> Array:
	return items.filter(func(e): return e.has("yield") and e["yield"] is Dictionary and e["yield"].has("-workers"))


static func visitor_reward(name: String) -> Dictionary:
	for r: Dictionary in SimUtil.simple_list(settings.visitorRewards.reward):
		if r["-name"] == name:
			return r
	push_error("no visitor reward " + name)
	return {}


static func quest(name: String) -> Variant:
	return quests.get(name)


static func raw_state_machine(name: String) -> Dictionary:
	if not state_machines.has(name):
		push_error("Could not look up state machine by name " + name)
		return {}
	return state_machines[name]


# game_settings.lookup_state_machine: deep copy + "$Name:default" substitution
static func state_machine(name: String, custom_values: Variant, custom_reference_values: Variant = null) -> Dictionary:
	var replacements := {}
	for e: Dictionary in SimUtil.simple_list(custom_values):
		replacements[e["-name"]] = e["-value"]
	var ref := {}
	for e: Dictionary in SimUtil.simple_list(custom_reference_values):
		ref[e["-name"]] = e["-value"]
	if not ref.is_empty():
		replacements = replacements.merged(ref, true)
	var key := name + "|" + JSON.stringify(replacements)
	if not _sm_cache.has(key):
		var sm: Dictionary = raw_state_machine(name).duplicate(true)
		_repl_dict(sm, replacements)
		_sm_cache[key] = sm
	return _sm_cache[key].duplicate(true)


static func _repl_dict(d: Variant, replacements: Dictionary) -> void:
	if d is Array:
		for e: Variant in d:
			_repl_dict(e, replacements)
		return
	for k: Variant in d.keys():
		var v: Variant = d[k]
		if v is Dictionary or v is Array:
			_repl_dict(v, replacements)
		elif v is String and "$" in v:
			var r: String = v
			for s: String in replacements:
				r = r.replace(s, replacements[s])
			if ":" in v:
				var parts := r.split(":", true, 1)
				r = parts[1 if "$" in r else 0] if parts.size() > 1 else parts[0]
			d[k] = r


static func crew_template(building_name: String) -> Dictionary:
	var item := item_by_name(building_name)
	for x: Dictionary in SimUtil.simple_list(settings.crewTemplates.crewTemplate):
		if x["-crew"] == item.get("-crewTemplate"):
			return x
	return {}


static func wave(set_name: String, wave_index: int) -> Dictionary:
	for ws: Dictionary in SimUtil.simple_list(settings.survivalModeSets.set):
		if ws.get("-name") == set_name:
			for w: Dictionary in SimUtil.simple_list(ws.wave):
				if w.get("-index") == str(wave_index):
					return w
	return {}
