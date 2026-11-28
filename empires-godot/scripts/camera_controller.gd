class_name CameraController
extends Camera2D

# one-finger pan, pinch zoom, mouse drag/wheel for desktop testing.
# flash zoom levels (gamesettings -zoomValues) are converted to godot zoom via
# viewport height / 1080 so the same amount of island is visible as in the 1080p reference.

var min_zoom := 0.25
var max_zoom := 1.0
var bounds := Rect2()

var _touches: Dictionary = {}
var _pinch_dist := 0.0


func setup(cfg: Dictionary, map_bounds: Rect2, center: Vector2) -> void:
	min_zoom = cfg.min_zoom
	max_zoom = cfg.max_zoom
	bounds = map_bounds
	set_flash_zoom(cfg.zoom_values[cfg.zoom_default_index])
	position = center
	_clamp()


func flash_zoom() -> float:
	return zoom.x / _scale()


func set_flash_zoom(z: float) -> void:
	z = clampf(z, min_zoom, max_zoom)
	zoom = Vector2.ONE * z * _scale()
	_clamp()


func zoom_step(direction: int) -> void:
	set_flash_zoom(flash_zoom() * (2.0 if direction > 0 else 0.5))


func _scale() -> float:
	return get_viewport_rect().size.y / GameConfig.REFERENCE_HEIGHT


func _unhandled_input(event: InputEvent) -> void:
	if event is InputEventScreenTouch:
		if event.pressed:
			_touches[event.index] = event.position
		else:
			_touches.erase(event.index)
		_pinch_dist = _current_pinch_dist()
	elif event is InputEventScreenDrag:
		_touches[event.index] = event.position
		if _touches.size() == 1:
			position -= event.relative / zoom
			_clamp()
		elif _touches.size() >= 2:
			var d := _current_pinch_dist()
			if _pinch_dist > 0.0 and d > 0.0:
				_zoom_at(d / _pinch_dist, _pinch_mid())
			_pinch_dist = d
	elif event is InputEventMouseButton and event.pressed:
		if event.button_index == MOUSE_BUTTON_WHEEL_UP:
			_zoom_at(1.1, event.position)
		elif event.button_index == MOUSE_BUTTON_WHEEL_DOWN:
			_zoom_at(1.0 / 1.1, event.position)


func _zoom_at(factor: float, screen_point: Vector2) -> void:
	var before := _screen_to_world(screen_point)
	set_flash_zoom(flash_zoom() * factor)
	position += before - _screen_to_world(screen_point)
	_clamp()


func _screen_to_world(p: Vector2) -> Vector2:
	return get_canvas_transform().affine_inverse() * p


func _current_pinch_dist() -> float:
	if _touches.size() < 2:
		return 0.0
	var pts := _touches.values()
	return (pts[0] as Vector2).distance_to(pts[1])


func _pinch_mid() -> Vector2:
	var pts := _touches.values()
	return ((pts[0] as Vector2) + (pts[1] as Vector2)) * 0.5


func _clamp() -> void:
	if bounds.size == Vector2.ZERO:
		return
	var half := get_viewport_rect().size / zoom * 0.5
	var lo := bounds.position + half
	var hi := bounds.end - half
	position.x = clampf(position.x, minf(lo.x, bounds.get_center().x), maxf(hi.x, bounds.get_center().x))
	position.y = clampf(position.y, minf(lo.y, bounds.get_center().y), maxf(hi.y, bounds.get_center().y))
