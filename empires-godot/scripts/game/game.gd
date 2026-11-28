class_name Game
extends Node

# M4 playable home island: the offline sim (scripts/sim) drives the world view and the M3 screens.
# Every gameplay action goes through backend.call_service() with the original AMF service names.

signal state_changed

const TAP_MAX_MOVE := 14.0
const TAP_MAX_MS := 450
const SAVE_DELAY := 1.0

var cfg: Dictionary
var sim: Sim
var backend: Backend
var terrain: IslandTerrain
var roads: RoadLayer
var world: WorldView
var camera: CameraController
var hud: Hud
var dialogs: Dialogs
var ui: GameUi
var placement: Placement
var quest_bar: QuestBar
var music: MusicPlayer
var battle: BattleScene
var visit: Visit
var tutorial: Tutorial

var _in_progress: Dictionary = {}   # object id -> true while its client duration runs
var markers: Dictionary = {}     # quest name -> Node2D enemy marker (pve invasion)
var _touch_start := {}
var _save_timer := 0.0
var _hud_timer := 0.0
var _busy := false


func setup(p_cfg: Dictionary, p_terrain: IslandTerrain, p_camera: CameraController, p_hud: Hud, p_dialogs: Dialogs) -> void:
	cfg = p_cfg
	terrain = p_terrain
	camera = p_camera
	hud = p_hud
	dialogs = p_dialogs
	Catalog.ensure_loaded()
	sim = Sim.new(SaveSystem.load_session())
	backend = Backend.new(sim)
	var first_run := not sim.session.has("user_object")
	backend.call_service("UserService.initUser")
	if first_run:
		_save_now()

	_apply_expansions()
	roads = RoadLayer.new()
	roads.name = "Roads"
	add_child(roads)
	world = WorldView.new()
	world.name = "World"
	add_child(world)
	rebuild_world()

	ui = GameUi.new(self)
	visit = Visit.new(self)
	_build_friend_slots()
	placement = Placement.new(self)
	add_child(placement)
	quest_bar = QuestBar.new(self)
	add_child(quest_bar)
	hud.action.connect(_on_hud_action)
	if hud.panels.has("newtask"):
		hud.panels.newtask.visible = false
	refresh_hud()
	quest_bar.refresh()
	check_pve()
	var args := OS.get_cmdline_user_args()
	if not "--smoke" in args and not "--no-tutorial" in args:
		tutorial = Tutorial.new(self)
		get_parent().add_child.call_deferred(tutorial)
		_start_tutorial.call_deferred(first_run)


func _start_tutorial(first_run: bool) -> void:
	await get_tree().process_frame
	tutorial.start_or_resume()
	if first_run and tutorial.active:
		ui.open_episode("Episode01")


func tut(ev: String, arg: Variant = null) -> void:
	if tutorial and is_instance_valid(tutorial):
		tutorial.event(ev, arg)


func focus_marker() -> void:
	for qn: String in markers:
		camera.position = markers[qn].position
		return


# screen point for the tutorial arrow: battle unit, open dialog card, pve marker, world object
func target_screen_pos(code: String) -> Variant:
	if battle and is_instance_valid(battle):   # TutorialManager points at the unit's health bar
		for side in ["ally", "enemy"]:
			for u: Dictionary in battle.units[side]:
				if u.code == code and not u.dead:
					var hb: UiScreen = u.bar
					return battle.stage.get_global_transform() * (hb.position + Vector2(hb.size.x * 0.6, 4))
	if strategic and is_instance_valid(strategic):   # pre-battle bar cards (units / allies)
		for c in strategic.get_children():
			if c is PreBattle:
				var at: Variant = (c as PreBattle).card_screen_pos(code)
				if at != null:
					return at
	if not dialogs.stack.is_empty():   # a modal covers the world: point inside it or nowhere
		for c in dialogs.stack[-1].screen.get_children():
			if c is UiScreen and c.has_meta("item") and Catalog.item(c.get_meta("item")).get("code") == code:
				return c.get_global_transform() * Vector2(80, 20)
		return null
	if code.begins_with("PU"):   # UI_PVP_PORTRAIT: arrow on the invader portrait
		for qn: String in markers:
			var pk: Variant = markers[qn].get_meta("pick", null)
			if pk is InvaderPick:
				return (pk as InvaderPick).portrait_screen_top()
			return world.get_canvas_transform() * (markers[qn].position as Vector2)
	for o: Dictionary in sim.world().objects:
		if GameData.item_by_name(o.itemName).get("-code") == code:
			var n := world.node_of(o.id)
			if n:
				return world.get_canvas_transform() * (n.position - Vector2(0, 140))
	return null


