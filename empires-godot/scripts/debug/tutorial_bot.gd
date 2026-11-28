class_name TutorialBot
extends Node

# plays the tutorial on desktop by answering the active wait funcs through the real UI paths:
#   Godot --path empires-godot -- --new-game --tutorial-bot [seconds]
# prints "[tutbot] <step id>" per step and a summary; exit code 1 if the tutorial stalled early.

var g: Game
var budget := 600.0
var _t := 0.0
var _last_step := -1
var _stuck := 0.0
var _seen: Array = []
var _tries: Dictionary = {}
var _cap_dir := ""            # --capture <dir>: screenshot per step + every 2 s (compare with the video)
var _cap_step := -1
var _cap_t := 0.0


func _init(game: Game, seconds: float) -> void:
	g = game
	budget = seconds


func _ready() -> void:
	g.sim.fixed_now = Time.get_unix_time_from_system()
	var args := OS.get_cmdline_user_args()
	Tutorial.verbose = args.has("--tut-verbose")
	var ci := args.find("--capture")
	if ci >= 0 and ci + 1 < args.size():
		_cap_dir = args[ci + 1]
		DirAccess.make_dir_recursive_absolute(_cap_dir)


# real touch input (InputEventScreenTouch press + release), the path a phone takes: catches anything
# that only works through direct calls (a STOP control eating taps, wrong hit rects, ...)
func touch(p: Vector2) -> void:
	for down in [true, false]:
		var e := InputEventScreenTouch.new()
		e.index = 0
		e.position = p
		e.pressed = down
		Input.parse_input_event(e)
	_touches += 1


var _touches := 0
var _pending_art := false
var _place_guard := 0.0
var _place_wait := 0.0
var _pending_place: Variant = null   # world point of a valid ghost: tapped next frame once the camera moved
var _battle_wait := 0.0
var _idle := 0.0   # seconds the battle waited for input without an attack starting


func _drive_battle(delta: float) -> void:
	var b := g.battle
	if b.opts.get("auto", false):
		return
	_idle = 0.0 if b.busy else _idle + delta
	_battle_wait = 0.0 if b.busy else _battle_wait + delta
	if b.busy or _battle_wait < 0.6:
		return
	_battle_wait = 0.0
	var want: String = g.tutorial._arrow_code if g.tutorial and is_instance_valid(g.tutorial) else ""
	if b._ally_btn and not b._ally_btn.disabled and (want == "-1" or b._turns >= 1):
		touch(b._ally_btn.get_global_rect().get_center())
		return
	var a: int = (b.units.ally as Array).find_custom(func(u): return not u.dead and u.code == want)
	if a >= 0 and a != b.selected:
		touch(b.unit_screen_pos("ally", a))
		return
	if b.selected < 0 or b.units.ally[b.selected].dead:
		var f: int = (b.units.ally as Array).find_custom(func(u): return not u.dead)
		if f >= 0:
			touch(b.unit_screen_pos("ally", f))
		return
	var e: int = (b.units.enemy as Array).find_custom(func(u): return not u.dead and u.code == want)
	if e < 0:
		e = (b.units.enemy as Array).find_custom(func(u): return not u.dead)
	if e >= 0:
		b._turns += 1
		touch(b.unit_screen_pos("enemy", e))


# invasion marker: tap the portrait (card slides out), then tap Attack
func _repel(qn: String) -> bool:
	var m: Node2D = g.markers.get(qn)
	var pk: Variant = m.get_meta("pick", null) if m else null
	if not pk is InvaderPick:
		return false
	var pick := pk as InvaderPick
	g.camera.position = m.position
	if not pick.open:
		var b: Control = pick._scr.nodes.get("bubble")
		touch(b.get_screen_transform() * (b.size * 0.5))
	else:
		var a: Control = pick._scr.nodes.get("card_mc/green_btn_0")
		touch(a.get_screen_transform() * (a.size * 0.5))
	return true


