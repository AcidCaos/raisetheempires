class_name UiScreen
extends Control

# a dialog/screen built from data/ui/<id>.json (tools/ui_export.py). every label, button, part and
# slot is addressable by its flash instance path, so game code fills screens without knowing art.

signal action(id: String, source: UiScreen)

var layout: Dictionary = {}
var nodes: Dictionary = {}          # path -> Control
var templates: Dictionary = {}
static var _fonts: Dictionary = {}
static var _textures: Dictionary = {}


static func load_layout(id: String) -> Dictionary:
	var v: Variant = SimUtil.load_json("res://data/ui/%s.json" % id)
	return v if v is Dictionary else {}


func build(p_layout: Dictionary, items_key := "items") -> UiScreen:
	layout = p_layout
	templates = layout.get("templates", {})
	mouse_filter = Control.MOUSE_FILTER_STOP
	if layout.has("size"):
		size = Vector2(layout.size[0], layout.size[1])
		custom_minimum_size = size
	for it: Dictionary in layout.get(items_key, []):
		_add_item(it)
	return self


func _add_item(it: Dictionary) -> void:
	var pos := Vector2(it.pos[0], it.pos[1])
	var sz := Vector2(it.size[0], it.size[1])
	var n: Control
	match it.type:
		"image", "part":
			var tr := TextureRect.new()
			tr.texture = _tex(it.tex)
			tr.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
			tr.stretch_mode = TextureRect.STRETCH_SCALE
			tr.mouse_filter = Control.MOUSE_FILTER_IGNORE
			n = tr
		"button":
			var b := TextureButton.new()
			b.texture_normal = _tex(it.tex)
			b.ignore_texture_size = true
			b.stretch_mode = TextureButton.STRETCH_SCALE
			b.texture_click_mask = _mask(it.tex)   # flash hit area = the art's visible pixels (overlapping tabs)
			var id: String = it.action
			b.pressed.connect(func():
				Sfx.play("buttonClick")
				action.emit(id, self))
			b.button_down.connect(func(): b.modulate = Color(0.85, 0.85, 0.85))
			b.button_up.connect(func(): b.modulate = Color.WHITE)
			n = b
		"slot":
			var tr := TextureRect.new()
			tr.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
			tr.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
			tr.mouse_filter = Control.MOUSE_FILTER_IGNORE
			n = tr
		"label":
			n = _label(it)
		_:
			return
	if sz.x < 0.0:   # mirrored placement (scaleX -1, e.g. the right paging arrows): flip the art
		pos.x += sz.x
		sz.x = -sz.x
		if n is TextureRect:
			(n as TextureRect).flip_h = true
		elif n is TextureButton:
			(n as TextureButton).flip_h = true
	n.position = pos
	n.size = sz
	if it.has("rotation"):
		n.rotation_degrees = it.rotation
	if it.has("color_matrix"):   # flash ColorMatrixFilter (rows R G B A, 5 terms, offsets in 0-255)
		n.material = _color_matrix(it.color_matrix)
	if it.has("clip"):   # under a flash mask layer: clip to the mask's rect
		var c: Array = it.clip
		var holder := Control.new()
		holder.clip_contents = true
		holder.mouse_filter = Control.MOUSE_FILTER_IGNORE
		holder.position = Vector2(c[0], c[1])
		holder.size = Vector2(c[2], c[3])
		add_child(holder)
		n.position -= holder.position
		holder.add_child(n)
	else:
		add_child(n)
	if it.has("path"):
		nodes[it.path] = n
		if "/#" in str(it.path):   # unnamed (masked) flash layers do not count for the popup bounds
			n.set_meta("no_visual", true)
		if it.has("states"):
			n.set_meta("states", it.states)