# ------------------------------------------------------------------ world

func now() -> float:
	return sim.now()


func _apply_expansions() -> void:
	# save bitmask indexes a (world sizeX / 8)-wide grid (25 for the 200-cell world); terrain uses 14 per row
	var lit := []
	var data: Array = sim.player().expansions.data
	var save_row := int(sim.world().get("sizeX", 200)) / 8
	var row := int(cfg.farm_size) / int(cfg.expansion_cell_numtiles)
	for i in data.size():
		for b in 32:
			if int(data[i]) & (1 << b):
				var idx := i * 32 + b
				var x := idx % save_row
				var y := idx / save_row
				if x < row and y < row:
					lit.append(y * row + x)
	var c := cfg.duplicate()
	c.starting_expansions = lit
	for ch in terrain.get_children():
		ch.queue_free()
	terrain.build(c)


func rebuild_world() -> void:
	var island := {"roads": road_cells(sim.world().get("roadData", [])),
		"road_tiles": GameConfig.island().get("road_tiles", {})}
	for ch in roads.get_children():
		ch.queue_free()
	roads.build(island, terrain)
	world.build_world(sim.world().objects, terrain, now())


static func road_cells(road_data: Array) -> Array:
	var cells := {}
	for seg: Variant in road_data:
		var ab := str(seg).split("|")
		if ab.size() < 2:
			continue
		var a := ab[0].split(",")
		var b := ab[1].split(",")
		for x in range(mini(int(a[0]), int(b[0])), maxi(int(a[0]), int(b[0])) + 1):
			for y in range(mini(int(a[1]), int(b[1])), maxi(int(a[1]), int(b[1])) + 1):
				cells[Vector2i(x, y)] = true
	return cells.keys().map(func(v): return [v.x, v.y])


# ------------------------------------------------------------------ input

func _unhandled_input(event: InputEvent) -> void:
	if event is InputEventScreenTouch:
		if event.pressed:
			_touch_start[event.index] = [event.position, Time.get_ticks_msec(), _touch_start.size() == 0]
		elif _touch_start.has(event.index):
			var st: Array = _touch_start[event.index]
			_touch_start.erase(event.index)
			if st[2] and _touch_start.is_empty() and event.position.distance_to(st[0]) < TAP_MAX_MOVE \
					and Time.get_ticks_msec() - st[1] < TAP_MAX_MS:
				_on_tap(screen_to_world(event.position))
	elif event is InputEventScreenDrag and _touch_start.has(event.index):
		var st: Array = _touch_start[event.index]
		if event.position.distance_to(st[0]) >= TAP_MAX_MOVE:
			st[2] = false


func screen_to_world(p: Vector2) -> Vector2:
	return world.get_canvas_transform().affine_inverse() * p


func _on_tap(world_pos: Vector2) -> void:
	if placement.active:
		placement.tap(world_pos)
		return
	if not dialogs.stack.is_empty() or _busy:
		return
	for qn: String in markers:   # a tap off an open invader card slides it back (PortraitSlidePick.hide)
		var pk: Variant = markers[qn].get_meta("pick", null)
		if pk is InvaderPick and (pk as InvaderPick).open:
			(pk as InvaderPick).slide(false)
			return
	var id: Variant = world.pick(world_pos)
	if id != null:
		if visit.active():
			for o: Dictionary in GameData.allies.get(visit.uid, {}).get("objects", []):
				if SimUtil.s(o.id) == SimUtil.s(id):
					visit.tap(o)
					return
			return
		tap_object(sim.lookup_object(id))