func _capture(tag: String) -> void:
	var tut := g.tutorial
	var id: String = tut.steps[tut.index]["-id"] if tut.index >= 0 and tut.index < tut.steps.size() else "none"
	var img := get_viewport().get_texture().get_image()
	img.save_jpg("%s/%07d_%02d_%s_%s.jpg" % [_cap_dir, Time.get_ticks_msec(), tut.index, tag, id], 0.85)


func _process(delta: float) -> void:
	_t += delta
	var tut := g.tutorial
	if tut == null or not is_instance_valid(tut):
		return
	if tut.index != _last_step:
		_last_step = tut.index
		_stuck = 0.0
		if tut.index >= 0 and tut.index < tut.steps.size():
			_seen.append(tut.steps[tut.index]["-id"])
			if not tut.active and tut.index in [43, 63, 83]:
				SaveSystem.store(g.sim.session, "user://snap_%d.json" % tut.index)
			print("[tutbot] %d %d %s %s" % [Time.get_ticks_msec(), tut.index, tut.steps[tut.index]["-id"], "" if tut.active else "(paused)"])
	_stuck += delta
	# placement like a finger: tap the spot (ghost jumps there), next tick tap the ghost's art
	if (_pending_place is Vector2 or _pending_art) and g.placement.active and not g.dialogs.stack.is_empty():
		_close_top()   # a popup covers the map: close it first, like a player
		_place_wait = 0.0
		return
	if _pending_place is Vector2 and g.placement.active:
		_place_wait += delta
		if _place_wait < 0.8:   # camera glide
			return
		touch(g.world.get_canvas_transform() * (_pending_place as Vector2))
		_pending_place = null
		_pending_art = true
		_place_wait = 0.0
		return
	_pending_place = null
	if _pending_art and g.placement.active:
		_place_wait += delta
		if _place_wait < 0.3:
			return
		var r := g.placement.ghost_rect()
		touch(g.world.get_canvas_transform() * r.get_center())
		_pending_art = false
		_place_wait = 0.0
		return
	_pending_art = false
	if _after_select != "" and g.placement.active:
		var code := _after_select
		_after_select = ""
		_place(code, true, true)
		return
	if g.battle and is_instance_valid(g.battle) and not g._busy and not g.battle._done:
		_drive_battle(delta)
	if _cap_dir != "" and _t - _cap_t >= 2.0:
		_cap_t = _t
		_capture("t")
	if _t > budget or tut.index >= 83 or _stuck > 120.0:
		_finish()
		return
	if fmod(_t, 0.4) > delta or not g._in_progress.is_empty() or g._busy:
		return
	if _pending_place != null or _pending_art or _after_select != "" or g.placement.active:
		_place_guard += 0.4
		if _place_guard < 6.0:   # a finger placement is still going on
			return
		g.placement.cancel()   # gave up: report and let the step retry
		print("[tutbot] WARNING placement by touch did not finish")
		_pending_place = null
		_pending_art = false
		_after_select = ""
	_place_guard = 0.0
	if g.battle and is_instance_valid(g.battle) and not g.battle._done:
		if _idle > 20.0:   # taps stopped producing attacks: let the battle finish itself and report it
			if not g.battle.opts.get("auto", false):
				print("[tutbot] WARNING battle touch stalled, auto")
			g.battle.opts.auto = true
		return
	if not tut.active:
		if fmod(_t, 10.0) < delta:
			print("[tutbot]   paused; open quests: ", g.sim.quests.session_quests().filter(func(q): return not q.complete).map(func(q): return "%s%s" % [q.name, q.progress]))
		_drive_quests()
		return
	if tut.waits.is_empty():
		return
	var pick: Array = tut.waits[0]
	for w: Array in tut.waits:
		if not w[0] in ["strat_map_home", "battle_cancel"]:
			pick = w
			break
	if _cap_dir != "" and _cap_step != tut.index:   # let the step's ui settle, shoot it, then answer
		if _stuck < 0.8:
			return
		_cap_step = tut.index
		_capture("step")
		return
	_answer(pick, tut)


