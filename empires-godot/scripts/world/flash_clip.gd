class_name FlashClip
extends Node2D

# plays a flash timeline exported by tools/swf_timeline.py: lib = {"images", "clips", "baked"}.
# a clip's frames are display lists [depth, cid, a, b, c, d, tx, ty, alpha, blend]; each depth is a holder
# node following that matrix. nested clips run their own playhead (flash MovieClip semantics), baked
# morph loops cross-fade sampled frames.

const FPS := 30.0

var lib: Dictionary
var cid: String
var fps := FPS   # root playhead rate (MovieController can drive a clip slower, e.g. TutorialArrow at 15)
var once := false   # FireAndForgetAnimation: play the root timeline once, then free
signal finished
var _frames: Array = []
var _t := 0.0
var _frame := -1
var _holders: Dictionary = {}   # depth -> {"cid", "node"}
# baked
var _baked: Dictionary = {}
var _a: Sprite2D
var _b: Sprite2D
static var _tex: Dictionary = {}
# darken pair (sea waves): two baked layers, the second in darken mode, drawn as min(a, b) in one shader
var _pair: Sprite2D
var _pa: Dictionary
var _pb: Dictionary


static func make(p_lib: Dictionary, p_cid: String) -> Node2D:
	if p_lib.images.has(p_cid):
		var e: Dictionary = p_lib.images[p_cid]
		var s := Sprite2D.new()
		s.centered = false
		s.texture = tex(e.tex)
		s.position = Vector2(e.pos[0], e.pos[1])
		s.scale = Vector2(e.size[0], e.size[1]) / s.texture.get_size()
		return s
	if p_lib.clips.has(p_cid) or p_lib.baked.has(p_cid):
		var c := FlashClip.new()
		c.lib = p_lib
		c.cid = p_cid
		return c
	return Node2D.new()


static func tex(path: String) -> Texture2D:
	if not _tex.has(path):
		_tex[path] = load(path)
	return _tex[path]


func _ready() -> void:
	if lib.baked.has(cid):
		_baked = lib.baked[cid]
		for i in 2:
			var s := Sprite2D.new()
			s.centered = false
			s.position = Vector2(_baked.pos[0], _baked.pos[1])
			s.use_parent_material = use_parent_material
			add_child(s)
			if i == 0:
				_a = s
			else:
				_b = s
		_show_baked()
	else:
		_frames = lib.clips[cid]
		if _is_darken_pair():
			_build_pair()
			return
		_goto(0)


func _process(delta: float) -> void:
	_t += delta
	if _pair:
		_update_pair()
		return
	if not _baked.is_empty():
		_show_baked()
	elif _frames.size() > 1 or once:
		var raw := int(_t * fps)
		if once and raw >= _frames.size():
			finished.emit()
			queue_free()
			return
		var f := raw % _frames.size()
		if f != _frame:
			_goto(f)


# CombatBackgroundDefault sea: clip 55 = waves 51 + waves 54 (darken), scrolling at different speeds; flash
# composites min(51, 54) and screens the result over the blue base (parent blend 4). Godot has no group
# composite on gl_compatibility, so one sprite computes min() of both baked layers and screens it.
const _PAIR := """
shader_type canvas_item;
render_mode blend_premul_alpha;
uniform sampler2D a2;
uniform sampler2D b1;
uniform sampler2D b2;
uniform float ma;
uniform float mb;
uniform vec4 ra;
uniform vec4 rb;
void fragment() {
	vec4 A = mix(texture(TEXTURE, UV), texture(a2, UV), ma);
	vec2 p = ra.xy + UV * ra.zw;
	vec2 ub = (p - rb.xy) / rb.zw;
	vec4 B = vec4(0.0);
	if (ub.x >= 0.0 && ub.y >= 0.0 && ub.x <= 1.0 && ub.y <= 1.0) {
		B = mix(texture(b1, ub), texture(b2, ub), mb);
	}
	vec3 c = min(A.rgb * A.a, B.rgb * B.a);
	float l = dot(c, vec3(0.299, 0.587, 0.114)) * COLOR.a;
	COLOR = vec4(c * COLOR.a, l);
}
"""


func _is_darken_pair() -> bool:
	if _frames.is_empty():
		return false
	for f: Array in _frames:
		if f.size() != 2 or int(f[1][9]) != 6 or not lib.baked.has(f[0][1]) or not lib.baked.has(f[1][1]):
			return false
	return true


func _build_pair() -> void:
	_pa = lib.baked[_frames[0][0][1]]
	_pb = lib.baked[_frames[0][1][1]]
	_pair = Sprite2D.new()
	_pair.centered = false
	_pair.set_meta("own_material", true)
	var sh := Shader.new()
	sh.code = _PAIR
	var mat := ShaderMaterial.new()
	mat.shader = sh
	_pair.material = mat
	_pair.use_parent_material = false
	add_child(_pair)
	_update_pair()