func tap_object(obj: Dictionary) -> void:
	var cell := WorldView.cell_of(obj)
	if not terrain.is_lit_cell(cell.x, cell.y):   # dark (unexpanded) land: nothing there can be used or cleared
		return
	tut("selected", GameData.item_by_name(obj.itemName).get("-code"))
	var st := Catalog.state_of(obj)
	if st.is_empty():
		backend.call_service("WorldService.select", [{"itemCode": GameData.item_by_name(obj.itemName).get("-code")}])
		return
	var cls: String = st.get("-className", "")
	if st.has("-autoNext") and st["-autoNext"] != st["-stateName"]:
		var dur := SimStateMachine.parse_duration(str(st.get("-duration", "0")))
		if dur > 0 and float(obj.get("lastUpdated", 0)) / 1000.0 + dur > now():
			if cls in ["AutoDialog", "Animation", "SimpleAuto"]:
				ui.open_speed_up(obj, st, dur)
			return
	match cls:
		"Dormant", "FadeOut", "PropFadeOut", "Finished":
			return
		"CrewDialog":
			ui.open_crew(obj)
			return
		"Dialog":
			var options := Catalog.contract_options(obj.itemName)
			if not options.is_empty():
				ui.open_contract(obj, options)
				return
	if not has_energy_for(obj, st):
		Feedback.toast(dialogs, "Out of Energy!", 0)
		return
	with_progress(obj, st, func(): act("setState", obj))


# client-side duration of the next state (ProgressBarComponent): bar + label over the object, then commit
func with_progress(obj: Dictionary, st: Dictionary, commit: Callable, extra_state: Variant = null) -> void:
	var sm := Catalog.state_machine(obj)
	var nxt: Variant = extra_state if extra_state != null else st.get("-clickNext")
	var ns := {}
	for e: Dictionary in SimUtil.simple_list(sm.get("state", [])):
		if e["-stateName"] == str(nxt):
			ns = e
	var secs := SimStateMachine.parse_duration(str(ns.get("-clientDuration", "0")))
	var id := SimUtil.s(obj.get("id"))
	if not _in_progress.has(id):
		Sfx.play(st.get("-soundEventOnClick", ""))
		Sfx.play(ns.get("-soundEventOnEnter", ""))
	if secs <= 0.0 or _in_progress.has(id):
		if not _in_progress.has(id):
			commit.call()
		return
	_in_progress[id] = true
	var msg: String = Catalog.t(str(ns.get("-actionMessage", st.get("-actionMessage", ""))), "")
	var bar := ProgressBarFx.new(msg if msg != "" else str(ns.get("-label", "")).capitalize(), secs, 1.0 / camera.zoom.x)
	bar.position = _float_anchor(obj) + Vector2(0, 40)
	world.add_child(bar)
	bar.finished.connect(func():
		_in_progress.erase(id)
		commit.call())


# the click and the zero-duration autos after it; any negative -energy needs at least 1 energy
func has_energy_for(obj: Dictionary, st: Dictionary) -> bool:
	var sm := Catalog.state_machine(obj)
	var nxt: Variant = st.get("-clickNext")
	var guard := 0
	while nxt != null and guard < 6:
		guard += 1
		var ns := {}
		for e: Dictionary in SimUtil.simple_list(sm.state):
			if e["-stateName"] == str(nxt):
				ns = e
		if SimUtil.i(ns.get("-energy", 0)) < 0:
			return predicted_energy() >= 1
		if SimStateMachine.parse_duration(str(ns.get("-duration", "1"))) > 0:
			break
		nxt = ns.get("-autoNext")
	return true


# ------------------------------------------------------------------ backend calls

func snapshot() -> Dictionary:
	var p := sim.player()
	var r: Dictionary = sim.world().resources
	return {"xp": p.xp, "energy": p.energy, "cash": p.cash, "coins": r.coins, "wood": r.wood, "oil": r.oil,
		"level": p.level, "done": sim.quests.session_quests().filter(func(q): return q.complete).map(func(q): return q.name),
		"open": sim.quests.session_quests().filter(func(q): return not q.complete).map(func(q): return q.name)}


