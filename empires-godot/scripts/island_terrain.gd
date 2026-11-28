class_name IslandTerrain
extends Node2D

# port of core.tilemap.TilesetTerrain / TileImage / IslandMapComponent.createIslands.
# every entry in settings.islands (including Island3_Water) is drawn; together they cover
# the whole farmSize x farmSize cell map as 4x4-cell tiles of 512x256 px.

const TILE_W := 512
const TILE_H := 256

var map_tiles := 28          # farmSize / 4
var expansion_tiles := 2     # EXPANSION_CELL_NUMTILES / 4
var expansions_per_row := 14 # farmSize / EXPANSION_CELL_NUMTILES
var lit_expansions: Dictionary = {}

var build_map: Dictionary = {}   # Vector2i cell -> "L" / "W" / "N" (BuildManager.m_buildMap from tileset data)
var _materials: Dictionary = {}
var _textures: Dictionary = {}


func build(cfg: Dictionary) -> void:
	var farm_size: int = cfg.farm_size
	var exp_cells: int = cfg.expansion_cell_numtiles
	map_tiles = farm_size / 4
	expansion_tiles = exp_cells / 4
	expansions_per_row = farm_size / exp_cells
	lit_expansions.clear()
	for i in cfg.starting_expansions:
		lit_expansions[int(i)] = true

	var mask: Texture2D = load(cfg.terrain.mask)
	var shader: Shader = load("res://shaders/terrain_tile.gdshader")
	for lit in [true, false]:
		var m := ShaderMaterial.new()
		m.shader = shader
		m.set_shader_parameter("mask_tex", mask)
		m.set_shader_parameter("tint", Vector3.ONE if lit else Vector3.ONE * (170.0 / 255.0))
		_materials[lit] = m

	var bdata := _tileset_build_data()
	build_map.clear()
	for island: Dictionary in cfg.islands:
		var tileset: Dictionary = cfg.terrain.tilesets[island.tileset]
		for t: Array in island.tiles:
			_add_tile(int(t[0]), int(t[1]), tileset[t[2]])
			_populate_build(bdata.get(island.tileset, {}).get(t[2], []), int(t[0]), int(t[1]))


# Tileset.loadBuildData: "-data" is tileWidth x tileWidth letters, row-major
static func _tileset_build_data() -> Dictionary:
	var out := {}
	var ts: Variant = GameData.settings.get("tilesets", {}).get("tileset", [])
	for t: Dictionary in SimUtil.simple_list(ts):
		var m := {}
		for tile: Dictionary in SimUtil.simple_list(t.get("tile", [])):
			m[tile["-type"]] = str(tile.get("-data", "")).split(",")
		out[t["-name"]] = m
	return out


# TilesetManager.populateBuildData: cell (px * w + j, py * w + i) = getBuildData(type, w - 1 - i, j) = data[j * w + w - 1 - i]
func _populate_build(data: Array, px: int, py: int) -> void:
	if data.is_empty():
		return
	var w := int(sqrt(data.size()))
	for i in w:
		for j in w:
			build_map[Vector2i(px * w + j, py * w + i)] = data[j * w + (w - 1 - i)]


# BuildManager.isCellValidForBuild for the terrain letter (roads / buildings are checked by the caller):
# "W" items need water, everything else (default "L") needs a land cell
func can_build_on(cx: int, cy: int, kind := "L") -> bool:
	var c: String = build_map.get(Vector2i(cx, cy), "W")
	if kind == "W" or kind == "WV":
		return c == "W"
	return c == "L"


func _add_tile(x: int, y: int, texture_path: String) -> void:
	if not _textures.has(texture_path):
		_textures[texture_path] = load(texture_path)
	var s := Sprite2D.new()
	s.texture = _textures[texture_path]
	s.centered = false
	s.position = tile_top_left(x, y)
	s.material = _materials[is_lit(x, y)]
	add_child(s)


# TileImage.onTileAnimationLoaded: screenToIso((-1 - y) * w, x * h), then y * 0.5 - cellSize * 2
static func tile_top_left(x: int, y: int) -> Vector2:
	return Vector2(TILE_W / 2 * (x - y - 1), TILE_H / 2 * (x + y))


static func tile_center(x: float, y: float) -> Vector2:
	return Vector2(TILE_W / 2 * (x - y), TILE_H / 2 * (x + y + 1))


# MathUtils.gridToExpansionIndex
func is_lit(x: int, y: int) -> bool:
	var idx := (y / expansion_tiles) * expansions_per_row + x / expansion_tiles
	return lit_expansions.has(idx)


func is_lit_cell(cx: int, cy: int) -> bool:
	return is_lit(cx / 4, cy / 4)


func map_rect() -> Rect2:
	var half := TILE_W / 2 * map_tiles
	return Rect2(-half, 0, half * 2, TILE_H * map_tiles)


func lit_center() -> Vector2:
	var sum := Vector2.ZERO
	var n := 0
	for idx: int in lit_expansions:
		var ex := (idx % expansions_per_row) * expansion_tiles
		var ey := (idx / expansions_per_row) * expansion_tiles
		sum += tile_center(ex + (expansion_tiles - 1) * 0.5, ey + (expansion_tiles - 1) * 0.5)
		n += 1
	return sum / max(n, 1)
