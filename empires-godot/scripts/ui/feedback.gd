class_name Feedback
extends RefCounted

# ui kit pieces seen all through the video:
#   float_text  "-1 Energy" / "+1 XP" / "+10 Coins" rising over the world (GenericFeedbackTextCentered)
#   toast       "Progress!" / "NEW TASK" banner sliding in on the left (new_task_arrow art)

const FONT := "res://art/hud/fonts/CCSmashEmbed.ttf"
const TOAST_ART := "res://art/hud/newtask_task_arrow_mc.png"
const COLORS := {"energy": Color("#ffd800"), "xp": Color("#7fd3ff"), "coins": Color("#ffd800"),
	"wood": Color("#ffffff"), "default": Color("#ffffff")}

static var _font: Font


static func font() -> Font:
	if _font == null:
		_font = load(FONT)
	return _font


static func float_text(parent: Node, world_pos: Vector2, text: String, kind := "default", size := 26) -> Label:
	var l := Label.new()
	l.text = text
	var ls := LabelSettings.new()
	ls.font = font()
	ls.font_size = size
	ls.font_color = COLORS.get(kind, COLORS.default)
	ls.outline_size = 6
	ls.outline_color = Color("#3a2200")
	l.label_settings = ls
	l.z_index = 100
	parent.add_child(l)
	l.position = world_pos - Vector2(l.get_minimum_size().x * 0.5, 0)
	var tw := l.create_tween()
	tw.set_parallel(true)
	tw.tween_property(l, "position:y", l.position.y - 70, 1.4).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	tw.tween_property(l, "modulate:a", 0.0, 0.5).set_delay(0.9)
	tw.chain().tween_callback(l.queue_free)
	return l


# banner on a CanvasLayer; slot stacks banners vertically like the original quest column
static func toast(layer: CanvasLayer, text: String, slot := 0, hold := 2.2, animate := true) -> Control:
	var root := Control.new()
	root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var art := TextureRect.new()
	art.texture = load(TOAST_ART)
	art.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	art.size = art.texture.get_size() * 0.5
	root.add_child(art)
	var l := Label.new()
	l.text = text
	var ls := LabelSettings.new()
	ls.font = font()
	ls.font_size = 18
	ls.font_color = Color("#4a2a00")
	l.label_settings = ls
	l.size = art.size
	l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	l.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	root.add_child(l)
	layer.add_child(root)
	var vp := layer.get_viewport().get_visible_rect().size
	var y := vp.y - 260.0 - slot * (art.size.y + 8)
	root.position = Vector2(-art.size.x, y)
	if not animate:
		return root
	var tw := root.create_tween()
	tw.tween_property(root, "position:x", 70.0, 0.35).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_interval(hold)
	tw.tween_property(root, "position:x", -art.size.x, 0.3)
	tw.tween_callback(root.queue_free)
	return root


# banner sliding out from behind a quest icon at screen y (QuestsUIItem new-task arrow), x = after the icon
static func toast_at(layer: CanvasLayer, text: String, y: float, x: float, hold := 2.2) -> Control:
	var root := toast(layer, text, 0, hold, false)
	var k := GameConfig.ui_scale(layer.get_viewport().get_visible_rect().size)
	root.scale = Vector2(k, k)
	var art: Control = root.get_child(0)
	root.position = Vector2(-art.size.x * k, y - art.size.y * k * 0.5)
	var tw := root.create_tween()
	tw.tween_property(root, "position:x", x, 0.35).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_interval(hold)
	tw.tween_property(root, "position:x", -art.size.x * k, 0.3)
	tw.tween_callback(root.queue_free)
	return root