func call_service(name: String, params: Array = [], at: Variant = null) -> Dictionary:
	var before := snapshot()
	var resp := backend.call_service(name, params)
	after_change(before, at)
	return resp


func act(step: String, obj: Dictionary, extra := {}) -> Dictionary:
	var params := [step, {"id": obj.get("id", 0), "position": obj.position, "itemName": obj.itemName}, [extra]]
	var anchor := _float_anchor(obj)
	var resp := call_service("WorldService.performAction", params, anchor)
	var id: Variant = resp.get("data", {}).get("id", obj.get("id")) if resp.get("data") is Dictionary else obj.get("id")
	var o := sim.lookup_object(id) if sim.world().objects.any(func(e): return SimUtil.s(e.id) == SimUtil.s(id)) else {}
	if o.is_empty():
		world.remove(id)
	else:
		var st := Catalog.state_of(o)
		if st.get("-className", "") in ["PropFadeOut", "FadeOut", "Dormant"]:
			world.fade_remove(id, 1.0)
			call_service("WorldService.performAction", ["clear", {"id": id, "position": o.position, "itemName": o.itemName}, [{}]])
		else:
			world.refresh(o, now())
			Sfx.play(st.get("-soundEventOnEnter", ""))   # e.g. HouseIdleClick when a house finishes
			var sm := Catalog.state_machine(o)
			var code: String = GameData.item_by_name(o.itemName).get("-code", "")
			if step == "place":
				tut("placed", code)
			elif not sm.is_empty() and SimUtil.s(o.get("state")) == str(sm.get("-builtState", "")):
				tut("built", code)
				tut("placed", code)   # waitForObjectPlaced (tut_step_placeBarracksServer): the building is finished
	return resp


func _float_anchor(obj: Dictionary) -> Vector2:
	var n := world.node_of(obj.get("id", -1))
	if n:
		return n.position - Vector2(0, 90)
	var c := WorldView.cell_of(obj)
	return Iso.cell_to_screen(c.x, c.y)


func after_change(before: Dictionary, at: Variant) -> void:
	var a := snapshot()
	if at is Vector2:
		# costs float up as text; gains drop as loot pickups that collect themselves (RewardPickup)
		var k := 0
		var n := 0
		for key: String in ["energy", "xp", "coins", "wood", "oil", "cash"]:
			var d: int = int(a[key]) - int(before[key])
			if d < 0:
				Feedback.float_text(world, at + Vector2(0, -k * 28 / camera.zoom.x), "%+d %s" % [d, key.capitalize() if key != "xp" else "XP"],
					key, int(24 / camera.zoom.x))
				k += 1
			elif d > 0 and key != "energy" or (key == "energy" and d > 0 and int(a.level) == int(before.level)):
				Doobers.spawn(world, at + Vector2(0, -30), key, d, Doobers.hud_target(hud, key), n * 0.12)
				n += 1
	if int(a.level) > int(before.level):
		Sfx.play("levelUp")
		ui.queue_level_up(int(a.level))
	for qn: String in a.done:
		if not qn in before.done:
			Sfx.play("QuestComplete")
			ui.queue_quest_complete(qn)
			tut("quest_complete", qn)
			if qn == "Q6011" and tutorial and tutorial.active:
				ui.open_name_nation()
	for qn: String in a.open:
		if not qn in before.open and not qn in a.done:
			if tutorial:
				tutorial.on_quest_start(qn)
			var qd: Variant = GameData.quest(qn)
			if qd is Dictionary and qd.has("_popup_delay") and dialogs.stack.is_empty() and not "--smoke" in OS.get_cmdline_user_args():
				ui.open_quest(qn)
	refresh_hud()
	quest_bar.refresh()
	check_pve()
	_save_timer = SAVE_DELAY
	state_changed.emit()


# ------------------------------------------------------------------ pve invasions (M4 bridge, real battle scene in M5)

