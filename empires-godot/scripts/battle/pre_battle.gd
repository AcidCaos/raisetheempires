class_name PreBattle
extends Node

# PreBattleUI (BattleSetupHudOverlay.swf) on the battlefield (video 18:32, 19:49-20:15): the battle scene shows
# the enemy fleet; with allies the AllySelect bar comes first ("Available Allies", "0/1 Ally" lineup, Next),
# then UnitSelect ("Available Units", Fight! / Back / Buy Units). Picked units stand on their formation spots,
# the next free spot shows the PlacementUnitCard diamond "Add Unit Below", a placed unit gets a red X.

var g: Game
var chapter: String
var island_idx: int
var island: Dictionary
var enemy: Array
var picked: Array = []
var allies_picked: Array = []
var _phase := "units"
var scene: BattleScene
var _ui: CanvasLayer
var _bar: UiScreen
var _lineup: UiScreen
var _slots: Array = []      # placement_slot UiScreens on the stage, one per maxUnits
var _placed: Array = []     # battle-scene unit dicts for picked units
var _cards: Dictionary = {} # code / uid -> card UiScreen
const PAGE := 4             # cards visible in the bar's grid window


func _init(game: Game, p_chapter: String, p_idx: int, p_island: Dictionary, p_enemy: Array) -> void:
	g = game
	chapter = p_chapter
	island_idx = p_idx
	island = p_island
	enemy = p_enemy


func _ready() -> void:
	scene = BattleScene.new(g, {"setup": true, "player_units": [], "enemy_units": enemy, "map": chapter,
		"params": {"map": chapter}, "target": "", "fleet": ""})
	g.get_parent().add_child(scene)
	_ui = CanvasLayer.new()
	_ui.layer = 23
	scene.add_child(_ui)
	get_viewport().size_changed.connect(_layout)
	if num_allies() > 0 and not g.sim.user().get("neighbors", []).is_empty():
		_show_allies()
	else:
		_show_units()
	g.tut("prebattle_open")


func max_units() -> int:
	return SimUtil.i(island.get("-maxUnits", "1"))


func num_allies() -> int:
	return SimUtil.i(island.get("-numAllies", "0"))


func available() -> Dictionary:
	var want: String = island.get("-playerType", "army")
	var out := {}
	var inv: Dictionary = g.sim.player().inventory.items
	for code: String in inv:
		if not GameData.has_code(code):
			continue
		var it := GameData.item_by_code(code)
		if it.get("unit") is Dictionary and it.get("-subtype") == want and SimUtil.i(inv[code]) > 0:
			out[code] = SimUtil.i(inv[code])
	for o: Dictionary in g.sim.world().objects:   # units placed on the island fight too
		var it := GameData.item_by_name(o.itemName)
		if it.get("unit") is Dictionary and it.get("-subtype") == want:
			out[it["-code"]] = out.get(it["-code"], 0) + 1
	return out


# ------------------------------------------------------------------ layout

func _k() -> float:
	return GameConfig.ui_scale(get_viewport().get_visible_rect().size)


# the bar sits on the stage bottom, centred like the combat bar (1:1 stage px ui)
func _place_bar() -> void:
	if _bar == null:
		return
	var vp := get_viewport().get_visible_rect().size
	var k := _k()
	var vr := _bar.visual_rect()
	_bar.scale = Vector2(k, k)
	_bar.position = Vector2((vp.x - vr.size.x * k) * 0.5, vp.y - vr.size.y * k) - vr.position * k


func _layout() -> void:
	_place_bar()
	if _lineup:
		var t := scene.stage.get_global_transform()
		var o: Array = _lineup.layout.get("origin", [0, 0])
		_lineup.scale = t.get_scale()
		# "0/1 Ally" centred on the stage at y 405 (video 19:49)
		var title: Control = _lineup.nodes.get("title_tf")
		var tc := (title.position + Vector2(title.size.x * 0.5, 0)) if title else Vector2(o[0], o[1])
		_lineup.position = t * Vector2(380, 405) - tc * t.get_scale()


func _open_bar(id: String) -> UiScreen:
	if _bar:
		_bar.queue_free()
	_cards.clear()
	_bar = UiScreen.new().build(UiScreen.load_layout(id))
	_bar.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_ui.add_child(_bar)
	_bar.action.connect(_on_action)
	_place_bar()
	return _bar


