class_name AssetBrowser
extends Node2D

# debug viewer: one item visual at a time with its footprint grid and anchor.
# start with:  Godot --path empires-godot -- --asset-browser [item key]
# keys: left/right (or tap the screen halves) cycle items, up/down zoom.

var objects: IslandObjects
var keys: Array = []
var index := 0
var _current: Node2D
var _label: Label
var _camera: Camera2D


func build(island: Dictionary, start_key := "") -> void:
	objects = IslandObjects.new()
	objects.setup(island)
	add_child(objects)
	keys = objects.visuals.keys()
	keys.sort()
	index = maxi(0, keys.find(start_key))

	_camera = Camera2D.new()
	_camera.zoom = Vector2(2, 2)
	_camera.position = Vector2(0, 40)
	add_child(_camera)
	_camera.make_current()

	var ui := CanvasLayer.new()
	add_child(ui)
	_label = Label.new()
	_label.position = Vector2(16, 16)
	_label.add_theme_font_size_override("font_size", 18)
	ui.add_child(_label)
	_show()


func _show() -> void:
	if _current:
		_current.queue_free()
	if keys.is_empty():
		_label.text = "no visuals"
		return
	var key: String = keys[index]
	var v: Dictionary = objects.visuals[key]
	_current = objects.make_object(v, 0, 0)
	objects.add_child(_current)
	queue_redraw()
	_label.text = "%d/%d  %s  code=%s  size=%dx%d  offset=%s\n%s%s" % [
		index + 1, keys.size(), key, v.get("code"), v.size[0], v.size[1], v.offset,
		v.get("texture", "-"), "" if v.get("anims", []).is_empty() else "  anims=%d" % v.anims.size()]


func _draw() -> void:
	if keys.is_empty():
		return
	var v: Dictionary = objects.visuals[keys[index]]
	for x in range(-3, 6):
		draw_line(Iso.cell_to_screen(x, -3), Iso.cell_to_screen(x, 5), Color(1, 1, 1, 0.15))
	for y in range(-3, 6):
		draw_line(Iso.cell_to_screen(-3, y), Iso.cell_to_screen(5, y), Color(1, 1, 1, 0.15))
	var fp := Iso.footprint(v.size[0], v.size[1])
	fp.append(fp[0])
	draw_polyline(fp, Color(0.2, 1, 0.3), 2.0)
	draw_circle(Vector2.ZERO, 3, Color.RED)


func _unhandled_input(event: InputEvent) -> void:
	var step := 0
	if event is InputEventKey and event.pressed:
		match event.keycode:
			KEY_RIGHT: step = 1
			KEY_LEFT: step = -1
			KEY_UP: _camera.zoom *= 1.25
			KEY_DOWN: _camera.zoom /= 1.25
	elif event is InputEventScreenTouch and event.pressed:
		step = 1 if event.position.x > get_viewport_rect().size.x * 0.5 else -1
	if step != 0 and not keys.is_empty():
		index = posmod(index + step, keys.size())
		_show()