func check_pve() -> void:
	for q: Dictionary in sim.quests.session_quests():
		if q.complete or markers.has(q.name):
			continue
		for t: Dictionary in SimQuests.get_tasks(GameData.quest(q.name)):
			if t["_action"] == "fight" and t.get("_spawnLocation"):
				var r := backend.call_service("WorldService.spawnFleet", [{"code": q.name, "fleet": "fleet1_%d" % SimServices.OFFLINE_UID}])
				var pve: Variant = r.metadata.get("newPVE")
				var pos := str(pve.pos if pve is Dictionary else t["_spawnLocation"]).split(",")
				_add_marker(q.name, Vector2i(int(pos[0]), int(pos[1])), str(pve.get("villain", t.get("_pveVillain", ""))) if pve is Dictionary else str(t.get("_pveVillain", "")))
				tut("pve_marker")
				break
	for qn: String in markers.keys():
		var still := sim.quests.session_quests().any(func(q): return q.name == qn and not q.complete)
		if not still:
			markers[qn].queue_free()
			markers.erase(qn)


# PVPOccupationMarkerHomeComponent: the invasion area (IsoOutlineRect, PVPInvasionAreaSize cells, red 0.25)
# and the invader portrait pick (Pvp_PicksAndMisc invaderPick_menu_mc) on the spawn cell
func _add_marker(qn: String, cell: Vector2i, villain := "") -> void:
	var m := Node2D.new()
	m.position = Iso.cell_to_screen(cell.x + 1, cell.y + 1)
	m.set_meta("villain", villain if villain != "" else "v18")
	var area := Polygon2D.new()
	var n := int(GameData.settings.get("gamesettings", {}).get("-PVPInvasionAreaSize", "5"))
	var root := cell + Vector2i(1, 1)   # video 1:32: the portrait tip sits on the area's top corner
	var pts := PackedVector2Array()
	for p in Iso.footprint(n, n):
		pts.append(p + Iso.cell_to_screen(root.x, root.y) - m.position)
	area.polygon = pts
	area.color = Color(1, 0, 0, 0.25)
	area.position = m.position   # IsoOutlineRect lives in the iso view's background container: under every object
	roads.add_child(area)
	m.tree_exiting.connect(area.queue_free)
	world.add_child(m)
	var pick := InvaderPick.new(self, qn, m.get_meta("villain"))
	m.add_child(pick)
	m.set_meta("pick", pick)
	markers[qn] = m


# quest invasion (Q6016 ...): player fleet = the fight task's fleet, enemy = the task's baddie fleet item
func start_quest_battle(qn: String, auto := false) -> void:
	if battle and is_instance_valid(battle):
		return
	var player := "fleet0_%d" % SimServices.OFFLINE_UID
	var mine := []
	var enemy := []
	for t: Dictionary in SimQuests.get_tasks(GameData.quest(qn)):
		if t["_action"] != "fight":
			continue
		if t.get("fleet") is Dictionary:
			for k: String in t.fleet:
				for n in SimUtil.i(t.fleet[k]):
					mine.append(k.substr(1))
		var bf := GameData.item_by_code(t.get("_item", "")) if GameData.has_code(t.get("_item", "")) else {}
		for b: Dictionary in SimUtil.simple_list(bf.get("baddie")):
			enemy.append(b["-item"])
	backend.call_service("WorldService.addFleet", [{"name": player, "units": mine.map(func(c): return c + ",,,,"),
		"type": "army", "uid": str(SimServices.OFFLINE_UID), "status": 0}])
	var before := snapshot()
	var villain: String = markers[qn].get_meta("villain", "v18") if markers.has(qn) else "v18"
	battle = BattleScene.new(self, {"target": qn, "fleet": player, "player_units": mine, "enemy_units": enemy,
		"enemy_name": Catalog.villain_name(villain), "villain": villain, "auto": auto})
	get_parent().add_child(battle)
	battle.ended.connect(func(won: bool):
		print("[battle] %s %s" % [qn, "won" if won else "lost"])
		after_change(before, markers[qn].position if markers.has(qn) else camera.position)
		if won:   # episode popup waits under the Victory popup (shown once Victory is closed)
			for t: Dictionary in SimQuests.get_tasks(GameData.quest(qn)):
				if t.get("_showEpisodeDialog"):
					ui.open_episode(t["_showEpisodeDialog"])
		_result_dialog(won, before)
		tut("combat_exit"))


