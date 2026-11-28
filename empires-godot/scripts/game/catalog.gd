class_name Catalog
extends RefCounted

# item art + store data for the playable island (data/catalog.json from tools/world_export.export_catalog)
# and localized strings (data/l10n.json).

static var data: Dictionary = {}
static var l10n: Dictionary = {}
static var _sm_cache: Dictionary = {}


static func ensure_loaded() -> void:
	if data.is_empty():
		var d: Variant = SimUtil.load_json("res://data/catalog.json")
		data = d if d is Dictionary else {"items": {}, "animations": {}, "store": {}, "store_tabs": []}
		var l: Variant = SimUtil.load_json("res://data/l10n.json")
		l10n = l if l is Dictionary else {}


static func item(name: String) -> Dictionary:
	return data.items.get(name, {})


static func t(key: String, default := "") -> String:
	return l10n.get(key.split(":")[-1], default if default != "" else key)


static func item_name(name: String) -> String:
	return l10n.get(name + "_menuName", name)


# villain item code (v04) -> "Captain Krunsch" (GameItem MENU_FRIENDLYNAME = "<item name>_menuName")
static func villain_name(code: String, default := "The Enemy") -> String:
	var n: String = GameData.item_by_code(code).get("-name", "") if GameData.has_code(code) else ""
	return l10n.get(n + "_menuName", default) if n != "" else default


static func icon(name: String) -> Texture2D:
	var it := item(name)
	var path: Variant = it.get("ref_icon")
	if path == null and it.get("images", {}).has("icon"):
		path = it.images.icon.texture
	if path == null and it.get("images", {}).has("sw"):
		path = it.images.sw.texture
	return load(path) if path else null


# state machine of a placed object (with item + reference defines), cached
static func state_machine(obj: Dictionary) -> Dictionary:
	var gi := GameData.item_by_name(obj.itemName)
	if not gi.has("stateMachineValues"):
		return {}
	var key := "%s|%s" % [obj.itemName, obj.get("referenceItem")]
	if not _sm_cache.has(key):
		var ref := GameData.reference_item(obj)
		_sm_cache[key] = GameData.state_machine(gi.stateMachineValues["-stateMachineName"],
			gi.stateMachineValues.get("define", []),
			ref.get("referenceValues", {}).get("define") if ref.get("referenceValues") is Dictionary else null)
	return _sm_cache[key]


static func state_of(obj: Dictionary) -> Dictionary:
	var sm := state_machine(obj)
	if sm.is_empty():
		return {}
	var key := SimUtil.s(obj.get("state", 0))
	if obj.has("check_state") and obj.check_state.has(key):
		return obj.check_state[key]
	for st: Dictionary in SimUtil.simple_list(sm.state):
		if st["-stateName"] == key:
			return st
	return {}


# visual dict for IslandObjects.make_object: building image by state imageType, crop images from the seed
static func visual(obj: Dictionary, now: float) -> Dictionary:
	var it := item(obj.itemName)
	if it.is_empty():
		return {}
	var images: Dictionary = it.images
	var st := state_of(obj)
	var want: String = st.get("-imageType", "")
	var chosen: Dictionary = {}
	var ref_name := ""
	if obj.get("referenceItem"):
		var rd := GameData.item_by_code(str(obj.referenceItem).split(":")[0])
		ref_name = rd.get("-name", "")
	var ref_images: Dictionary = item(ref_name).get("images", {}) if ref_name != "" else {}
	if st.get("-className", "") == "Animation" and not ref_images.is_empty():   # growing crop
		var dur := SimStateMachine.parse_duration(str(st.get("-duration", "0")))
		var f := clampf((now - float(obj.get("lastUpdated", 0)) / 1000.0) / maxf(dur, 1.0), 0.0, 0.999)
		chosen = ref_images.get("Growing%d" % (int(f * 3) + 1), {})
	if chosen.is_empty() and want != "" and ref_images.has(want):
		chosen = ref_images[want]
	if chosen.is_empty() and want != "" and images.has(want):
		chosen = images[want]
	if chosen.is_empty():
		chosen = images.get("sw", images.values()[0] if not images.is_empty() else {})
	if chosen.is_empty():
		return {}
	return {"code": it.code, "size": it.size, "offset": chosen.offset, "texture": chosen.texture, "anims": chosen.anims}


static func contract_options(building: String) -> Array:
	var out := []
	for n: String in data.items:
		if data.items[n].get("reference_name") == building and _contract_listed(n):
			out.append(n)
	out.sort_custom(func(a, b):
		var la: int = data.items[a].level
		var lb: int = data.items[b].level
		return la < lb if la != lb else str(data.items[a].code) < str(data.items[b].code))
	return out


# the contract screen lists the regular buyable units only (no event / lightning-deal / dated / villain ones)
static func _contract_listed(n: String) -> bool:
	var gi := GameData.item_by_name(n)
	if gi.get("-buyable") != "true" or gi.get("-contractLocked") == "true" or gi.get("-hideFromStore") == "true":
		return false
	return not gi.has("requiredDate") and not n.begins_with("Villain") and gi.has("requiredLevel")
