class_name ProgressBarFx
extends Node2D

# world-space tap action bar: core.entities.DynamicProgressBar over DynamicProgressBarClip art
# (data/ui/action_bar.json). The label is the next state's -actionMessage ("Clearing", "Pouring",
# "Finishing"); the bar is sized to the text (width = clamp(textWidth + 2 * progressBarWidthMargin,
# progressBarMinWidth, progressBarMaxWidth) = 18 / 80 / 300) and the fill grows over its -clientDuration.
# Flash drew it 1:1 on screen, so it keeps a constant screen size (ui scale / camera zoom).

signal finished

const MARGIN := 18.0
const MIN_W := 80.0
const MAX_W := 300.0

var label := ""
var duration := 2.0
var _zoom := 1.0
var _t := 0.0
var _fill: Control
var _w := 80.0


func _init(p_label: String, p_duration: float, p_zoom_inv: float) -> void:
	label = p_label
	duration = maxf(p_duration, 0.05)
	_zoom = p_zoom_inv
	z_index = 90


func _ready() -> void:
	var lay := UiScreen.load_layout("action_bar")
	var bar_it := {}
	var lbl_it := {}
	var bg_it := {}
	for it: Dictionary in lay.get("items", []):
		match it.get("path", ""):
			"bar": bar_it = it
			"label_tf": lbl_it = it
			"": bg_it = it
	var root := Control.new()
	root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(root)
	# label first: its width sizes the bar
	var l := Label.new()
	var ls := LabelSettings.new()
	if lbl_it.has("font"):
		ls.font = load(lbl_it.font)
	ls.font_size = int(lbl_it.get("font_size", 12))
	ls.font_color = Color(lbl_it.get("color", "#ffffff"))
	if lbl_it.get("outline", 0):
		ls.outline_size = int(lbl_it.outline) * 2
		ls.outline_color = Color(lbl_it.get("outline_color", "#000000"))
	l.label_settings = ls
	l.text = label
	var tw := (ls.font if ls.font else ThemeDB.fallback_font).get_string_size(label, HORIZONTAL_ALIGNMENT_LEFT, -1, ls.font_size).x
	_w = clampf(tw + MARGIN * 2.0, MIN_W, MAX_W)
	var bar_h: float = bar_it.size[1] if not bar_it.is_empty() else 18.0
	var bar_pos := Vector2(-_w * 0.5, 0)
	# background caps (bgl/bgr) stretch with the bar: nine-patch of the clip's background
	if not bg_it.is_empty():
		var tex: Texture2D = load(bg_it.tex)
		var used := tex.get_image().get_used_rect()
		var k := Vector2(bg_it.size[0], bg_it.size[1]) / tex.get_size()   # texture px -> layout px
		var at := AtlasTexture.new()
		at.atlas = tex
		at.region = Rect2(used)
		var np := NinePatchRect.new()
		np.texture = at
		var m := int(used.size.y * 0.45)
		np.patch_margin_left = m
		np.patch_margin_right = m
		np.patch_margin_top = int(used.size.y * 0.3)
		np.patch_margin_bottom = int(used.size.y * 0.3)
		np.mouse_filter = Control.MOUSE_FILTER_IGNORE
		var lay_bar := Vector2(bar_it.pos[0], bar_it.pos[1]) if not bar_it.is_empty() else Vector2.ZERO
		var lay_bg_tl := Vector2(bg_it.pos[0], bg_it.pos[1]) + Vector2(used.position) * k
		var pad_l := lay_bar.x - lay_bg_tl.x   # cap overhang left of the fill
		var bar_w0: float = bar_it.size[0] if not bar_it.is_empty() else 160.0
		var pad_r := (lay_bg_tl.x + used.size.x * k.x) - (lay_bar.x + bar_w0)
		np.scale = k
		np.size = Vector2((_w + pad_l + pad_r) / k.x, used.size.y)
		np.position = bar_pos + Vector2(-pad_l, lay_bg_tl.y - lay_bar.y)
		root.add_child(np)
	# fill under a rounded mask (drawRoundRect(0, 0, w, h, 8))
	var mask := Panel.new()
	var sb := StyleBoxFlat.new()
	sb.bg_color = Color.WHITE
	sb.set_corner_radius_all(4)
	mask.add_theme_stylebox_override("panel", sb)
	mask.clip_children = CanvasItem.CLIP_CHILDREN_ONLY
	mask.position = bar_pos
	mask.size = Vector2(_w, bar_h)
	mask.mouse_filter = Control.MOUSE_FILTER_IGNORE
	root.add_child(mask)
	var fill := TextureRect.new()
	if not bar_it.is_empty():
		fill.texture = load(bar_it.tex)
	fill.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	fill.stretch_mode = TextureRect.STRETCH_SCALE
	fill.size = Vector2(0, bar_h)
	fill.mouse_filter = Control.MOUSE_FILTER_IGNORE
	mask.add_child(fill)
	_fill = fill
	l.position = bar_pos + Vector2(0, (lbl_it.pos[1] - bar_it.pos[1]) if not bar_it.is_empty() and not lbl_it.is_empty() else 0.0)
	l.size = Vector2(_w, bar_h)
	l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	l.mouse_filter = Control.MOUSE_FILTER_IGNORE
	root.add_child(l)
	root.position = Vector2(0, -bar_h)
	_rescale()


func _rescale() -> void:
	var vp := get_viewport().get_visible_rect().size
	scale = Vector2.ONE * GameConfig.ui_scale(vp) * _zoom


func _process(delta: float) -> void:
	_t += delta
	if _fill:
		_fill.size.x = _w * clampf(_t / duration, 0.0, 1.0)
	if _t >= duration:
		set_process(false)
		finished.emit()
		queue_free()
