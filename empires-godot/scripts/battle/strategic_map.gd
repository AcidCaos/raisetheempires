class_name StrategicMap
extends CanvasLayer

# M5 strategic map (StrategicMap_v3): chapter regions on the episode map, villain marker on the
# current chapter, battle prompt (BattlePromptV2 menu) -> pre-battle picker -> campaign battle.

const ROMAN := ["I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"]
const TYPE_NAME := {"army": "Army", "navy": "Navy", "air": "Air Force"}

var g: Game
var data: Dictionary
var map: Node2D
var chapters: Array = []        # ordered chapter codes from the campaign start
var regions: Dictionary = {}    # code -> Rect2 (map coords)
var _drag_from := Vector2.ZERO
var _dragging := false
var _moved := 0.0


func _init(game: Game) -> void:
	g = game
	layer = 15


func _ready() -> void:
	var d: Variant = SimUtil.load_json("res://data/battle.json")
	data = d.get("strategic", {}) if d is Dictionary else {}
	var bg := ColorRect.new()
	bg.color = Color("#1d4c78")
	bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(bg)
	map = Node2D.new()
	add_child(map)
	_chapter_order()
	_build()
	_fit()
	var home := Button.new()
	home.text = "Return Home"
	home.add_theme_font_override("font", Feedback.font())
	home.add_theme_font_size_override("font_size", 24)
	home.custom_minimum_size = Vector2(220, 60)
	var vp := get_viewport().get_visible_rect().size
	home.position = Vector2(vp.x - 240, vp.y - 80)
	home.pressed.connect(close)
	add_child(home)
	Sfx.play("windowOpen")


func _chapter_order() -> void:
	var camp: Dictionary = {}
	for c: Dictionary in SimUtil.simple_list(GameData.settings.campaigns.campaign):
		if c.get("-default") == "true":
			camp = c
	var code: String = camp.get("-startChapter", "C000")
	var guard := 0
	while code != "" and GameData.has_code(code) and guard < 60:
		chapters.append(code)
		code = GameData.item_by_code(code).get("-unlocks", "")
		guard += 1


func islands(code: String) -> Array:
	return SimUtil.simple_list(GameData.item_by_code(code).get("island", []))


func progress(code: String) -> int:
	var active: Dictionary = g.sim.world().campaign.active
	if not active.has(code):
		return 0
	return (int(active[code].status) & 4293918720) >> 20


func current_chapter() -> String:
	for c: String in chapters:
		if progress(c) < islands(c).size():
			return c
	return chapters[-1] if not chapters.is_empty() else ""


func _sprite(e: Variant) -> Sprite2D:
	if not e is Dictionary or e.is_empty():
		return null
	var s := Sprite2D.new()
	s.centered = false
	s.texture = load(e.tex)
	s.position = Vector2(e.pos[0], e.pos[1])
	s.scale = Vector2(e.size[0], e.size[1]) / s.texture.get_size()
	return s


func _build() -> void:
	for c in map.get_children():
		c.queue_free()
	var bgs := _sprite(data.get("background"))
	if bgs:
		map.add_child(bgs)
	for l: Dictionary in data.get("lines", []):
		var s := _sprite(l)
		if s:
			s.modulate = Color(1, 1, 1, 0.8)
			map.add_child(s)
	var cur := current_chapter()
	var reached := true
	for code: String in chapters:
		var e: Dictionary = data.get("maps", {}).get(code, {})
		if e.is_empty():
			continue
		var done := progress(code) >= islands(code).size()
		var st: Dictionary = e.states.get("done" if done else "normal", {})
		var s := _sprite(st)
		if s:
			if not reached:
				s.modulate = Color(0.45, 0.45, 0.45)
			map.add_child(s)
			regions[code] = Rect2(s.position, Vector2(st.size[0], st.size[1])).grow(10)
		if code == cur:
			reached = false
			_villain_marker(code, e)


var _marker: Sprite2D


func _villain_marker(code: String, e: Dictionary) -> void:
	var vcode: String = GameData.item_by_code(code).get("-villain", "")
	var v: Dictionary = Catalog.data.get("villains", {}).get(vcode, {})
	var at: Vector2 = Vector2(e.anchor[0], e.anchor[1]) if e.get("anchor") else (regions.get(code, Rect2()) as Rect2).get_center()
	if v.has("pick"):
		var s := Sprite2D.new()
		s.texture = load(v.pick)
		s.position = at - Vector2(0, 30)
		s.scale = Vector2(0.5, 0.5)
		map.add_child(s)
		_marker = s
		var tw := s.create_tween().set_loops()
		tw.tween_property(s, "position:y", s.position.y - 8, 0.6)
		tw.tween_property(s, "position:y", s.position.y, 0.6)


