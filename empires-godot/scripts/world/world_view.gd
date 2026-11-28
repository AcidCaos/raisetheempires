class_name WorldView
extends IslandObjects

# world objects built from the save (session user_object.userInfo.world.objects), keyed by object id

var by_id: Dictionary = {}
var terrain: IslandTerrain


func build_world(objects: Array, p_terrain: IslandTerrain, now: float) -> void:
	terrain = p_terrain
	anim_defs = Catalog.data.get("animations", {})
	y_sort_enabled = true
	for c in get_children():
		c.queue_free()
	by_id.clear()
	for o: Dictionary in objects:
		add_obj(o, now)


static func cell_of(o: Dictionary) -> Vector2i:
	var p := str(o.get("position", "0,0")).split(",")
	return Vector2i(int(p[0]), int(p[1]))


func add_obj(o: Dictionary, now: float) -> void:
	var v := Catalog.visual(o, now)
	if v.is_empty():
		return
	var c := cell_of(o)
	var n := make_object(v, c.x, c.y)
	n.set_meta("id", SimUtil.s(o.id))
	n.set_meta("cell", c)
	n.set_meta("size", Vector2i(int(v.size[0]), int(v.size[1])))
	if terrain and not terrain.is_lit_cell(c.x, c.y):
		n.modulate = DARK
	add_child(n)
	by_id[SimUtil.s(o.id)] = n


func refresh(o: Dictionary, now: float) -> void:
	remove(o.id)
	add_obj(o, now)


func remove(id: Variant) -> void:
	var k := SimUtil.s(id)
	if by_id.has(k):
		by_id[k].queue_free()
		by_id.erase(k)


func fade_remove(id: Variant, secs: float) -> void:
	var k := SimUtil.s(id)
	if not by_id.has(k):
		return
	var n: Node2D = by_id[k]
	by_id.erase(k)
	var tw := n.create_tween()
	tw.tween_property(n, "modulate:a", 0.0, secs)
	tw.tween_callback(n.queue_free)


func node_of(id: Variant) -> Node2D:
	return by_id.get(SimUtil.s(id))


# object under a world point: footprint first (front-most), then sprite bounds (tree canopies, tall buildings)
func pick(world_pos: Vector2) -> Variant:
	var cf := Iso.screen_to_cell(world_pos)
	var cell := Vector2i(floori(cf.x), floori(cf.y))
	var best: Variant = null
	var best_y := -INF
	for k: String in by_id:
		var n: Node2D = by_id[k]
		var c: Vector2i = n.get_meta("cell")
		var s: Vector2i = n.get_meta("size")
		if cell.x >= c.x and cell.x < c.x + s.x and cell.y >= c.y and cell.y < c.y + s.y and n.position.y > best_y:
			best = k
			best_y = n.position.y
	if best != null:
		return best
	for k: String in by_id:
		var n: Node2D = by_id[k]
		for ch in n.get_children():
			if ch is Sprite2D and ch.texture:
				var r := Rect2(n.position + ch.position, ch.texture.get_size())
				if r.has_point(world_pos) and n.position.y > best_y:
					best = k
					best_y = n.position.y
	return best


# ids of the objects covering a cell
func occupants(cell: Vector2i) -> Array:
	var out := []
	for k: String in by_id:
		var n: Node2D = by_id[k]
		var c: Vector2i = n.get_meta("cell")
		var s: Vector2i = n.get_meta("size")
		if cell.x >= c.x and cell.x < c.x + s.x and cell.y >= c.y and cell.y < c.y + s.y:
			out.append(k)
	return out


func occupied(cell: Vector2i, size: Vector2i, ignore: Variant = null) -> bool:
	for k: String in by_id:
		if ignore != null and k == SimUtil.s(ignore):
			continue
		var n: Node2D = by_id[k]
		var c: Vector2i = n.get_meta("cell")
		var s: Vector2i = n.get_meta("size")
		if cell.x < c.x + s.x and c.x < cell.x + size.x and cell.y < c.y + s.y and c.y < cell.y + size.y:
			return true
	return false