func _card_row(template: String, keys: Array) -> Array:
	var inst := _bar.instances(template)
	var t: Dictionary = _bar.templates.get(template, {})
	var bbox := UiGallery._bbox(t.get("items", []))
	var o := Vector2(inst[0].pos[0], inst[0].pos[1]) if not inst.is_empty() else Vector2(40, 40)
	var out := []
	for i in mini(keys.size(), PAGE):
		var c := _bar.instantiate(template, o + Vector2(i * (bbox.size.x + 4), 0) - bbox.position)
		c.set_meta("key", keys[i])
		_cards[keys[i]] = c
		out.append(c)
	return out


# ------------------------------------------------------------------ allies

func _show_allies() -> void:
	_phase = "allies"
	_open_bar("prebattle_allies")
	_bar.set_text("title_tf", "Available Allies")
	_bar.set_text("next_bt/generic_tf", "Next")
	_bar.set_text("grid_mc/inviteCard_mc/card_mc/buy_bt/generic_tf", "Add Allies")
	var allies: Array = (g.sim.user().get("neighbors", []) as Array).duplicate()
	allies.sort_custom(func(a, b): return int(a.get("uid", 0)) < int(b.get("uid", 0)))
	var uids := allies.map(func(a): return SimUtil.s(a.get("uid")))
	for c: UiScreen in _card_row("card", uids):
		var uid: String = c.get_meta("key")
		var fr: Dictionary = GameData.allies.get(uid, {}).get("friend", {})
		c.set_text("card_mc/playerCard_mc/name_tf", str(fr.get("first_name", "Ally")))
		var lvl := ""
		for a: Dictionary in allies:
			if SimUtil.s(a.get("uid")) == uid:
				lvl = str(a.get("level", ""))
		c.set_text("card_mc/playerCard_mc/level_tf", lvl)
		c.set_text("card_mc/playerCard_mc/add_bt/generic_tf", "Select")
		c.set_slot("card_mc/playerCard_mc/icon", GameUi.tex(Catalog.data.get("ally_portraits", {}).get(uid, "")))
		c.show_path("card_mc/selected_mc", uid in allies_picked)
	if _lineup == null:
		_lineup = UiScreen.new().build(UiScreen.load_layout("ally_lineup"))
		_lineup.mouse_filter = Control.MOUSE_FILTER_IGNORE
		# AS3 moves cards_mc to anchor<numAllies>: one slot sits centred under "0/1 Ally"
		for p: String in _lineup.nodes:
			if p.begins_with("cards_mc/"):
				_lineup.nodes[p].position.x += 220.0
		_ui.add_child(_lineup)
	_ui.move_child(_lineup, 0)
	_lineup.visible = true
	_refresh_allies()
	_layout()
	g.tut("ally_screen")


func _refresh_allies() -> void:
	_lineup.set_text("title_tf", "%d/%d Ally" % [allies_picked.size(), num_allies()])
	_lineup.set_text("cards_mc/slot0/fill_tf", "Available")
	_lineup.set_text("cards_mc/slot0/name_tf", "")
	# AllySlot: the picked ally's portrait covers the empty silhouette (video 19:57)
	var slot: Variant = _lineup.nodes.get("cards_mc/slot0")
	if slot is Control:
		var pic: TextureRect = (slot as Control).get_node_or_null("AllyPic")
		if pic == null:
			pic = TextureRect.new()
			pic.name = "AllyPic"
			pic.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
			pic.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
			pic.mouse_filter = Control.MOUSE_FILTER_IGNORE
			var w: float = minf((slot as Control).size.x, 50.0)
			pic.size = Vector2(w, w)
			pic.position = Vector2(((slot as Control).size.x - w) * 0.5, 0)
			(slot as Control).add_child(pic)
		pic.texture = GameUi.tex(Catalog.data.get("ally_portraits", {}).get(allies_picked[0], "")) if not allies_picked.is_empty() else null
	for uid: String in _cards:
		(_cards[uid] as UiScreen).show_path("card_mc/selected_mc", uid in allies_picked)
	var nb: TextureButton = _bar.button("next_bt") if _bar else null
	if nb:
		UiScreen.set_gray(nb, allies_picked.is_empty())


func pick_ally(uid: String) -> void:
	if uid in allies_picked:
		allies_picked.erase(uid)
	elif allies_picked.size() < num_allies():
		allies_picked.append(uid)
		g.tut("ally_add", uid)
	_refresh_allies()


# ------------------------------------------------------------------ units

