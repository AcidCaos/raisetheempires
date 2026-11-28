class_name TouchTest
extends Node

# placement through simulated touch only (InputEventScreenTouch press/release, like a finger):
#   Godot --path empires-godot -- --new-game --no-tutorial --touch-test [--shots-dir <dir>]
# inventory Flag (S6), inventory Cadet Soldiers (U01), store Barracks (Z11): open the screen with its HUD
# button, tap Select / Build, tap a free spot on the island, then tap the ghost's art like a player.
# prints "[touchtest] PASS|FAIL <case>" and exits 0 only when every case placed its object.

var g: Game
var _dir := ""
var _shot := 0
var _results: Array = []


func _init(game: Game) -> void:
	g = game


func _ready() -> void:
	var args := OS.get_cmdline_user_args()
	var i := args.find("--shots-dir")
	if i >= 0 and i + 1 < args.size():
		_dir = args[i + 1]
		DirAccess.make_dir_recursive_absolute(_dir)
	_run.call_deferred()


func _wait(sec: float) -> void:
	await get_tree().create_timer(sec).timeout


func touch(p: Vector2) -> void:
	for down in [true, false]:
		var e := InputEventScreenTouch.new()
		e.index = 0
		e.position = p
		e.pressed = down
		Input.parse_input_event(e)
		await get_tree().process_frame


func _shoot(tag: String) -> void:
	if _dir == "":
		return
	get_viewport().get_texture().get_image().save_jpg("%s/%02d_%s.jpg" % [_dir, _shot, tag], 0.85)
	_shot += 1


func _hud_button(action: String) -> TextureButton:
	for p: Control in g.hud.panels.values():
		for c in p.get_children():
			if c is TextureButton and c.texture_normal and c.texture_normal.resource_path.contains("_%s_" % action):
				return c
	return null


func _center(c: Control) -> Vector2:
	return c.get_screen_transform() * (c.size * 0.5)


func _count(code: String) -> int:
	return g.sim.world().objects.filter(func(o): return GameData.item_by_name(o.itemName).get("-code") == code).size()


# a free cell near the island centre for the item, probed with the placement rules (no placing)
func _free_cell(code: String) -> Variant:
	var it := Catalog.item(GameData.item_by_code(code).get("-name", ""))
	var sz := Vector2i(it.size[0], it.size[1])
	var keep := [g.placement.cell, g.placement.size]
	var cf := Iso.screen_to_cell(g.terrain.lit_center())
	for r in range(0, 16):
		for dx in range(-r, r + 1):
			for dy in range(-r, r + 1):
				g.placement.cell = Vector2i(int(cf.x) + dx, int(cf.y) + dy)
				g.placement.size = sz
				if g.placement.valid():
					var c: Vector2i = g.placement.cell
					g.placement.cell = keep[0]
					g.placement.size = keep[1]
					return c
	g.placement.cell = keep[0]
	g.placement.size = keep[1]
	return null


# placement is active: tap the target spot (ghost jumps there), then tap the ghost's art
func _place_by_touch(code: String, tag: String, want_cell: Variant = null) -> bool:
	if not g.placement.active:
		print("[touchtest]   %s: placement did not start" % tag)
		return false
	var cell: Variant = want_cell if want_cell != null else _free_cell(code)
	if cell == null:
		print("[touchtest]   %s: no free cell" % tag)
		return false
	var sz := g.placement.size
	var target := Iso.cell_to_screen((cell as Vector2i).x + sz.x * 0.5, (cell as Vector2i).y + sz.y * 0.5)
	g.camera.position = target + Vector2(0, -60)
	await _wait(1.2)   # camera glides: let it settle before aiming the finger
	await touch(g.world.get_canvas_transform() * target)
	await _wait(0.4)
	if g.placement.cell != cell:
		print("[touchtest]   %s: ghost went to %s, wanted %s (size %s, window %s, viewport %s, last tap world %s, target %s)" % [tag, g.placement.cell, cell, sz,
			DisplayServer.window_get_size(), get_viewport().get_visible_rect().size, g.placement.get_meta("last_tap", null), target])
	_shoot(tag + "_ghost")
	var art := g.placement.ghost_rect()
	var tap_at: Vector2 = art.get_center() if art.size != Vector2.ZERO else target
	var before := _count(code)
	await touch(g.world.get_canvas_transform() * tap_at)
	await _wait(0.6)
	_shoot(tag + "_placed")
	var ok := _count(code) == before + 1 and not g.placement.active
	if not ok:
		print("[touchtest]   %s: still placing=%s valid=%s ghost cell=%s target=%s" % [tag, g.placement.active, g.placement.valid() if g.placement.active else "-", g.placement.cell, cell])
	return ok


