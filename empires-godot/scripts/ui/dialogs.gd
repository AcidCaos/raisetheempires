class_name Dialogs
extends CanvasLayer

# modal dialog stack: only the top dialog is shown (flash showed one popup at a time; the ones under it
# wait), light dim, pop-in tween, back button closes the top.

signal closed(id: String)

var stack: Array = []   # [{id, screen, dim}]


func _ready() -> void:
	layer = 25   # above the strategic map (15) and battle (20-22): victory and speech popups show over them


func open(id: String) -> UiScreen:
	var lay := UiScreen.load_layout(id)
	if lay.is_empty():
		push_error("no ui layout " + id)
		return null
	if not stack.is_empty():
		stack[-1].screen.visible = false
		stack[-1].dim.visible = false
	var dim := ColorRect.new()
	dim.color = Color(0, 0, 0, 0.0)   # flash popups have no dim (video 1:12, 1:27, 0:27); input blocker only
	dim.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	dim.mouse_filter = Control.MOUSE_FILTER_STOP
	add_child(dim)
	var scr := UiScreen.new()
	scr.build(lay)
	add_child(scr)
	_fit(scr)
	get_viewport().size_changed.connect(func(): _fit(scr))
	scr.action.connect(func(a, _src):
		if a == "close":
			close(scr))
	stack.append({"id": id, "screen": scr, "dim": dim})
	_pop_in(scr)
	Sfx.play("windowOpen")
	return scr


func _fit(scr: UiScreen) -> void:
	if not is_instance_valid(scr):
		return
	# flash popups are 1:1 stage px (PopupManager centres them); keep the video's proportions, shrink only to fit
	var vp := get_viewport().get_visible_rect().size
	var vr: Rect2 = scr.get_meta("visual") if scr.has_meta("visual") else scr.visual_rect()
	scr.set_meta("visual", vr)
	var k := minf(GameConfig.ui_scale(vp), minf(vp.y / vr.size.y, vp.x * 0.98 / vr.size.x))
	scr.pivot_offset = Vector2.ZERO
	scr.scale = Vector2(k, k)
	scr.set_meta("k", k)
	scr.position = (vp - vr.size * k) * 0.5 - vr.position * k


func _pop_in(scr: UiScreen) -> void:
	var k := scr.scale
	var vr: Rect2 = scr.get_meta("visual", Rect2(Vector2.ZERO, scr.size))
	scr.pivot_offset = vr.get_center()
	scr.position += vr.get_center() * k - scr.pivot_offset   # same centre with the pivot moved
	scr.scale = k * 0.82
	scr.modulate.a = 0.0
	var tw := scr.create_tween().set_parallel()
	tw.tween_property(scr, "scale", k, 0.22).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_property(scr, "modulate:a", 1.0, 0.12)


# move an open popup so its top-left lands on a screen point (anchored popups: strategic map prompt)
func place_at(scr: UiScreen, top_left: Vector2) -> void:
	var vp := get_viewport().get_visible_rect().size
	var k: float = scr.get_meta("k", scr.scale.x)
	var vr: Rect2 = scr.get_meta("visual", Rect2(Vector2.ZERO, scr.size))
	var tl := Vector2(clampf(top_left.x, 0.0, vp.x - vr.size.x * k), clampf(top_left.y, 0.0, vp.y - vr.size.y * k))
	# top_left is where the visible art's corner goes; position is the control origin under the pivot
	var piv := scr.pivot_offset
	scr.position = tl - piv - (vr.position - piv) * k


func close(scr: UiScreen = null) -> void:
	if stack.is_empty():
		return
	var idx := stack.size() - 1
	if scr:
		idx = stack.map(func(e): return e.screen).find(scr)
		if idx < 0:
			return
	var e: Dictionary = stack[idx]
	stack.remove_at(idx)
	e.dim.queue_free()
	e.screen.queue_free()
	if idx == stack.size() and not stack.is_empty():
		stack[-1].screen.visible = true
		stack[-1].dim.visible = true
	Sfx.play("windowClose")
	closed.emit(e.id)


func top_id() -> String:
	return stack[-1].id if not stack.is_empty() else ""


func handle_back() -> bool:
	if stack.is_empty():
		return false
	close()
	return true