func _top() -> String:
	return g.dialogs.top_id()


func _close_top() -> void:
	if not g.dialogs.stack.is_empty():
		g.dialogs.close()


func _obj_with_code(code: String) -> Dictionary:
	for o: Dictionary in g.sim.world().objects:
		if GameData.item_by_name(o.itemName).get("-code") == code:
			return o
	return {}


func _place(code: String, from_inv := false, already := false) -> bool:
	var name: String = GameData.item_by_code(code).get("-name", "")
	if not already:
		g.placement.start(name, from_inv)
	var keep_cell := g.placement.cell
	var it := Catalog.item(name)
	var c := g.terrain.lit_center()
	var cf := Iso.screen_to_cell(c)
	for r in range(0, 14):
		for dx in range(-r, r + 1):
			for dy in range(-r, r + 1):
				g.placement.cell = Vector2i(int(cf.x) + dx, int(cf.y) + dy)
				g.placement.size = Vector2i(it.size[0], it.size[1])
				if g.placement.valid():
					var ctr := Iso.cell_to_screen(g.placement.cell.x + g.placement.size.x * 0.5, g.placement.cell.y + g.placement.size.y * 0.5)
					g.placement.cell = keep_cell   # the ghost moves only through the finger tap
					g.camera.position = ctr
					_pending_place = ctr
					_place_wait = 0.0
					return true
	g.placement.cancel()
	return false


func _answer(w: Array, tut: Tutorial) -> void:
	var ev: String = w[0]
	var p: String = w[1]
	var code: String = tut._arrow_code
	match ev:
		"episode_continue", "speech_continue", "letter_close", "invite_continue", "new_nation_continue", "quest_complete_popup":
			if not g.dialogs.stack.is_empty():
				_close_top()
			elif ev == "quest_complete_popup" and g.visit.active() and g.visit.tended.is_empty():
				_tend_some()
		"popup_continue":
			if not g.dialogs.stack.is_empty():
				_close_top()
			elif w[3] != "":
				g.ui.open_quest(w[3])
		"store_open", "store_click":
			if _top() != "store":
				g.ui.open_store()
			elif code != "":
				_close_top()
				g.tut("store_click", code)
				g.tut("market_buy", code)
				_place(code)
		"market_buy":
			_close_top()
			g.tut("market_buy", code)
			_place(code)
		"placed_client", "placed":
			if not g.dialogs.stack.is_empty():
				_close_top()
			_place(p if p != "" else code)
		"selected":
			_close_top()
			var o := _obj_with_code(p)
			if not o.is_empty():
				g.tap_object(o)
		"built":
			var o := _obj_with_code("F01")
			if not o.is_empty():
				g.tap_object(o)
		"task_click":
			g.tut("task_click")
		"contract_open":
			var o := _obj_with_code("Z11" if code in ["", "U01"] else "F01")
			if _top() == "":
				g.tap_object(o if not o.is_empty() else _obj_with_code("F01"))
		"contract_buy":
			if _top().ends_with("contract"):
				var bld := _obj_with_code("Z11" if code == "U01" else "F01")
				_close_top()
				g.tut("contract_buy", code)
				g.act("setState", bld, {"referenceItem": code})
		"inventory_open":
			g.ui.open_inventory()
		"inventory_closed":
			_inventory_select("S6")
		"quest_complete":
			_complete_quest(p)
		"zoom_out":
			g._on_hud_action("zoomout")
		"fullscreen":
			g._on_hud_action("fullscreen")
		"pve_marker", "battle_start", "repel_click":
			if not g.dialogs.stack.is_empty() and not (ev == "battle_start" and g.strategic and is_instance_valid(g.strategic)):
				_close_top()
				return
			for qn: String in g.markers.keys():
				if not _repel(qn):
					g.tut("repel_click")
					g.start_quest_battle(qn)
				return
			if ev == "battle_start" and g.strategic and is_instance_valid(g.strategic):
				_strategic_step()
		"visit_click":
			g.tut("visit_click", "-1")
			g.visit.start("-1")
		"world_loaded":
			g.tut("world_loaded", "-1")
		"return_home":
			if g.visit.active():
				_tend_some()
				g.visit.stop()
		"strat_map_open", "strat_map_loaded":
			g.open_strategic_map()
		"island_click", "prebattle_open", "prebattle_unit_add", "prebattle_fight", "ally_screen", "ally_add", "ally_next":
			_strategic_step()
		_:
			# a pre-battle picker or battle prompt left open: finish it so the battle can run
			if _top() == "battle_select" or (g.strategic and is_instance_valid(g.strategic) and g.strategic.get_children().any(func(c): return c is PreBattle)):
				_strategic_step()
			elif not g.dialogs.stack.is_empty() and ev in ["battle_end", "combat_exit", "combat_sequence"]:
				_close_top()