func _baked_state(b: Dictionary) -> Array:
	var n: int = b.frames.size()
	var p: float = _t * float(b.fps)
	var i := int(p) % n
	return [tex(b.frames[i]), tex(b.frames[(i + 1) % n]), p - floorf(p)]


func _update_pair() -> void:
	var f: Array = _frames[int(_t * fps) % _frames.size()]
	var a := _baked_state(_pa)
	var b := _baked_state(_pb)
	var ra := Rect2(Vector2(_pa.pos[0], _pa.pos[1]) + Vector2(f[0][6], f[0][7]), Vector2(_pa.size[0], _pa.size[1]))
	var rb := Rect2(Vector2(_pb.pos[0], _pb.pos[1]) + Vector2(f[1][6], f[1][7]), Vector2(_pb.size[0], _pb.size[1]))
	_pair.texture = a[0]
	_pair.position = ra.position
	_pair.scale = ra.size / (a[0] as Texture2D).get_size()
	var m := _pair.material as ShaderMaterial
	m.set_shader_parameter("a2", a[1])
	m.set_shader_parameter("ma", a[2])
	m.set_shader_parameter("b1", b[0])
	m.set_shader_parameter("b2", b[1])
	m.set_shader_parameter("mb", b[2])
	m.set_shader_parameter("ra", Vector4(ra.position.x, ra.position.y, ra.size.x, ra.size.y))
	m.set_shader_parameter("rb", Vector4(rb.position.x, rb.position.y, rb.size.x, rb.size.y))


func _show_baked() -> void:
	var n: int = _baked.frames.size()
	var p: float = _t * float(_baked.fps)
	var i := int(p) % n
	var tex_a := tex(_baked.frames[i])
	_a.texture = tex_a
	_b.texture = tex(_baked.frames[(i + 1) % n])
	var k := Vector2(_baked.size[0], _baked.size[1]) / tex_a.get_size()
	_a.scale = k
	_b.scale = k
	_b.modulate.a = p - floorf(p)


func _goto(f: int) -> void:
	_frame = f
	var seen := {}
	for e: Array in _frames[f]:
		var depth: int = e[0]
		seen[depth] = true
		var h: Dictionary = _holders.get(depth, {})
		if h.is_empty() or h.cid != e[1]:
			if not h.is_empty():
				h.node.queue_free()
			var holder := Node2D.new()
			holder.z_index = 0
			holder.add_child(FlashClip.make(lib, e[1]))
			var inherit := use_parent_material   # inside a blended subtree: keep the subtree's blend
			if inherit:
				holder.use_parent_material = true
				holder.get_child(0).use_parent_material = true
			add_child(holder)
			h = {"cid": e[1], "node": holder}
			_holders[depth] = h
			_order()
			if not inherit:
				_blend(holder, int(e[9]))
		var node: Node2D = h.node
		node.transform = Transform2D(Vector2(e[2], e[3]), Vector2(e[4], e[5]), Vector2(e[6], e[7]))
		node.modulate.a = e[8]
	for depth in _holders.keys():
		if not seen.has(depth):
			_holders[depth].node.queue_free()
			_holders.erase(depth)


func _order() -> void:
	var ds := _holders.keys()
	ds.sort()
	for i in ds.size():
		move_child(_holders[ds[i]].node, i)


# flash blend modes: 4 screen per sprite with the premultiplied trick out = src + dst * (1 - lum(src))
# (exact for the grey wave / cloud layers), 3 multiply / 6 darken ~ multiply, 8 add, 9 subtract; the
# material covers the whole subtree like flash (nested modes inside it are dropped)
const _SCREEN := """
shader_type canvas_item;
render_mode blend_premul_alpha;
void fragment() {
	vec4 t = texture(TEXTURE, UV) * COLOR;
	float l = dot(t.rgb, vec3(0.299, 0.587, 0.114));
	COLOR = vec4(t.rgb * t.a, l * t.a);
}
"""
static var _screen_mat: ShaderMaterial


func _blend(n: Node2D, mode: int) -> void:
	var mat: Material = null
	if mode == 4:
		if _screen_mat == null:
			var sh := Shader.new()
			sh.code = _SCREEN
			_screen_mat = ShaderMaterial.new()
			_screen_mat.shader = sh
		mat = _screen_mat
	else:
		var m := {3: CanvasItemMaterial.BLEND_MODE_MUL, 6: CanvasItemMaterial.BLEND_MODE_MUL,
			8: CanvasItemMaterial.BLEND_MODE_ADD, 9: CanvasItemMaterial.BLEND_MODE_SUB}
		if not m.has(mode):
			return
		var cm := CanvasItemMaterial.new()
		cm.blend_mode = m[mode]
		mat = cm
	n.material = mat
	n.use_parent_material = false
	_inherit(n)


# every descendant draws with the holder's material (flash applies the blend to the subtree)
static func _inherit(n: Node) -> void:
	for c in n.get_children():
		if c is CanvasItem and not c.has_meta("own_material"):
			c.material = null
			c.use_parent_material = true
			_inherit(c)
