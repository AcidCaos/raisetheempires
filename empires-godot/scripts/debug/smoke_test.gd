class_name SmokeTest
extends Node

# scripted desktop playthrough of the M4 loop:  Godot --path empires-godot -- --new-game --smoke 60
# goes through Game.tap_object (the same path as a finger tap); timers are skipped by warping the sim clock.
# prints a summary line "[smoke] ..." and quits with code 1 if the loop stalled.

var g: Game
var budget := 60.0
var _t := 0.0
var _step := 0
var _warp := 0.0
var _log: Array = []
var _barracks: Variant = null
var _farm: Variant = null
var _quests_start := 0


func _init(game: Game, seconds: float) -> void:
	g = game
	budget = seconds


func _ready() -> void:
	_quests_start = _completed()
	g.sim.fixed_now = Time.get_unix_time_from_system()


func _completed() -> int:
	return g.sim.quests.session_quests().filter(func(q): return q.complete).size()


func _warp_by(sec: float) -> void:
	g.sim.fixed_now += sec


func _process(delta: float) -> void:
	_t += delta
	if _t > budget:
		_finish()
		return
	if fmod(_t, 0.15) > delta or not g._in_progress.is_empty():
		return
	while not g.dialogs.stack.is_empty():   # popups (level up, quest complete, contracts) closed by the "player"
		g.dialogs.close()
	g.sim.fixed_now += 1.0
	_do_step()


func _free_cell(size: Vector2i) -> Variant:
	var c := g.terrain.lit_center()
	var cf := Iso.screen_to_cell(c)
	for r in range(0, 14):
		for dx in range(-r, r + 1):
			for dy in range(-r, r + 1):
				g.placement.cell = Vector2i(int(cf.x) + dx, int(cf.y) + dy)
				g.placement.size = size
				if g.placement.valid():
					return g.placement.cell
	return null


func _place(name: String) -> Variant:
	var it := Catalog.item(name)
	var cell: Variant = _free_cell(Vector2i(it.size[0], it.size[1]))
	if cell == null:
		_log.append("no room for " + name)
		return null
	g.act("place", {"id": 0, "itemName": name, "position": "%d,%d,0" % [cell.x, cell.y]})
	return g.sim.world().globalObjectId


func _tap_id(id: Variant) -> void:
	g.tap_object(g.sim.lookup_object(id))


func _tap_first(prefixes: Array) -> bool:
	for o: Dictionary in g.sim.world().objects:
		var c := WorldView.cell_of(o)
		if g.terrain.is_lit_cell(c.x, c.y) and prefixes.any(func(p): return str(o.itemName).begins_with(p)):
			g.tap_object(o)
			return true
	return false


func _do_step() -> void:
	match _step:
		0: _barracks = _place("Barracks 01")
		1, 2, 3: _tap_id(_barracks)
		4: g.act("setState", g.sim.lookup_object(_barracks), {"referenceItem": "U01"})   # contract screen "Select"
		5: _warp_by(200.0); _tap_id(_barracks)                                            # harvest the cadets
		6, 7, 8, 9, 10, 11: _tap_first(["tree", "rock", "bush", "Barracks 01 Damaged", "Small Bungalow Damaged"])
		12: _farm = _place("Small Farm")
		13, 14, 15: _tap_id(_farm)
		16: g.act("setState", g.sim.lookup_object(_farm), {"referenceItem": "SG"})        # plant corn
		17: _warp_by(400.0); _tap_id(_farm)                                               # harvest corn
		18: _warp_by(200.0); _tap_first(["Small Island Hut"])                              # collect rent
		19: g.call_service("WorldService.fullScreen")
		20: g.call_service("WorldService.viewZoom", [{"zoom": 0.25}])
		21: g.call_service("WorldService.viewZoom", [{"zoom": 0.5}])
		22:
			var hut: Variant = _place("Small Island Hut")
			for k in 3:
				if hut != null:
					_tap_id(hut)
		23:
			for qn: String in g.markers.keys():   # first invasion through the battle bridge
				g.auto_battle(qn)
		24: _tap_first(["tree", "rock", "bush"])
		25: SaveSystem.store(g.sim.session); _finish()
	_step += 1


func _finish() -> void:
	set_process(false)
	var p := g.sim.player()
	var done := _completed() - _quests_start
	var open := g.sim.quests.session_quests().filter(func(q): return not q.complete).map(func(q): return q.name)
	print("[smoke] steps=%d level=%s xp=%s coins=%s energy=%s objects=%d quests_completed=%d open=%s %s" % [
		_step, p.level, p.xp, g.sim.world().resources.coins, p.energy, g.sim.world().objects.size(), done, open,
		"; ".join(_log)])
	get_tree().quit(0 if done >= 3 and _step >= 25 else 1)
