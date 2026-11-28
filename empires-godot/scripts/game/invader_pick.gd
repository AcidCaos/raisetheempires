class_name InvaderPick
extends Node2D

# PortraitSlidePickPVP on invaderPick_menu_mc (data/ui/invader_pick.json): the villain portrait bubble sits
# on the invasion cell (yOffset -60) at a constant screen size (setPickZoom: scale 1 / zoom). Rolling over
# it slid the card out (0.15 s, Sine) with "<name> has invaded!", Attack and Ask For Help; on touch a tap
# on the portrait opens it, a tap elsewhere closes it.

const SLIDE := 0.15
const Y_OFFSET := -60.0

var g: Game
var qn := ""
var villain := ""
var open := false
var _scr: UiScreen
var _card: Array = []   # [Control, x shown]
var _card_w := 0.0


func _init(game: Game, p_qn: String, p_villain: String) -> void:
	g = game
	qn = p_qn
	villain = p_villain
	z_index = 120
	z_as_relative = false


func _ready() -> void:
	_scr = UiScreen.new().build(UiScreen.load_layout("invader_pick"))
	_scr.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var origin: Array = _scr.layout.get("origin", [0, 0])
	_scr.position = Vector2(-origin[0], -origin[1] + Y_OFFSET)
	add_child(_scr)
	var v: Dictionary = Catalog.data.get("villains", {}).get(villain, {})
	var name := Catalog.villain_name(villain)
	_scr.set_slot("bubble/player/portrait_mc", GameUi.tex(v.get("portrait", v.get("icon100", ""))))
	_scr.set_slot("bubble/action_icon", GameUi.tex(Catalog.data.get("ui_icons", {}).get("playerOccupying", "")))
	_scr.set_text("bubble/generic_tf", name)
	_scr.set_text("card_mc/title_tf", name)
	_scr.set_text("card_mc/title01_tf", "has invaded!")
	_scr.set_text("card_mc/title02_tf", "")
	_scr.set_text("card_mc/green_btn_0/generic_tf", "Attack")
	_scr.set_text("card_mc/orange_btn/generic_tf", "Ask For Help")
	for p: String in _scr.nodes:
		if p.begins_with("card_mc/"):
			var n: Control = _scr.nodes[p]
			_card.append([n, n.position.x])
			if p == "card_mc/menuFrame":
				_card_w = n.size.x
			n.visible = false
	var portrait: Control = _scr.nodes.get("bubble")
	if portrait:
		portrait.mouse_filter = Control.MOUSE_FILTER_STOP
	_scr.action.connect(_on_action)
	_rescale()


func _process(_d: float) -> void:
	_rescale()


func _rescale() -> void:
	var z := g.camera.zoom.x if g.camera else 1.0
	scale = Vector2.ONE * GameConfig.ui_scale(get_viewport().get_visible_rect().size) / z


func _on_action(a: String, _s: UiScreen) -> void:
	match a:
		"portrait":
			slide(not open)
		"attack":
			slide(false)
			g.tut("repel_click")
			g.start_quest_battle(qn)
		"help":   # no friends offline: the allies are busy, the player repels it
			slide(false)
			Feedback.toast(g.dialogs, "Your allies are busy - Attack!", 0)


func slide(show: bool) -> void:
	if show == open:
		return
	open = show
	Sfx.play("windowOpen" if show else "windowClose")
	for e: Array in _card:
		var n: Control = e[0]
		var x_shown: float = e[1]
		n.create_tween().kill()
		if show:
			n.visible = true
			n.position.x = x_shown - _card_w
		var tw := n.create_tween()
		tw.tween_property(n, "position:x", x_shown if show else x_shown - _card_w, SLIDE).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		if not show:
			tw.tween_callback(func(): n.visible = false)
	if show:
		g.tut("pve_portrait_open")


func portrait_screen_top() -> Vector2:
	var b: Control = _scr.nodes.get("bubble")
	var r := b.get_global_rect() if b else Rect2(global_position, Vector2.ZERO)   # world canvas coords
	return get_canvas_transform() * Vector2(r.get_center().x, r.position.y)
