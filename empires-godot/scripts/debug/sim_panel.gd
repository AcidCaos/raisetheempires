class_name SimPanel
extends Control

# desktop debug panel for the offline backend:  Godot --path empires-godot -- --sim-panel
# type a service name + JSON params, run it against the live sim, inspect the response and save.

var sim: Sim
var backend: Backend
var _service: LineEdit
var _params: TextEdit
var _out: TextEdit


func _ready() -> void:
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	sim = Sim.new(SaveSystem.load_session())
	backend = Backend.new(sim)
	var root := VBoxContainer.new()
	root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	root.offset_left = 12
	root.offset_top = 12
	root.offset_right = -12
	root.offset_bottom = -12
	add_child(root)

	var row := HBoxContainer.new()
	root.add_child(row)
	_service = LineEdit.new()
	_service.text = "UserService.initUser"
	_service.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.add_child(_service)
	for b: Array in [["Run", _run], ["Save", _save], ["New game", _new_game], ["Show save", _show_save]]:
		var btn := Button.new()
		btn.text = b[0]
		btn.pressed.connect(b[1])
		row.add_child(btn)

	_params = TextEdit.new()
	_params.text = "[]"
	_params.custom_minimum_size.y = 90
	root.add_child(_params)
	_out = TextEdit.new()
	_out.editable = false
	_out.size_flags_vertical = Control.SIZE_EXPAND_FILL
	root.add_child(_out)
	_out.text = "save: %s\nquests open: %s" % ["loaded" if sim.session.has("user_object") else "none (run initUser)",
		sim.quests.session_quests().filter(func(q): return not q.complete).map(func(q): return q.name)]


func _run() -> void:
	var p: Variant = JSON.parse_string(_params.text)
	if not p is Array:
		_out.text = "params must be a JSON array"
		return
	var t0 := Time.get_ticks_usec()
	var resp := backend.call_service(_service.text.strip_edges(), SimUtil.normalize(p))
	_out.text = "%.1f ms\n%s" % [(Time.get_ticks_usec() - t0) / 1000.0, JSON.stringify(resp.get("metadata"), "  ")]
	if _service.text != "UserService.initUser":
		_out.text += "\n" + JSON.stringify(resp.get("data"), "  ").left(4000)


func _save() -> void:
	_out.text = "saved: %s" % SaveSystem.store(sim.session, SaveSystem.PATH, true)


func _new_game() -> void:
	sim.session = {}
	_service.text = "UserService.initUser"
	_run()


func _show_save() -> void:
	var p := sim.player()
	_out.text = "level %s xp %s cash %s energy %s/%s coins %s wood %s\nquests %s\nobjects %d" % [
		p.level, p.xp, p.cash, p.energy, p.energyMax, sim.world().resources.coins, sim.world().resources.wood,
		JSON.stringify(sim.quests.session_quests()), sim.world().objects.size()]