var strategic: StrategicMap


func open_strategic_map() -> void:
	if strategic and is_instance_valid(strategic):
		return
	strategic = StrategicMap.new(self)
	get_parent().add_child(strategic)
	tut("strat_map_open")
	tut("strat_map_loaded")


# campaign island: beginNextCampaign stores the enemy fleet as the next odd fleetN; the player fleet is
# the one before it (battle_engine naming), which also lets the ally strike (A0A) find its target fleet
func start_campaign_battle(chapter: String, units: Array, allies: Array, auto := false) -> void:
	if battle and is_instance_valid(battle):
		return
	var enemy_name := sim.battle.get_new_enemy_fleet_name()
	var player := SimBattle.prev_fleet_name(enemy_name)
	backend.call_service("WorldService.beginNextCampaign", [{"map": chapter}])
	var enemy := StrategicMap._fleet_units(sim.session.fleets.get(enemy_name))
	backend.call_service("WorldService.addFleet", [{"name": player, "units": units.map(func(c): return c + ",,,,"),
		"type": "army", "uid": str(SimServices.OFFLINE_UID), "status": 0, "allies": allies}])
	var vcode: String = GameData.item_by_code(chapter).get("-villain", "")
	var before := snapshot()
	battle = BattleScene.new(self, {"target": enemy_name, "fleet": player, "player_units": units, "enemy_units": enemy,
		"map": chapter, "params": {"map": chapter}, "allies": allies, "auto": auto,
		"enemy_name": Catalog.villain_name(vcode)})
	get_parent().add_child(battle)
	battle.ended.connect(func(won: bool):
		print("[battle] %s %s" % [chapter, "won" if won else "lost"])
		tut("combat_exit")
		after_change(before, camera.position)
		if strategic and is_instance_valid(strategic):
			strategic.refresh()
		_result_dialog(won, before))


# NPC allies in the friend bar slots (FriendSlot art from the HUD) with their portraits; tap to visit
func _build_friend_slots() -> void:
	var panel: Control = hud.panels.get("friends")
	if panel == null:
		return
	# FriendBar on the fullscreen stage (video 5:00): the panel is 995 px, only its slot section stretches
	# (left bump 0-130 and the raised tools housing 530-760 keep their size); 9 slots, arrows moved with them
	const EXTRA := 235.0
	for ch in panel.get_children():
		if ch is TextureRect and ch.texture and ch.texture.resource_path.ends_with("friends_bg.png"):
			var np := NinePatchRect.new()
			np.texture = ch.texture
			var k: float = ch.size.x / ch.texture.get_width()   # layout px per texture px
			np.patch_margin_left = int(130.0 / k)
			np.patch_margin_right = int(230.0 / k)
			np.scale = Vector2(k, k)
			np.size = Vector2((ch.size.x + EXTRA) / k, ch.texture.get_height())
			np.position = ch.position
			np.mouse_filter = Control.MOUSE_FILTER_IGNORE
			panel.add_child(np)
			panel.move_child(np, ch.get_index())
			ch.queue_free()
		elif ch is TextureButton and ch.texture_normal:
			var path: String = ch.texture_normal.resource_path
			if "arrowSingleRt" in path or "arrowRt_bt" in path:
				ch.position.x = 717.0
			elif "arrowSingleLt" in path or "arrowLt_bt" in path:
				ch.position.x = 37.0
	for ch in panel.get_children():   # title / population draw over the friend cards
		if ch is Label:
			panel.move_child(ch, -1)
	var slots := []
	for ch in panel.get_children():
		if ch is TextureRect and ch.texture and "repeat" in ch.texture.resource_path:
			slots.append(ch)
	var allies: Array = (sim.user().get("neighbors", []) as Array).duplicate()
	allies.sort_custom(func(a, b): return int(a.get("uid", 0)) < int(b.get("uid", 0)))
	for i in mini(slots.size(), allies.size()):
		var slot: TextureRect = slots[i]
		var uid := SimUtil.s(allies[i].get("uid"))
		var b := TextureButton.new()
		b.texture_normal = GameUi.tex(Catalog.data.get("ally_portraits", {}).get(uid))
		b.ignore_texture_size = true
		b.stretch_mode = TextureButton.STRETCH_KEEP_ASPECT_CENTERED
		b.position = slot.position + Vector2(slot.size.x * 0.12, slot.size.y * 0.18)
		b.size = slot.size * Vector2(0.76, 0.5)
		b.pressed.connect(func():
			Sfx.play("buttonClick")
			if not visit.active() and dialogs.stack.is_empty():
				tut("visit_click", uid)
				visit.start(uid))
		panel.add_child(b)
		var l := Label.new()
		l.text = str(GameData.allies.get(uid, {}).get("friend", {}).get("first_name", "Ally"))
		l.add_theme_font_size_override("font_size", 11)
		l.add_theme_color_override("font_color", Color("#3a2200"))
		l.position = slot.position + Vector2(2, 2)
		l.size = Vector2(slot.size.x - 4, 14)
		l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
		l.clip_text = true
		panel.add_child(l)