func _fit() -> void:
	var vp := get_viewport().get_visible_rect().size
	var k := vp.y / 640.0
	map.scale = Vector2(k, k)
	var cur := current_chapter()
	var focus: Vector2 = regions.get(cur, Rect2(Vector2(300, 400), Vector2.ZERO)).get_center()
	map.position = Vector2(vp.x * 0.5 - focus.x * k, 0)
	_clamp()


func _clamp() -> void:
	var vp := get_viewport().get_visible_rect().size
	var w := 1520.0 * map.scale.x
	map.position.x = clampf(map.position.x, minf(0.0, vp.x - w), 0.0)


func _unhandled_input(event: InputEvent) -> void:
	if not g.dialogs.stack.is_empty():
		return
	if event is InputEventScreenTouch:
		if event.pressed:
			_dragging = true
			_moved = 0.0
			_drag_from = event.position
		else:
			_dragging = false
			if _moved < 14.0:
				_tap(map.get_global_transform().affine_inverse() * event.position)
	elif event is InputEventScreenDrag and _dragging:
		map.position.x += event.relative.x
		_moved += event.relative.length()
		_clamp()


func _tap(mp: Vector2) -> void:
	for code: String in regions:
		if regions[code].has_point(mp):
			if code == current_chapter():
				open_prompt(code)
			else:
				Feedback.toast(g.dialogs, "Battles Completed" if progress(code) >= islands(code).size() else "Locked", 0)
			return


# BattleSelectPopup (mastery variant, PU_battleSelect2.swf): chevron page per battle (beige done, blue current,
# grey locked), the villain's victory movie, battle name on the blue/red theatre card (blue player units vs the
# enemy fleet icons), three mastery tokens, Fight Now!
func open_prompt(code: String) -> void:
	var idx := progress(code)
	g.tut("island_click", idx)
	_select_scr = g.dialogs.open("battle_select")
	if _select_scr == null:
		return
	_select_code = code
	var scr := _select_scr
	var vcode: String = GameData.item_by_code(code).get("-villain", "")
	scr.set_text("title0_tf", Catalog.t(vcode + "_map", Catalog.t(GameData.item_by_code(code).get("-title", code))) + " " + ROMAN[0])
	scr.set_text("name_tf", Catalog.villain_name(vcode, ""))
	scr.set_text("enemyUnits_tf", "")
	scr.set_text("theater_dialog/theater_info/vs_tf", Catalog.t("BattleSelect_Vs", "vs"))
	_victory_clip(scr, vcode)
	scr.action.connect(_on_select_action.bind(scr, code))
	for k in 9:   # each chevron selects its battle
		var pb: Variant = scr.nodes.get("pageButtons/odd/page%d" % (k + 1))
		if pb is TextureButton:
			(pb as TextureButton).pressed.connect(func():
				if (pb as Control).has_meta("page"):
					_load_battle(scr, code, int((pb as Control).get_meta("page"))))
	_load_battle(scr, code, idx)


func _on_select_action(a: String, _src: UiScreen, scr: UiScreen, code: String) -> void:
	var i: int = scr.get_meta("idx")
	if a == "fight":
		if i != progress(code):
			return
		g.dialogs.close(scr)
		var isl: Dictionary = islands(code)[i]
		add_child(PreBattle.new(g, code, i, isl, _fleet_units(isl.get("fleet"))))
	elif a == "prev":
		_load_battle(scr, code, maxi(0, i - 1))
	elif a == "next":
		_load_battle(scr, code, mini(islands(code).size() - 1, i + 1))


var _select_scr: UiScreen
var _select_code := ""


# theater_info's ray layers (#19 / #22) are masked to the two theatre cards in flash (#25 mask)
func _mask_rays(scr: UiScreen) -> void:
	var area := Rect2()
	for p: String in scr.nodes:
		if p.contains("theaterCard") and p.ends_with("_mc") and p.contains("img_"):
			var n: Control = scr.nodes[p]
			var r := Rect2(n.position, n.size)
			area = r if area.size == Vector2.ZERO else area.merge(r)
	if area.size == Vector2.ZERO:
		return
	var clip := Control.new()
	clip.clip_contents = true
	clip.position = area.position
	clip.size = area.size
	clip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	clip.set_meta("no_visual", true)
	var first := -1
	for p in ["theater_dialog/theater_info/#19", "theater_dialog/theater_info/#22"]:
		var ray: Variant = scr.nodes.get(p)
		if ray is Control:
			if first < 0:
				first = (ray as Control).get_index()
			(ray as Control).reparent(clip, false)
			(ray as Control).position -= area.position
	if first < 0:
		clip.free()
		return
	scr.add_child(clip)
	scr.move_child(clip, first)


