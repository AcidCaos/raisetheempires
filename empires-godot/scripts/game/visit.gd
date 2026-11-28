class_name Visit
extends RefCounted

# visiting NPC allies (WorldService.loadWorld / VisitorService.help): Steele's island etc.
# 5 visitor energy per visit; each tend pays the visitor reward (clearplant, tax, harvest_seed...).

var g: Game
var uid := ""
var energy := 0
var tended: Dictionary = {}
var _banner: CanvasLayer
var _energy_label: Label


func _init(game: Game) -> void:
	g = game


func active() -> bool:
	return uid != ""


func start(p_uid: String) -> void:
	if active():
		stop()
	var resp := g.backend.call_service("WorldService.loadWorld", [p_uid, 0, false])
	var info: Dictionary = resp.get("data", {})
	uid = p_uid
	energy = int(info.get("visitorEnergy", 5))
	tended.clear()
	Sfx.play("neighbor")
	var lit := []
	for i in 196:
		lit.append(i)
	var c: Dictionary = g.cfg.duplicate()
	c.starting_expansions = lit
	for ch in g.terrain.get_children():
		ch.queue_free()
	g.terrain.build(c)
	var island := {"roads": Game.road_cells(info.get("world", {}).get("roadData", [])),
		"road_tiles": GameConfig.island().get("road_tiles", {})}
	for ch in g.roads.get_children():
		ch.queue_free()
	g.roads.build(island, g.terrain)
	g.world.build_world(info.get("world", {}).get("objects", []), g.terrain, g.now())
	g.quest_bar.visible = false
	_build_banner(str(info.get("worldName", "Ally")))
	g.tut("world_loaded", p_uid)


func _build_banner(name: String) -> void:
	_banner = CanvasLayer.new()
	_banner.layer = 4
	g.add_child(_banner)
	var l := Label.new()
	l.text = "Visiting %s" % name
	l.add_theme_font_override("font", Feedback.font())
	l.add_theme_font_size_override("font_size", 30)
	l.add_theme_color_override("font_color", Color.WHITE)
	l.add_theme_color_override("font_outline_color", Color("#3a2200"))
	l.add_theme_constant_override("outline_size", 8)
	l.position = Vector2(20, 110)
	_banner.add_child(l)
	_energy_label = l.duplicate()
	_energy_label.add_theme_font_size_override("font_size", 24)
	_energy_label.position = Vector2(20, 150)
	_banner.add_child(_energy_label)
	_update_energy()
	var b := Button.new()
	b.text = "Return Home"
	b.add_theme_font_override("font", Feedback.font())
	b.add_theme_font_size_override("font_size", 24)
	b.custom_minimum_size = Vector2(220, 60)
	var vp := g.get_viewport().get_visible_rect().size
	b.position = Vector2(vp.x - 250, 110)
	b.pressed.connect(func():
		Sfx.play("buttonClick")
		stop())
	_banner.add_child(b)


func _update_energy() -> void:
	if _energy_label:
		_energy_label.text = "Visitor Energy: %d/5" % energy


static func tend_type(item: Dictionary) -> String:
	match item.get("-subtype", ""):
		"plant", "rock", "prop":
			return "clear"
		"residential":
			return "tax"
		"production":
			return "harvest"
	return "build"


func tap(obj: Dictionary) -> void:
	var k := SimUtil.s(obj.get("id"))
	if tended.has(k):
		return
	if energy <= 0:
		Feedback.toast(g.dialogs, "No more work can be done today", 0)
		return
	var item := GameData.item_by_name(obj.itemName)
	if not item.has("stateMachineValues"):
		return
	var tt := tend_type(item)
	energy -= 1
	tended[k] = true
	_update_energy()
	var anchor: Vector2 = g.world.node_of(obj.id).position - Vector2(0, 90) if g.world.node_of(obj.id) else g.camera.position
	var before := g.snapshot()
	g.backend.call_service("VisitorService.help", [uid, obj.id, tt])
	Sfx.play("treefall" if tt == "clear" and item.get("-subtype") == "plant" else ("rockclear" if tt == "clear" else "money"))
	g.after_change(before, anchor)
	var n := g.world.node_of(obj.id)
	if n:
		n.modulate = Color(1, 1, 1, 0.55)
	if energy == 0:
		Feedback.toast(g.dialogs, "No more work can be done today", 1)


func stop() -> void:
	uid = ""
	if _banner:
		_banner.queue_free()
		_banner = null
	Sfx.play("neighbor")
	g.quest_bar.visible = true
	g._apply_expansions()
	g.rebuild_world()
	g.refresh_hud()
	g.tut("return_home")
