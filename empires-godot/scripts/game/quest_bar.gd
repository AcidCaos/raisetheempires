class_name QuestBar
extends CanvasLayer

# left-side column of open quests (quest _buttonIcon), tap opens the quest dialog; new quests get a
# "NEW TASK" toast, progress gets "Progress!" (as in the video)

const MAX_ICONS := 6
const SPACING := 72.0   # gamesettings questIconSpacing
const ICON := 60.0      # _96 quest icons drawn at ~60 stage px (video 13:05)
var g: Game
var _box: VBoxContainer
var _known: Dictionary = {}       # quest name -> progress sum


func _init(game: Game) -> void:
	g = game
	layer = 2


func _ready() -> void:
	_box = VBoxContainer.new()
	add_child(_box)
	get_viewport().size_changed.connect(_layout)
	_layout()


func _k() -> float:
	return GameConfig.ui_scale(get_viewport().get_visible_rect().size)


func _layout() -> void:
	var vp := get_viewport().get_visible_rect().size
	var k := _k()
	_box.scale = Vector2(k, k)
	_box.position = Vector2(6 * k, vp.y * 0.30)
	_box.add_theme_constant_override("separation", int(SPACING - ICON))


func icon_screen_y(i: int) -> float:
	return _box.position.y + (i * SPACING + ICON * 0.5) * _k()


func refresh() -> void:
	if _box == null:
		return
	for c in _box.get_children():
		c.queue_free()
	var open := g.sim.quests.session_quests().filter(func(q): return not q.complete)
	var first := _known.is_empty()
	var shown := open.slice(0, MAX_ICONS)
	for i in shown.size():
		var q: Dictionary = shown[i]
		var total := 0
		for v: Variant in q.progress:
			total += int(v)
		if not first:   # banner beside that quest's icon (QuestIcon new / progress arrow)
			if not _known.has(q.name):
				Feedback.toast_at(g.dialogs, "NEW TASK", icon_screen_y(i), (ICON + 10) * _k())
			elif total > int(_known.get(q.name, 0)):
				Feedback.toast_at(g.dialogs, "Progress!", icon_screen_y(i), (ICON + 10) * _k())
	for q: Dictionary in open:
		var total := 0
		for v: Variant in q.progress:
			total += int(v)
		_known[q.name] = total
	for q: Dictionary in shown:
		var qd: Variant = GameData.quest(q.name)
		var b := TextureButton.new()
		b.texture_normal = GameUi.tex(Catalog.data.quest_icons.get(qd.get("_buttonIcon", "") if qd is Dictionary else "", ""))
		b.ignore_texture_size = true
		b.stretch_mode = TextureButton.STRETCH_KEEP_ASPECT_CENTERED
		b.custom_minimum_size = Vector2(ICON, ICON)
		var name: String = q.name
		b.pressed.connect(func():
			g.tut("task_click")
			g.ui.open_quest(name))
		_box.add_child(b)