func _result_dialog(won: bool, before: Dictionary = {}) -> void:
	var scr := dialogs.open("victory")
	if scr:
		scr.set_text("title_tf", "Victory!" if won else "Defeat")
		scr.set_text("generic_tf", "The invaders have been driven off!" if won else "Our forces were beaten back. Try again!")
		scr.set_text("orangeButton_01/generic_tf", "Okay")
		_fill_gains(scr, before)
		scr.action.connect(func(a, _s):
			if a == "share":
				dialogs.close(scr))


# reward cards for what the battle paid out (xp / coins / wood / oil), laid out like rewards_odd in the art
func _fill_gains(scr: UiScreen, before: Dictionary) -> void:
	var now_s := snapshot()
	var gains := []
	for k: String in ["xp", "coins", "wood", "oil", "cash"]:
		var d := int(now_s.get(k, 0)) - int(before.get(k, now_s.get(k, 0)))
		if d > 0:
			gains.append([k, d])
	scr.set_text("title01_tf", "Reward:" if not gains.is_empty() else "")
	var inst := scr.instances("reward")
	if inst.is_empty():
		return
	var w := 120.0   # card = 60px icon + 110px label (the template's frame image is empty)
	var x0: float = inst[0].pos[0] - (gains.size() - 1) * w * 0.5
	for i in gains.size():
		var c := scr.instantiate("reward", Vector2(x0 + i * w, inst[0].pos[1]))
		c.set_slot("icon", ui.res_icon(gains[i][0]))
		c.set_text("value_tf", "+%d %s" % [gains[i][1], "XP" if gains[i][0] == "xp" else str(gains[i][0]).capitalize()])


func auto_battle(qn: String) -> void:
	_busy = true
	var player := "fleet0_%d" % SimServices.OFFLINE_UID
	var units := []
	for t: Dictionary in SimQuests.get_tasks(GameData.quest(qn)):
		if t["_action"] == "fight" and t.get("fleet") is Dictionary:
			for k: String in t.fleet:
				for n in SimUtil.i(t.fleet[k]):
					units.append(k.substr(1) + ",,,,")
	backend.call_service("WorldService.addFleet", [{"name": player, "units": units, "type": "army", "uid": str(SimServices.OFFLINE_UID), "status": 0}])
	var before := snapshot()
	var won := false
	for turn in 60:
		var params := {"target": qn, "fleet": player}
		if turn % 2 == 0:
			params.id = [0, 0]
		backend.call_service("WorldService.resolveBattle", [params])
		if sim.session.get("battle") == null:
			won = sim.session.get("last_battle") != null and SimBattle._sum(sim.session.last_battle[1]) == 0
			break
	backend.call_service("WorldService.exitBattle")
	_busy = false
	var anchor: Vector2 = markers[qn].position if markers.has(qn) else camera.position
	after_change(before, anchor)
	_result_dialog(won, before)