func _inventory_case(code: String, tag: String) -> void:
	g.sim.player().inventory.items[code] = maxi(SimUtil.i(g.sim.player().inventory.items.get(code, 0)), 1)
	var b := _hud_button("inventory")
	if b == null:
		_results.append([tag, false, "no inventory button"])
		return
	await touch(_center(b))
	await _wait(0.6)
	_shoot(tag + "_inventory")
	var scr: UiScreen = g.dialogs.stack[-1].screen if g.dialogs.top_id() == "inventory" else null
	var card: UiScreen = null
	if scr:
		for c in scr.get_children():
			if c is UiScreen and c.has_meta("item") and GameData.item_by_name(c.get_meta("item")).get("-code") == code:
				card = c
	if card == null:
		_results.append([tag, false, "no inventory card for " + code])
		if scr:
			g.dialogs.close()
		return
	await touch(_center(card.nodes.get("itemCard_mc/select_bt")))
	await _wait(0.4)
	_results.append([tag, await _place_by_touch(code, tag), ""])


func _store_case(code: String, tag: String) -> void:
	g.sim.world().resources.coins = 20000
	g.sim.world().resources.wood = 500
	var b := _hud_button("store")
	if b == null:
		_results.append([tag, false, "no store button"])
		return
	await touch(_center(b))
	await _wait(0.6)
	var scr: UiScreen = g.dialogs.stack[-1].screen if g.dialogs.top_id() == "store" else null
	var icon_path := "storeDialog_mc/tab%d/icon" % GameUi.STORE_TAB_SLOTS.Military
	if scr and scr.nodes.has(icon_path):   # tap the Military tab's icon, where a finger goes
		await touch(_center(scr.nodes[icon_path]))
		await _wait(0.4)
		print("[touchtest]   store tab after tap: %s" % g.ui._store_tab)
		var pt := _center(scr.nodes[icon_path])
		for c: Node in scr.find_children("*", "Control", true, false):
			var cc := c as Control
			if cc.is_visible_in_tree() and cc.mouse_filter != Control.MOUSE_FILTER_IGNORE and cc.get_global_rect().has_point(pt):
				var path := ""
				for k: String in scr.nodes:
					if scr.nodes[k] == cc:
						path = k
				print("[touchtest]     under finger: %s %s %s" % [cc.get_class(), path, cc.get_global_rect()])
	var card: UiScreen = null
	if scr:
		for c in scr.get_children():
			if c is UiScreen and c.has_meta("item") and Catalog.item(c.get_meta("item")).get("code") == code:
				card = c
	if card == null:
		_results.append([tag, false, "no store card for " + code])
		if scr:
			g.dialogs.close()
		return
	_shoot(tag + "_store")
	await touch(_center(card.nodes.get("itemCard_mc/build_bt")))
	await _wait(0.4)
	_results.append([tag, await _place_by_touch(code, tag), ""])


# a unit straight onto a given cell (road / brick plaza) through the inventory, or a building that must be refused
func _cell_case(code: String, tag: String, cell: Vector2i, expect: bool) -> void:
	g.sim.player().inventory.items[code] = maxi(SimUtil.i(g.sim.player().inventory.items.get(code, 0)), 1)
	g.placement.start(GameData.item_by_code(code).get("-name", ""), true)
	var ok: bool = await _place_by_touch(code, tag, cell)
	if g.placement.active:
		g.placement.cancel()
	_results.append([tag, ok == expect, "placed" if ok else "refused"])


func _road_cell() -> Variant:
	var c := Iso.screen_to_cell(g.terrain.lit_center())
	var best: Variant = null
	for r: Array in Game.road_cells(g.sim.world().get("roadData", [])):
		var v := Vector2i(int(r[0]), int(r[1]))
		if g.world.occupants(v).is_empty() and (best == null or Vector2(v).distance_to(c) < Vector2(best).distance_to(c)):
			best = v
	return best


func _brick_cell() -> Variant:
	for o: Dictionary in g.sim.world().objects:
		if str(o.itemName).begins_with("bricks_"):
			var cc := WorldView.cell_of(o)
			if g.world.occupants(cc).size() == 1:
				return cc
	return null


func _run() -> void:
	await _wait(1.5)
	await _inventory_case("S6", "flag_inventory")
	await _inventory_case("U01", "cadets_inventory")
	await _store_case("Z11", "barracks_store")
	var rc: Variant = _road_cell()
	var bc: Variant = _brick_cell()
	print("[touchtest]   road cell %s, brick cell %s" % [rc, bc])
	if rc != null:
		await _cell_case("U01", "cadets_on_road", rc, true)
		await _cell_case("Z11", "barracks_on_road_refused", rc, false)
	if bc != null:
		await _cell_case("U01", "cadets_on_bricks", bc, true)
	bc = _brick_cell()
	if bc != null:
		await _cell_case("S6", "flag_on_bricks", bc, true)
	rc = _road_cell()
	if rc != null:   # statue01 canBuildOn="LP": land or paving, not asphalt road
		await _cell_case("S6", "flag_on_road_refused_by_data", rc, false)
	var all_ok := true
	for r: Array in _results:
		print("[touchtest] %s %s %s" % ["PASS" if r[1] else "FAIL", r[0], r[2]])
		all_ok = all_ok and r[1]
	get_tree().quit(0 if all_ok else 1)