func _victory_clip(scr: UiScreen, vcode: String) -> void:
	var data: Variant = SimUtil.load_json("res://data/villain_victory.json")
	var v: Dictionary = data.get(vcode, {}) if data is Dictionary else {}
	var anchor: Control = scr.nodes.get("clipAnchor_mc")
	if v.is_empty() or anchor == null:
		return
	var spr := FlashClip.make(v.lib, "root")
	if spr is FlashClip:
		(spr as FlashClip).fps = float(v.fps)
	spr.position = anchor.position
	anchor.visible = false
	scr.add_child(spr)
	scr.move_child(spr, anchor.get_index())


func _load_battle(scr: UiScreen, code: String, i: int) -> void:
	scr.set_meta("idx", i)
	var isls := islands(code)
	var isl: Dictionary = isls[i]
	var cur := progress(code)
	scr.set_text("battleName_tf", Catalog.t("map_%s_%s_name" % [code, isl.get("-name", "")], ""))
	# title frame: 1 done (beige), 2 ready (blue), 3 locked (grey), 4 in progress (red)
	var done := i < cur
	var locked := i > cur
	scr.goto_frame("title_frame_mc", 1 if done else (3 if locked else 2))
	scr.set_text("orangeButton/generic_tf", Catalog.t("BattleSelect_Replay" if done else "BattleSelect_FightNow", "Fight Now!"))
	var fb: Variant = scr.nodes.get("orangeButton")
	if fb is CanvasItem:
		UiScreen.set_gray(fb, locked or done)
	# pages: the last numIslands of the 9 chevrons; frames (up) 1 beige done, 4 blue current, 7 locked
	var n := isls.size()
	var ui_icons: Dictionary = Catalog.data.get("ui_icons", {})
	for k in 9:
		var path := "pageButtons/odd/page%d" % (k + 1)
		var b: int = k - (9 - n)
		scr.show_path(path, b >= 0)
		if b < 0:
			continue
		scr.set_text(path + "/generic_tf", str(b + 1))
		var st := 1 if b < cur else (7 if b > cur else 4)
		if b == i and st != 7:
			st += 1   # selected = the "over" frame of that state
		scr.goto_frame(path, st)
		scr.set_slot(path + "/icon", GameUi.tex(ui_icons.get("mastery3", "")) if b < cur else null)
		var btn: Variant = scr.nodes.get(path)
		if btn is Control:
			(btn as Control).set_meta("page", b)
	# theatre cards: player type vs the enemy fleet's type
	var enemy := _fleet_units(isl.get("fleet"))
	var etype: String = GameData.item_by_code(enemy[0]).get("-subtype", "army") if not enemy.is_empty() else "army"
	var ptype: String = isl.get("-playerType", "army")
	for c in [["theaterCard0_mc", ptype], ["theaterCard1_mc", etype]]:
		var base := "theater_dialog/theater_info/%s/" % c[0]
		for t in ["land", "air", "sea"]:
			scr.show_path(base + "img_%s_mc" % t, {"army": "land", "air": "air", "navy": "sea"}.get(c[1], "land") == t)
		scr.set_text(base + "theater_tf", Catalog.t({"army": "BattleSelect_Land", "air": "BattleSelect_Air", "navy": "BattleSelect_Navy"}.get(c[1], "BattleSelect_Land"), ""))
	# unit icons: maxUnits blue player figures (odd/even slot order from the AS3), enemy unit icons
	var p_order := [2, 1, 3, 0, 4]
	var maxu := SimUtil.i(isl.get("-maxUnits", "1"))
	for k in 5:
		var path := "playerUnits/odd/unit_icon%d" % p_order[k]
		scr.set_slot(path, GameUi.tex(ui_icons.get("player_" + ptype, "")) if k < maxu else null)
	for k in 5:
		var path := "enemyUnits/odd/unit_icon%d" % p_order[k]
		var tex: Texture2D = null
		if k < enemy.size():
			var it := GameData.item_by_code(enemy[k])
			tex = Catalog.icon(it.get("-name", ""))
		scr.set_slot(path, tex)
	# paging arrows are disabled (hidden) at the ends, like ZGameUtils.setButtonEnabled
	scr.show_path("arrowLt_bt", i > 0)
	scr.show_path("arrowRt_bt", i < n - 1)
	# mastery tokens (frame 2 = earned): none yet offline
	for t in ["token_mc1", "token_mc2", "token_mc3"]:
		scr.goto_frame(t, 1)


static func _fleet_units(fleet: Variant) -> Array:
	var out := []
	for sub: Variant in SimUtil.simple_list(fleet):
		if sub is Dictionary:
			for k: String in sub:
				for n in SimUtil.i(sub[k]):
					out.append(k.substr(1))
	return out


func refresh() -> void:
	regions.clear()
	_build()
	_fit()


func close() -> void:
	g.tut("strat_map_home")
	Sfx.play("windowClose")
	queue_free()
	g.ui.call_deferred("_next_popup")