func _label(it: Dictionary) -> Label:
	var l := Label.new()
	l.text = it.get("text", "")
	var ls := LabelSettings.new()
	if it.has("font"):
		ls.font = _font(it.font)
	ls.font_size = int(round(float(it.get("font_size", 12))))
	ls.font_color = Color(it.get("color", "#ffffff"))
	# flash GlowFilter(blur 2, strength 10-20, 3 passes) saturates into a ~2 px solid ring at 1:1;
	# a second filter rings outside the first (drawn as a zero-offset shadow outline)
	if it.get("outline", 0):
		ls.outline_size = int(it.outline) * 4
		ls.outline_color = Color(it.get("outline_color", "#000000"))
		if it.get("outline2", 0):
			ls.add_stacked_outline()
			ls.set_stacked_outline_size(0, int(it.outline2) * 4)
			ls.set_stacked_outline_color(0, Color(it.get("outline2_color", "#000000")))
	l.label_settings = ls
	l.horizontal_alignment = {"left": HORIZONTAL_ALIGNMENT_LEFT, "right": HORIZONTAL_ALIGNMENT_RIGHT,
		"center": HORIZONTAL_ALIGNMENT_CENTER}.get(it.get("align", "left"), HORIZONTAL_ALIGNMENT_LEFT)
	l.vertical_alignment = VERTICAL_ALIGNMENT_TOP
	if it.get("multiline", false):
		l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	l.clip_text = false
	l.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return l


static var _masks: Dictionary = {}


static func _mask(path: String) -> BitMap:
	if not _masks.has(path):
		var t := _tex(path)
		var img := t.get_image() if t else null
		if img == null:
			_masks[path] = null
		else:
			if img.is_compressed():
				img.decompress()
			var bm := BitMap.new()
			bm.create_from_image_alpha(img, 0.05)
			_masks[path] = bm if bm.get_true_bit_count() > 0 else null   # blank art: plain rect hit area
	return _masks[path]


static func _tex(path: String) -> Texture2D:
	if not _textures.has(path):
		_textures[path] = load(path)
	return _textures[path]


static func _font(path: String) -> Font:
	if not _fonts.has(path):
		_fonts[path] = load(path)
	return _fonts[path]


# ------------------------------------------------------------------ api

static var _used: Dictionary = {}   # texture path -> used (non-transparent) rect in texture px


# bounds of the visible art (transparent margins of the flattened background ignored): popups centre on it
func visual_rect() -> Rect2:
	var r := Rect2()
	for c in get_children():
		var t: Texture2D = null
		if (c as Control).has_meta("no_visual"):
			continue
		if c is TextureRect and c.visible:
			t = (c as TextureRect).texture
		elif c is TextureButton and c.visible:
			t = (c as TextureButton).texture_normal
		if t == null or (c as Control).size == Vector2.ZERO:
			continue
		var key := t.resource_path
		if not _used.has(key):
			var img := t.get_image()
			_used[key] = Rect2(img.get_used_rect()) if img else Rect2(Vector2.ZERO, t.get_size())
		var u: Rect2 = _used[key]
		var k: Vector2 = (c as Control).size / t.get_size()
		var b := Rect2((c as Control).position + u.position * k, u.size * k)
		r = b if r.size == Vector2.ZERO else r.merge(b)
	return r if r.size != Vector2.ZERO else Rect2(Vector2.ZERO, size)

func set_text(path: String, text: String) -> void:
	var n: Variant = nodes.get(path)
	if n is Label:
		n.text = text


# hides/shows a node and everything under its path (labels inside a part, etc.)
func show_path(path: String, visible_flag: bool) -> void:
	for p: String in nodes:
		if p == path or p.begins_with(path + "/"):
			nodes[p].visible = visible_flag