# inventory open: tap the item card's Select button, then place it by touch
func _inventory_select(code: String) -> void:
	if _top() != "inventory":
		g.ui.open_inventory()
		return
	for c in g.dialogs.stack[-1].screen.get_children():
		if c is UiScreen and c.has_meta("item") and GameData.item_by_name(c.get_meta("item")).get("-code") == code:
			var b: Control = (c as UiScreen).nodes.get("itemCard_mc/select_bt")
			touch(b.get_screen_transform() * (b.size * 0.5))
			_after_select = code
			return
	_close_top()
	_place(code, true)


var _after_select := ""


func _tend_some() -> void:
	var n := 0
	for o: Dictionary in GameData.allies.get("-1", {}).get("objects", []):
		if n >= 5:
			break
		var it := GameData.item_by_name(o.itemName)
		if it.has("stateMachineValues") and it.get("-subtype") in ["plant", "residential"]:
			g.visit.tap(o)
			n += 1


func _tap_bar(pb: PreBattle, key: String, path: String) -> void:
	var scr: UiScreen = pb._cards.get(key) if key != "" else pb._bar
	var b: Control = scr.nodes.get(path) if scr else null
	if b:
		touch(b.get_screen_transform() * (b.size * 0.5))


func _strategic_step() -> void:
	if not g.dialogs.stack.is_empty() and _top() != "battle_select":   # a player closes popups first
		_close_top()
		return
	if g.strategic == null or not is_instance_valid(g.strategic):
		g.open_strategic_map()
		return
	var pb: PreBattle = null
	for c in g.strategic.get_children():
		if c is PreBattle:
			pb = c
	if pb:   # tap the bar's buttons like a player (Add / Select, then Fight! / Next)
		if pb._phase == "units":
			var av := pb.available()
			var order: Array = av.keys()
			var want: String = g.tutorial._arrow_code
			if want in order:   # the unit the tutorial arrow points at goes first (V61, then U01)
				order.erase(want)
				order.push_front(want)
			for code: String in order:
				if pb.picked.size() < pb.max_units() and pb.picked.count(code) < av[code]:
					_tap_bar(pb, code, "card_mc/add_bt")
					return
			_tap_bar(pb, "", "fight_bt")
		else:
			if pb.allies_picked.is_empty():
				_tap_bar(pb, "-1", "card_mc/playerCard_mc/add_bt")
				return
			_tap_bar(pb, "", "next_bt")
		return
	if _top() == "battle_select":   # tap Fight Now!
		var b: Control = g.dialogs.stack[-1].screen.nodes.get("orangeButton")
		if b:
			touch(b.get_screen_transform() * (b.size * 0.5))
		return
	g.strategic.open_prompt(g.strategic.current_chapter())


# quest-completion waits: give the units the battles need, then buy the remaining tasks (UserService.buyQuestTask)
func _complete_quest(qname: String) -> void:
	_close_top()
	var inv: Dictionary = g.sim.player().inventory.items
	inv["U01"] = maxi(SimUtil.i(inv.get("U01", 0)), 3)
	inv["V61"] = maxi(SimUtil.i(inv.get("V61", 0)), 2)
	for q: Dictionary in g.sim.quests.session_quests():
		if q.name == qname and not q.complete:
			var tasks := SimQuests.get_tasks(GameData.quest(qname))
			for i in tasks.size():
				if i < q.progress.size() and q.progress[i] < SimUtil.i(tasks[i]["_total"]):
					g.call_service("UserService.buyQuestTask", [{"name": qname, "taskIndex": i}])
					return