func _show_units() -> void:
	_phase = "units"
	if _lineup:
		_lineup.visible = false
	_open_bar("prebattle_units")
	_bar.set_text("title_tf", "Available Units")
	_bar.set_text("fight_bt/generic_tf", "Fight!")
	_bar.set_text("fight_bt/button_mc/glow_mc/generic_tf", "")
	_bar.set_text("back_bt/generic_tf", "Back")
	_bar.set_text("buy_bt/generic_tf", "Buy Units")
	var av := available()
	var classes: Dictionary = Catalog.data.get("unit_classes", {})
	for c: UiScreen in _card_row("card", av.keys()):
		var code: String = c.get_meta("key")
		var it := GameData.item_by_code(code)
		var name: String = it.get("-name", code)
		c.set_text("card_mc/unitCard_mc/itemName_tf", Catalog.item_name(name))
		c.set_text("card_mc/add_bt/generic_tf", "Add")
		c.set_slot("card_mc/unitCard_mc/icon", Catalog.icon(name))
		c.set_slot("card_mc/unitCard_mc/class_icon", GameUi.tex(classes.get(it.get("-unitClass", ""), {}).get("icon", "")))
		c.set_text("card_mc/unitCard_mc/strengthValue_tf", str(Catalog.item(name).get("strength", "")))
	if _slots.is_empty():
		for i in max_units():
			var sl := UiScreen.new().build(UiScreen.load_layout("placement_slot"))
			var o: Array = sl.layout.get("origin", [0, 0])
			sl.position = scene.formation_point("ally", i, max_units()) - Vector2(o[0], o[1])
			sl.z_index = 5
			sl.mouse_filter = Control.MOUSE_FILTER_IGNORE
			sl.set_meta("i", i)
			sl.action.connect(func(a, _s):
				if a == "remove":
					remove_unit(i))
			scene.stage.add_child(sl)
			_slots.append(sl)
	_refresh_units()


func _refresh_units() -> void:
	var av := available()
	for code: String in _cards:
		var c: UiScreen = _cards[code]
		c.set_text("card_mc/unitCard_mc/unitNum_tf", str(av.get(code, 0) - picked.count(code)))
	var next_free := picked.size()
	for i in _slots.size():
		var sl: UiScreen = _slots[i]
		var filled := i < picked.size()
		sl.show_path("grid_mc", not filled)
		sl.show_path("card_mc", filled)
		sl.set_text("grid_mc/SelectUnitInd/generic_tf", "Add Unit Below" if i == next_free else "")
		sl.modulate.a = 1.0 if (filled or i == next_free) else 0.45
	var fb: TextureButton = _bar.button("fight_bt")
	if fb:   # grey until a unit stands on the field (video 20:05 / 20:13)
		UiScreen.set_gray(fb, picked.is_empty())


func add_unit(code: String) -> void:
	var av := available()
	if picked.size() >= max_units() or av.get(code, 0) - picked.count(code) <= 0:
		return
	var i := picked.size()
	picked.append(code)
	_placed.append(scene.add_unit("ally", code, scene.formation_point("ally", i, max_units())))
	Sfx.play("buttonClick")
	g.tut("prebattle_unit_add", code)
	_refresh_units()


func remove_unit(i: int) -> void:
	if i >= picked.size():
		return
	picked.remove_at(i)
	for u: Dictionary in _placed:
		scene.remove_unit("ally", u)
	_placed.clear()
	for k in picked.size():   # restack the rest on the formation spots
		_placed.append(scene.add_unit("ally", picked[k], scene.formation_point("ally", k, max_units())))
	_refresh_units()


# ------------------------------------------------------------------ actions

func _on_action(a: String, src: UiScreen) -> void:
	match a:
		"add":
			add_unit(src.get_meta("key"))
		"select":
			pick_ally(src.get_meta("key"))
		"next":
			_next()
		"fight":
			_next()
		"back", "close":
			_back()
		"buy":
			Feedback.toast(g.dialogs, "Train units at your Barracks", 0)


# card position for the tutorial arrow (unit code or ally uid)
func card_screen_pos(key: String) -> Variant:
	var c: Variant = _cards.get(key)
	if c is UiScreen:
		return (c as UiScreen).get_global_transform() * Vector2(45, 4)
	return null


func _back() -> void:
	if _phase == "units" and num_allies() > 0 and not g.sim.user().get("neighbors", []).is_empty():
		_show_allies()
		return
	_close(false)


func _next() -> void:
	if _phase == "allies":
		if allies_picked.is_empty():
			return
		g.tut("ally_next")
		_show_units()
		return
	if picked.is_empty():
		return
	g.tut("prebattle_fight")
	var units := picked.duplicate()
	var allies := allies_picked.duplicate()
	_close(true)
	g.start_campaign_battle(chapter, units, allies)


func _close(fight: bool) -> void:
	if is_instance_valid(scene):
		if not fight:
			scene._hud_over(false)
		scene.queue_free()
	queue_free()
