class_name Placement
extends Node2D

# build mode (GMObjectPlace + PlacementRect): a half-transparent ghost of the item sits on the map with a
# per-cell footprint, green (0x00FF00, fill 0.5 + 2 px stroke) where a cell is free owned land, red where
# not. Flash had no buttons: the ghost followed the mouse and a click placed it. Touch: a tap moves the
# ghost to that spot, a tap on the ghost places it; the toolbar's cancel tool (or back) leaves build mode.

const GHOST_ALPHA := 0.5

var g: Game
var active := false
var item_name := ""
var from_inventory := false
var cell := Vector2i.ZERO
var size := Vector2i.ONE
var _ghost: Node2D


func _init(game: Game) -> void:
	g = game
	z_index = 50


func start(name: String, inventory: bool) -> void:
	cancel()
	item_name = name
	from_inventory = inventory
	var it := Catalog.item(name)
	size = Vector2i(it.size[0], it.size[1])
	cell = _cell_under(g.camera.position)
	active = true
	_build_ghost()
	_update_validity()


func _build_ghost() -> void:
	if _ghost:
		_ghost.queue_free()
	# the finished item's art (video 0:34: the Barracks itself, not the fenced site)
	var it := Catalog.item(item_name)
	var built := str(Catalog.state_machine({"itemName": item_name}).get("-builtState", ""))
	var obj := {"itemName": item_name, "position": "%d,%d,0" % [cell.x, cell.y]}
	if built != "":
		obj.state = built
	var vis := Catalog.visual(obj, g.now())
	if vis.is_empty() and it.has("images"):
		vis = Catalog.visual({"itemName": item_name, "position": obj.position}, g.now())
	_ghost = g.world.make_object(vis, cell.x, cell.y) if not vis.is_empty() else Node2D.new()
	_ghost.modulate = Color(1, 1, 1, GHOST_ALPHA)
	add_child(_ghost)
	queue_redraw()


# tap while placing: on the ghost (its art or its footprint) = place it when valid, elsewhere = move it there.
# a finger lands on the building / flag / soldier art, which stands above the footprint diamond
func tap(world_pos: Vector2) -> void:
	# a green ghost places when tapped; a red one (or a tap anywhere else) moves to the tapped spot
	if on_ghost(world_pos) and valid():
		_confirm()
		return
	move_to(world_pos)


func on_ghost(world_pos: Vector2) -> bool:
	var cf := Iso.screen_to_cell(world_pos)
	var c := Vector2i(floori(cf.x), floori(cf.y))
	if c.x >= cell.x and c.x < cell.x + size.x and c.y >= cell.y and c.y < cell.y + size.y:
		return true
	# the art counts only where it stands above the ground (taps on neighbouring ground cells move the ghost)
	var top_y := Iso.cell_to_screen(cell.x, cell.y).y
	return world_pos.y < top_y and ghost_rect().grow(12.0 / g.camera.zoom.x).has_point(world_pos)


# world-space bounds of the ghost's visible art (image + animation frames)
func ghost_rect() -> Rect2:
	var r := Rect2()
	if _ghost == null:
		return r
	for ch in _ghost.get_children():
		var b := Rect2()
		if ch is Sprite2D and (ch as Sprite2D).texture and not (ch as Sprite2D).texture.resource_path.contains("CombatRootCharacter"):
			b = Rect2(ch.position, (ch as Sprite2D).texture.get_size())
		elif ch is AnimatedSprite2D:
			var t: Texture2D = (ch as AnimatedSprite2D).sprite_frames.get_frame_texture("default", 0)
			if t:
				b = Rect2(ch.position, t.get_size())
		if b.size != Vector2.ZERO:
			r = b if r.size == Vector2.ZERO else r.merge(b)
	if r.size == Vector2.ZERO:   # no art: the footprint
		var fp := Iso.footprint(size.x, size.y)
		r = Rect2(fp[0], Vector2.ZERO)
		for p in fp:
			r = r.expand(p)
		r.position += Iso.cell_to_screen(cell.x, cell.y) - _ghost.position
	r.position += _ghost.position
	return r


