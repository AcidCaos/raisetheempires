class_name IslandObjects
extends Node2D

# port of entity.BuildingEntity + IsoSpriteRenderer + AnimationComponent placement.
# each object is a Node2D at the front corner of its footprint so y-sort draws back to front.

const DARK := Color(170.0 / 255.0, 170.0 / 255.0, 170.0 / 255.0)  # ZGameUtils.ExpansionTransform

var visuals: Dictionary = {}
var anim_defs: Dictionary = {}
var _textures: Dictionary = {}
var _frames: Dictionary = {}


func setup(island: Dictionary) -> void:
	visuals = island.get("visuals", {})
	anim_defs = island.get("animations", {})


func build(island: Dictionary, terrain: IslandTerrain) -> void:
	setup(island)
	y_sort_enabled = true
	for o: Array in island.get("objects", []):
		var cx := int(o[1])
		var cy := int(o[2])
		var node := make_object(visuals[o[0]], cx, cy)
		if terrain and not terrain.is_lit_cell(cx, cy):
			node.modulate = DARK
		add_child(node)


func make_object(v: Dictionary, cx: int, cy: int) -> Node2D:
	var sx: int = v.size[0]
	var sy: int = v.size[1]
	var node := Node2D.new()
	node.position = Iso.cell_to_screen(cx + sx, cy + sy)
	var origin := Iso.cell_to_screen(cx, cy) - node.position
	var image_tl := origin
	if v.get("texture"):
		var tex := _texture(v.texture)
		image_tl = origin + Iso.image_top_left(tex.get_size(), sy, Vector2(v.offset[0], v.offset[1]))
		var s := Sprite2D.new()
		s.texture = tex
		s.centered = false
		s.position = image_tl
		node.add_child(s)
	var wake: Dictionary = v.get("wake", {}) if v.get("wake") is Dictionary else {}
	if not wake.is_empty() and anim_defs.has(wake.name):   # ship wake ripples, under the hull
		var wd: Dictionary = anim_defs[wake.name]
		var ws := AnimatedSprite2D.new()
		ws.sprite_frames = _sprite_frames(wake.name)
		ws.centered = false
		ws.position = image_tl + Vector2(wake.anchor[0] - wd.root[0], wake.anchor[1] - wd.root[1])
		ws.play("default")
		node.add_child(ws)
		node.move_child(ws, 0)
	for a: Dictionary in v.get("anims", []):
		var def: Dictionary = anim_defs[a.name]
		var spr := AnimatedSprite2D.new()
		spr.sprite_frames = _sprite_frames(a.name)
		spr.centered = false
		spr.position = image_tl + Vector2(a.anchor[0] - def.root[0], a.anchor[1] - def.root[1])
		spr.play("default")
		spr.frame = randi() % int(def.frames)
		node.add_child(spr)
	return node


func _texture(path: String) -> Texture2D:
	if not _textures.has(path):
		_textures[path] = load(path)
	return _textures[path]


# FixedSizeDivider.getFrameArea: frames are laid out row-major, cols = floor(sheet width / frame width)
func _sprite_frames(name: String) -> SpriteFrames:
	if _frames.has(name):
		return _frames[name]
	var def: Dictionary = anim_defs[name]
	var sheet := _texture(def.sheet)
	var fw: int = def.frame_size[0]
	var fh: int = def.frame_size[1]
	var cols := maxi(1, sheet.get_width() / fw)
	var sf := SpriteFrames.new()
	sf.set_animation_speed("default", def.fps)
	sf.set_animation_loop("default", true)
	for i in int(def.frames):
		var at := AtlasTexture.new()
		at.atlas = sheet
		at.region = Rect2((i % cols) * fw, (i / cols) * fh, fw, fh)
		sf.add_frame("default", at)
	_frames[name] = sf
	return sf
