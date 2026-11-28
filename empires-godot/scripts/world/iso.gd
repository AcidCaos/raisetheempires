class_name Iso
extends RefCounted

# as3isolib DefaultIsometricTransformation.spaceToScreen with space = cell * ZGlobal.cellSize:
#   screen.x = sx - sy, screen.y = (sx + sy) / 2 - z
# a cell's screen point is the top vertex of its diamond (matches IslandTerrain.tile_top_left).

const CELL := 64.0


static func cell_to_screen(x: float, y: float) -> Vector2:
	return Vector2(CELL * (x - y), CELL * 0.5 * (x + y))


static func screen_to_cell(p: Vector2) -> Vector2:
	var sy := p.y / (CELL * 0.5)
	var sx := p.x / CELL
	return Vector2((sy + sx) * 0.5, (sy - sx) * 0.5)


# IsoSpriteRenderer.updateDisplayObjectTransform: image top-left relative to the object origin
static func image_top_left(tex_size: Vector2, size_y: int, offset: Vector2) -> Vector2:
	return Vector2(-tex_size.x * 0.5 + offset.x, -tex_size.y + size_y * CELL + offset.y)


static func footprint(size_x: int, size_y: int) -> PackedVector2Array:
	return PackedVector2Array([
		cell_to_screen(0, 0), cell_to_screen(size_x, 0),
		cell_to_screen(size_x, size_y), cell_to_screen(0, size_y),
	])