func move_to(world_pos: Vector2) -> void:
	cell = _cell_under(world_pos)
	_build_ghost()
	_update_validity()


# footprint centred on the finger (round, not floor: an even footprint's centre is a cell corner)
func _cell_under(world_pos: Vector2) -> Vector2i:
	var cf := Iso.screen_to_cell(world_pos)
	return Vector2i(roundi(cf.x - size.x * 0.5), roundi(cf.y - size.y * 0.5))



# BuildManager build flags (LAND 1, WATER 2, NOBUILD 4, LOCKED 8, ROAD 16, BUILDING 32, PAVING 64,
# WAREHOUSE_AIR 128, WAREHOUSE_NAVY 256, WAREHOUSE_ARMY 512) and canBuildOn letters L W N K R B P A V M
const FLAG := {"L": 1, "W": 2, "N": 4, "K": 8, "R": 16, "B": 32, "P": 64, "A": 128, "V": 256, "M": 512}
const STANDARD_INVALID := 2 | 4 | 8 | 16 | 32 | 64 | 128 | 256 | 512


func _cell_flags(x: int, y: int, roads: Dictionary) -> int:
	var f: int = FLAG.get(str(g.terrain.build_map.get(Vector2i(x, y), "W")), 2)
	if not g.terrain.is_lit_cell(x, y):
		f |= 8
	if roads.has(Vector2i(x, y)):
		f |= 16
	for id: String in g.world.occupants(Vector2i(x, y)):   # paving items (terrainType P: bricks) vs buildings
		var o := g.sim.lookup_object(id)
		var it := GameData.item_by_name(str(o.get("itemName", "")))
		f |= 64 if str(it.get("terrainType", "")) == "P" else 32
	return f


# BuildManager.isCellValidForBuild
func _cell_ok(x: int, y: int, roads: Dictionary) -> bool:
	var f := _cell_flags(x, y, roads)
	var kind := _build_kind()
	var mask := 0
	for ch in kind:
		mask |= int(FLAG.get(ch, 0))
	if mask == 0:
		mask = 1
	if kind == "W":
		return f == 2
	if kind == "WV":   # navy units: water or a navy warehouse
		return f == 2 or (f & 256) != 0
	if (f & mask) == 0:
		return false
	return (f & (STANDARD_INVALID & ~mask)) == 0


func _build_kind() -> String:
	var it := GameData.item_by_name(item_name)
	var cbo: Variant = it.get("canBuildOn", it.get("-canBuildOn", "L"))
	return str(cbo) if cbo != null and str(cbo) != "" else "L"


func _roads() -> Dictionary:
	var d := {}
	for r: Array in Game.road_cells(g.sim.world().get("roadData", [])):
		d[Vector2i(int(r[0]), int(r[1]))] = true
	return d


func valid() -> bool:
	var roads := _roads()
	for x in size.x:
		for y in size.y:
			if not _cell_ok(cell.x + x, cell.y + y, roads):
				return false
	return true


func _update_validity() -> void:
	queue_redraw()


func _draw() -> void:
	if not active:
		return
	var roads := _roads()
	var fp := Iso.footprint(1, 1)
	for x in size.x:
		for y in size.y:
			var ok := _cell_ok(cell.x + x, cell.y + y, roads)
			var col := Color(0, 1, 0) if ok else Color(1, 0, 0)
			var o := Iso.cell_to_screen(cell.x + x, cell.y + y)
			var pts := PackedVector2Array()
			for p in fp:
				pts.append(p + o)
			draw_colored_polygon(pts, Color(col, 0.5))
			pts.append(pts[0])
			draw_polyline(pts, col, 2.0)


func _confirm() -> void:
	if not valid():
		return
	var name := item_name
	var inv := from_inventory
	var pos := "%d,%d,0" % [cell.x, cell.y]
	cancel()
	Sfx.play("buildingdrop")
	g.tut("placed_client", Catalog.item(name).code)
	g.act("place", {"id": 0, "itemName": name, "position": pos}, {"isGift": true} if inv else {})


func cancel() -> void:
	active = false
	if _ghost:
		_ghost.queue_free()
		_ghost = null
	queue_redraw()
