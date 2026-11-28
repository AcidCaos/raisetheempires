class_name RoadLayer
extends Node2D

# port of rendering.road.RoadTileSetManager: neighbour mask (N=y-1, E=x+1, S=y+1, W=x-1) -> tile

const JUNCTION := {
	"0000": 0, "1111": 9, "0110": 1, "0011": 2, "1001": 3, "1100": 4,
	"1101": 5, "1110": 6, "0111": 7, "1011": 8, "1010": 10, "0101": 11,
	"0010": 12, "0001": 13, "1000": 14, "0100": 15,
}
const SIDES := [Vector2i(0, -1), Vector2i(1, 0), Vector2i(0, 1), Vector2i(-1, 0)]

var cells: Dictionary = {}


func build(island: Dictionary, terrain: IslandTerrain) -> void:
	cells.clear()
	for r: Array in island.get("roads", []):
		cells[Vector2i(int(r[0]), int(r[1]))] = true
	var tiles: Dictionary = island.get("road_tiles", {})
	var cache := {}
	for c: Vector2i in cells:
		var mask := ""
		for d: Vector2i in SIDES:
			mask += "1" if cells.has(c + d) else "0"
		var path: String = tiles.get(str(JUNCTION.get(mask, 0)), "")
		if path.is_empty():
			continue
		if not cache.has(path):
			cache[path] = load(path)
		var s := Sprite2D.new()
		s.texture = cache[path]
		s.centered = false
		# newBitmap: iso point of the cell, shifted left by one cell width
		s.position = Iso.cell_to_screen(c.x, c.y) - Vector2(Iso.CELL, 0)
		if terrain and not terrain.is_lit_cell(c.x, c.y):
			s.modulate = IslandObjects.DARK
		add_child(s)