# ------------------------------------------------------------------ hud / save

func predicted_energy() -> int:
	var p := sim.player()
	var gain := floori((now() - float(p.lastEnergyCheck)) / 300.0)
	return mini(int(p.energy) + gain, maxi(int(p.energy), int(p.energyMax)))


func refresh_hud() -> void:
	var p := sim.player()
	var r: Dictionary = sim.world().resources
	hud.set_label("coins/label_tf", str(int(r.coins)))
	hud.set_label("cash/label_tf", str(int(p.cash)))
	hud.set_label("energy/label_tf", str(predicted_energy()))
	var full := predicted_energy() >= int(p.energyMax)
	var secs := int(300 - fposmod(now() - float(p.lastEnergyCheck), 300.0))
	hud.set_label("energy/more_tf", "" if full else "More in %02d:%02d" % [secs / 60, secs % 60])
	hud.set_label("xp/level_tf", str(int(p.level)))
	hud.set_label("xp/label_tf", str(int(p.xp)))
	hud.set_label("friends/title_mc", str(sim.user().userInfo.get("worldName", "Rising Empire")))
	_update_tab_width()
	hud.set_label("friends/population_tf", "Population: %d/%d" % [sim.lookup_yield(), _population_cap()])


# UsersBarUIItem.updateTabWidth: mcap width = clamp(title textWidth + 35, 160, 450), rcap follows it
func _update_tab_width() -> void:
	var panel: Control = hud.panels.get("friends")
	var title: Label = hud.labels.get("friends/title_mc")
	if panel == null or title == null:
		return
	var ls := title.label_settings
	var tw := (ls.font if ls and ls.font else ThemeDB.fallback_font).get_string_size(title.text, HORIZONTAL_ALIGNMENT_LEFT, -1, ls.font_size if ls else 16).x
	var w := clampf(tw + 35.0, 160.0, 450.0)
	var mcap: Control = null
	var rcap: Control = null
	for c in panel.get_children():
		if c is TextureRect and c.texture:
			if c.texture.resource_path.ends_with("dtab_mc_mcap_mc.png"):
				mcap = c
			elif c.texture.resource_path.ends_with("dtab_mc_rcap_mc.png"):
				rcap = c
	if mcap and rcap:
		mcap.size.x = w
		rcap.position.x = mcap.position.x + w


func _population_cap() -> int:
	var cap := 0
	for o: Dictionary in sim.world().objects:
		var it := GameData.item_by_name(o.itemName)
		var y: Variant = it.get("yield")
		if y is Dictionary and y.has("-population"):
			cap += SimUtil.i(y["-population"])
	return maxi(cap, 200)


func _process(delta: float) -> void:
	_hud_timer -= delta
	if _hud_timer <= 0.0:
		_hud_timer = 1.0
		refresh_hud()
	if _save_timer > 0.0:
		_save_timer -= delta
		if _save_timer <= 0.0:
			_save_now()


func _save_now() -> void:
	SaveSystem.store(sim.session)


func _notification(what: int) -> void:
	if what in [NOTIFICATION_APPLICATION_PAUSED, NOTIFICATION_APPLICATION_FOCUS_OUT, NOTIFICATION_WM_CLOSE_REQUEST]:
		if sim:
			_save_now()
	elif what == NOTIFICATION_APPLICATION_RESUMED and sim:
		world.build_world(sim.world().objects, terrain, now())
		refresh_hud()


func _on_hud_action(id: String) -> void:
	match id:
		"store":
			ui.open_store()
		"inventory":
			ui.open_inventory()
		"fullscreen":
			call_service("WorldService.fullScreen")
			tut("fullscreen")
		"zoomin", "zoomout":
			call_service("WorldService.viewZoom", [{"zoom": camera.flash_zoom()}])
			if id == "zoomout":
				tut("zoom_out")
		"move", "cancel":
			placement.cancel()
		"map":
			open_strategic_map()