# while the tutorial is paused the player plays quests; push the open quests forward
func _drive_quests() -> void:
	_close_top()
	for qn: String in g.markers.keys():
		if not _repel(qn):
			g.start_quest_battle(qn)
		return
	var open := g.sim.quests.session_quests().filter(func(q): return not q.complete)
	if open.is_empty():
		_grind_xp()
		return
	g.sim.fixed_now += 30.0
	for q: Dictionary in open:
		var tasks := SimQuests.get_tasks(GameData.quest(q.name))
		for i in tasks.size():
			var t: Dictionary = tasks[i]
			if i < q.progress.size() and q.progress[i] >= SimUtil.i(t["_total"]):
				continue
			if t["_action"] == "islandWin":
				_strategic_step()
				return
			if t["_action"] == "population":
				_ensure_coins(400)
				if _place("H22"):
					return
			if t["_action"] in ["countPlaced", "place"] and t.has("_item") and GameData.has_code(t["_item"]):
				_ensure_coins(SimUtil.i(GameData.item_by_code(t["_item"]).get("cost", {}).get("-coins", 0)) + 200)
				var key := "%s/%d" % [q.name, i]
				_tries[key] = _tries.get(key, 0) + 1
				if _tries[key] <= 3 and _place(t["_item"], SimUtil.i(g.sim.player().inventory.items.get(t["_item"], 0)) > 0):
					return
				g.call_service("UserService.buyQuestTask", [{"name": q.name, "taskIndex": i}])
				return
			if t["_action"] == "state" and _advance_item(t.get("_item", ""), SimUtil.i(t.get("_state", 0))):
				return
	_complete_quest(open[0].name)


func _ensure_coins(n: int) -> void:
	var r: Dictionary = g.sim.world().resources
	if SimUtil.i(r.get("coins", 0)) < n:
		r.coins = n


# tap a building of this code that has not reached the state yet (construction clicks)
func _advance_item(code: String, state: int) -> bool:
	for o: Dictionary in g.sim.world().objects:
		if GameData.item_by_name(o.itemName).get("-code") == code and SimUtil.i(o.get("state", 0)) < state:
			if g.predicted_energy() < 1:
				g.sim.player().energy = 25
			g.sim.fixed_now += 600.0
			g.tap_object(o)
			return true
	return false


# no quest open (next ones wait for a level): clear props / collect rent like the player in the video
func _grind_xp() -> void:
	if g.predicted_energy() < 1:
		g.sim.fixed_now += 300.0
		g.refresh_hud()
		return
	for o: Dictionary in g.sim.world().objects:
		var c := WorldView.cell_of(o)
		if not g.terrain.is_lit_cell(c.x, c.y):
			continue
		var st := Catalog.state_of(o)
		var name := str(o.itemName)
		if (name.begins_with("tree") or name.begins_with("rock") or name.begins_with("bush")) and st.get("-className") == "SimpleClick":
			g.tap_object(o)
			return
	for o: Dictionary in g.sim.world().objects:
		if str(o.itemName) == "Small Island Hut":
			g.sim.fixed_now += 200.0
			g.tap_object(o)
			return


func _finish() -> void:
	set_process(false)
	var tut := g.tutorial
	print("[tutbot] done: reached step %d (%s), %d steps visited, level %s, quests completed %d, touches %d" % [
		tut.index, tut.steps[mini(tut.index, tut.steps.size() - 1)]["-id"], _seen.size(), g.sim.player().level,
		g.sim.quests.session_quests().filter(func(q): return q.complete).size(), _touches])
	get_tree().quit(0 if tut.index >= 83 else 1)
