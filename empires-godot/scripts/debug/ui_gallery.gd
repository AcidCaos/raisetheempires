class_name UiGallery
extends RefCounted

# fills a screen with sample content for visual checks:  Godot --path empires-godot -- --ui <id>


static func fill(scr: UiScreen) -> void:
	for name: String in scr.templates:
		var t: Dictionary = scr.templates[name]
		var inst: Array = t.get("instances", [])
		var bbox := _bbox(t.get("items", []))
		var placed := []
		if inst.size() > 1:
			for i: Dictionary in inst:
				placed.append(scr.instantiate(name, Vector2(i.pos[0], i.pos[1]), Vector2(i.scale[0], i.scale[1])))
		elif inst.is_empty() and scr.layout.get("id", "") == "crew":
			for k in 3:
				placed.append(scr.instantiate(name, Vector2(40 + k * (bbox.size.x + 20), 120) - bbox.position))
		elif inst.size() == 1 and scr.layout.get("id", "") == "quests" and name == "task":
			var o := Vector2(inst[0].pos[0], inst[0].pos[1])
			for k in 2:
				placed.append(scr.instantiate(name, o + Vector2(0, k * (bbox.size.y + 4))))
		elif inst.size() == 1 and not scr.layout.get("id", "").ends_with("contract"):
			placed.append(scr.instantiate(name, Vector2(inst[0].pos[0], inst[0].pos[1]), Vector2(inst[0].scale[0], inst[0].scale[1])))
		elif inst.size() == 1:   # symbol template at one anchor: 2x2 grid like the contract screens
			var o := Vector2(inst[0].pos[0], inst[0].pos[1])
			for k in 4:
				placed.append(scr.instantiate(name, o + Vector2((k % 2) * (bbox.size.x + 8), (k / 2) * (bbox.size.y + 8)) - bbox.position))
		for k in placed.size():
			_state(scr.layout.get("id", ""), placed[k], k)


static func _state(id: String, card: UiScreen, k: int) -> void:
	match id:
		"store":
			var names := ["Barracks", "Shipyard", "Hangar", "Army Research Lab", "Titan Research Center", "Barracks II", "Air Force Research Lab", "Hangar II"]
			card.set_text("itemCard_mc/itemName_tf", names[k % names.size()])
			card.show_path("itemCard_mc/buy_bt", false)
			card.show_path("itemCard_mc/green_bt", false)
			card.show_path("itemCard_mc/build_bt", k == 0)
			card.show_path("itemCard_mc/locked_mc", k != 0)
		"crew":
			card.set_text("itemName_tf", ["House Speaker", "Lord Chancellor", "Majority Leader"][k])
			card.show_path("finish_bt", false)
		"quests":
			if card.nodes.has("name_tf"):
				card.set_text("name_tf", ["Train Cadet Soldiers", "Build an additional Barracks"][k % 2])
				card.show_path("check_mc", false)
		"resource_contract":
			var crops := ["Corn", "Watermelon", "Pineapple", "Strawberry"]
			card.set_text("itemName_tf", crops[k])
			card.show_path("buy_bt", false)
			card.show_path("build_bt", k == 0)
			card.show_path("locked_mc", k != 0)
			card.show_path("detail_mc", k == 0)
			card.set_text("level_tf", "" if k == 0 else "Requires Level %d" % [4, 5, 7][k - 1])
		"units_contract":
			var names := ["Cadet Soldiers", "Cannon Artillery", "Vintage Tank", "Grunt Soldiers"]
			card.set_text("itemName_tf", names[k])
			card.show_path("emp_bt", false)
			card.show_path("unlock_bt", false)
			card.show_path("build_bt", k == 0)
			card.show_path("locked_mc", k != 0)
			card.show_path("detail_mc", k == 0)
			card.set_text("level_tf", "" if k == 0 else "Requires Level %d" % [3, 4, 14][k - 1])


static func _bbox(items: Array) -> Rect2:
	var r := Rect2()
	var first := true
	for it: Dictionary in items:
		if it.type in ["image", "button", "part"]:
			var b := Rect2(it.pos[0], it.pos[1], it.size[0], it.size[1])
			r = b if first else r.merge(b)
			first = false
	return r