# UILoader slots: the exporter only knows a 100x100 placeholder box (component sizes are not in the matrix),
# and flash never blew small icons up: a smaller image keeps its own size (centred), a bigger one is fitted
func set_slot(path: String, texture: Texture2D) -> void:
	var n: Variant = nodes.get(path)
	if n is TextureRect:
		n.texture = texture
		if texture and (n as TextureRect).stretch_mode != TextureRect.STRETCH_KEEP:
			var small: bool = texture.get_width() <= n.size.x and texture.get_height() <= n.size.y
			n.stretch_mode = TextureRect.STRETCH_KEEP_CENTERED if small else TextureRect.STRETCH_KEEP_ASPECT_CENTERED


static var _cm_shader: Shader


static func _color_matrix(m: Array) -> ShaderMaterial:
	if _cm_shader == null:
		_cm_shader = Shader.new()
		_cm_shader.code = """
shader_type canvas_item;
uniform mat4 cm;
uniform vec4 off;
void fragment() {
	vec4 c = texture(TEXTURE, UV);
	COLOR = clamp(cm * c + off, 0.0, 1.0) * vec4(1.0, 1.0, 1.0, COLOR.a);
}
"""
	var mat := ShaderMaterial.new()
	mat.shader = _cm_shader
	# godot mat4 is column-major: column j = input channel j's contribution to (R', G', B', A')
	var cols: Array[Vector4] = []
	for j in 4:
		cols.append(Vector4(m[j], m[5 + j], m[10 + j], m[15 + j]))
	mat.set_shader_parameter("cm", Projection(cols[0], cols[1], cols[2], cols[3]))
	mat.set_shader_parameter("off", Vector4(m[4], m[9], m[14], m[19]) / 255.0)
	return mat


static var _gray: ShaderMaterial


# disabled flash buttons are drawn desaturated (ZGameUtils.disableButton greyscale ColorMatrixFilter)
static func set_gray(c: CanvasItem, on: bool) -> void:
	if _gray == null:
		var sh := Shader.new()
		sh.code = "shader_type canvas_item;
void fragment() {
	vec4 t = texture(TEXTURE, UV) * COLOR;
	float l = dot(t.rgb, vec3(0.299, 0.587, 0.114));
	COLOR = vec4(vec3(l), t.a);
}
"
		_gray = ShaderMaterial.new()
		_gray.shader = sh
	c.material = _gray if on else null


# MovieClip.gotoAndStop for a part exported with "states": swap texture, position and size to that frame
func goto_frame(path: String, frame: int) -> void:
	var n: Variant = nodes.get(path)
	if not (n is Control) or not (n as Control).has_meta("states"):
		return
	var st: Dictionary = (n as Control).get_meta("states")
	var off: Vector2 = (n.get_parent() as Control).position if n.get_parent() != self else Vector2.ZERO   # mask holder
	if not (n as Control).has_meta("frame1"):
		var t: Texture2D = (n as TextureRect).texture if n is TextureRect else (n as TextureButton).texture_normal
		(n as Control).set_meta("frame1", {"tex": t.resource_path, "pos": [n.position.x + off.x, n.position.y + off.y], "size": [n.size.x, n.size.y]})
	var e: Dictionary = st.get(str(frame), (n as Control).get_meta("frame1"))
	var tex := _tex(e.tex)
	if n is TextureRect:
		(n as TextureRect).texture = tex
	else:
		(n as TextureButton).texture_normal = tex
	n.position = Vector2(e.pos[0], e.pos[1]) - off
	n.size = Vector2(e.size[0], e.size[1])


func button(path: String) -> TextureButton:
	return nodes.get(path) as TextureButton


func instantiate(template: String, pos: Vector2, scale_v := Vector2.ONE) -> UiScreen:
	var t: Dictionary = templates.get(template, {})
	var child := UiScreen.new()
	child.build({"items": t.get("items", [])})
	child.position = pos
	child.scale = scale_v
	child.action.connect(func(id, src): action.emit(id, src))
	add_child(child)
	return child


# template instances placed in the art (e.g. level-up unlock slots); returns them in order
func instances(template: String) -> Array:
	return templates.get(template, {}).get("instances", [])
