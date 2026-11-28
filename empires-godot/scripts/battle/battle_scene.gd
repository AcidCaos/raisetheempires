class_name BattleScene
extends CanvasLayer

# M5 battle: port of core/worlds/battleWorld + gamemode/battle presentation on top of the M2 sim.
# Stage is 760x640 flash px (BattleRendererComponent). Player side = Bottom (formation 0_N, faces NE),
# enemy side = Top (formation 1_N, faces SW). Every turn is a real WorldService.resolveBattle call.

signal ended(won: bool)

const STAGE := Vector2(760, 640)
const TERRAIN := {"army": "Land", "navy": "Sea", "air": "Air"}
const HIT_TEXT := {"directhit": "Direct Hit!", "criticalhit": "Critical Hit!", "criticalkill": "Critical Hit!",
	"glancinghit": "Glancing Blow!", "kill": "Direct Hit!"}
const GRADE_TEXT := ["Poor Target", "Fair Target!", "Great Target!"]

var g: Game
var data: Dictionary
var opts: Dictionary
var stage: Node2D
var gfx: IslandObjects
var units := {"ally": [], "enemy": []}
var bar: UiScreen
var selected := -1
var busy := true
var won := false
var _done := false
var _labels: Array = []
var _clip: Control


func _init(game: Game, p_opts: Dictionary) -> void:
	g = game
	opts = p_opts
	layer = 20


func _ready() -> void:
	var d: Variant = SimUtil.load_json("res://data/battle.json")
	data = d if d is Dictionary else {}
	var bg := ColorRect.new()
	bg.color = Color.BLACK
	bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	bg.mouse_filter = Control.MOUSE_FILTER_IGNORE   # a STOP rect here ate every tap (touch never reached the units)
	add_child(bg)
	_clip = Control.new()
	_clip.clip_contents = true
	_clip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(_clip)
	stage = Node2D.new()
	_clip.add_child(stage)
	gfx = IslandObjects.new()
	gfx.anim_defs = Catalog.data.get("animations", {})
	_fit()
	get_viewport().size_changed.connect(_fit)
	_build_backgrounds()
	_build_units()
	if opts.get("setup", false):   # pre-battle: battlefield with the enemy, PreBattle owns the bottom bar
		_hud_over(true)
		return
	_build_bar()
	if g.music:
		g.music.play_track("res://audio/music/TEMPFightingMusic.mp3")
	busy = false
	_hud_over(true)
	var first: int = (units.ally as Array).find_custom(func(u): return not u.dead)
	if first >= 0:   # PlayerUnit: the first unit starts selected (cyan glow + class icon, video 1:44)
		_select(first)
	g.tut("battle_start")


var _ally_btn: BaseButton
var _turns := 0


func _process(_d: float) -> void:
	if opts.get("setup", false):
		return
	if opts.get("auto", false) and not busy and not _done:
		var want: String = g.tutorial._arrow_code if g.tutorial and is_instance_valid(g.tutorial) else ""
		var a: int = (units.ally as Array).find_custom(func(u): return not u.dead and u.code == want)
		if a < 0:
			a = (units.ally as Array).find_custom(func(u): return not u.dead)
		var e: int = (units.enemy as Array).find_custom(func(u): return not u.dead)
		if _ally_btn and not _ally_btn.disabled and (want == "-1" or _turns >= 1):
			_ally_strike(_ally_btn)
			return
		if a >= 0 and e >= 0:
			_turns += 1
			selected = a
			g.tut("combat_unit_click", units.ally[a].code)
			g.tut("combat_unit_click", units.enemy[e].code)
			attack(a, e)


func _fit() -> void:
	var vp := get_viewport().get_visible_rect().size
	var k := vp.y / STAGE.y
	stage.scale = Vector2(k, k)
	stage.position = Vector2.ZERO
	_clip.position = Vector2((vp.x - STAGE.x * k) * 0.5, 0)
	_clip.size = STAGE * k
	if bar:
		_place_bar()
	if _hud_on:
		g.hud.set_frame(Rect2(_clip.position, _clip.size))


# the video keeps coins / energy / xp and the settings column over the battle, on the stage rect
var _hud_on := false
var _hud_layer := 1
var _hud_hidden: Array = []


func _hud_over(on: bool) -> void:
	if g.hud == null or on == _hud_on:
		return
	if on and g.hud.layer > layer:   # already raised by the pre-battle scene: share its state
		_hud_on = true
		_hud_layer = g.hud.get_meta("base_layer", 1)
		_hud_hidden = g.hud.get_meta("hidden", [])
		g.hud.set_frame(Rect2(_clip.position, _clip.size))
		return
	_hud_on = on
	if on:
		_hud_layer = g.hud.layer
		g.hud.set_meta("base_layer", _hud_layer)
		g.hud.layer = layer + 2
		for id in ["friends", "tools", "newtask", "cash"]:
			var p: Control = g.hud.panels.get(id)
			if p and p.visible:
				p.visible = false
				_hud_hidden.append(p)
		g.hud.set_meta("hidden", _hud_hidden)
		g.hud.set_frame(Rect2(_clip.position, _clip.size))
	else:
		g.hud.layer = _hud_layer
		for p: Control in _hud_hidden:
			if is_instance_valid(p):
				p.visible = true
		_hud_hidden.clear()
		g.hud.set_frame(null)


# ------------------------------------------------------------------ backgrounds

func _terrain(codes: Array) -> String:
	for c: String in codes:
		var it := GameData.item_by_code(c)
		if TERRAIN.has(it.get("-subtype", "")):
			return TERRAIN[it["-subtype"]]
	return "Land"


func _masked(mask_key: String, layer_keys: Array) -> Node2D:
	var ui: Dictionary = data.get("ui", {})
	var mk: Dictionary = ui.get(mask_key, {})
	var mask := Sprite2D.new()
	mask.centered = false
	if mk.is_empty():
		return mask
	mask.texture = load(mk.tex)
	var ms := Vector2(mk.size[0], mk.size[1]) / mask.texture.get_size()
	mask.position = Vector2(mk.pos[0], mk.pos[1])
	mask.scale = ms
	mask.clip_children = CanvasItem.CLIP_CHILDREN_ONLY
	var clips: Dictionary = data.get("bg_clips", {})
	for key: String in layer_keys:
		if clips.get("roots", {}).has(key):   # animated timeline (clouds, sea, scrolling land)
			var c := FlashClip.make(clips, clips.roots[key])
			c.position = -mask.position / ms
			c.scale = Vector2.ONE / ms
			mask.add_child(c)
			continue
		var e: Dictionary = data.backgrounds.get(key, {})
		if e.is_empty():
			continue
		var s := Sprite2D.new()
		s.centered = false
		s.texture = load(e.tex)
		s.position = (Vector2(e.pos[0], e.pos[1]) - mask.position) / ms
		s.scale = Vector2(e.size[0], e.size[1]) / s.texture.get_size() / ms
		mask.add_child(s)
	return mask


func _build_backgrounds() -> void:
	var pt := _terrain(opts.player_units)
	var et := _terrain(opts.enemy_units)
	stage.add_child(_masked("CombatMaskA", [pt + "BottomBackground"]))
	stage.add_child(_masked("CombatMaskB", [et + "TopBackground"]))
	var line: Dictionary = data.get("ui", {}).get("SplitScreenLine", {})
	if not line.is_empty():
		var s := Sprite2D.new()
		s.centered = false
		s.texture = load(line.tex)
		s.position = Vector2(line.pos[0], line.pos[1])
		s.scale = Vector2(line.size[0], line.size[1]) / s.texture.get_size()
		s.z_index = 1
		stage.add_child(s)
	var fg := Node2D.new()
	fg.z_index = 50
	fg.add_child(_masked("CombatMaskA", [pt + "BottomForeground"]))
	fg.add_child(_masked("CombatMaskB", [et + "TopForeground"]))
	stage.add_child(fg)


# ------------------------------------------------------------------ units

func _visual(code: String, names: Array) -> Dictionary:
	var it := Catalog.item(GameData.item_by_code(code).get("-name", ""))
	for n: String in names:
		if it.get("images", {}).has(n):
			var im: Dictionary = it.images[n]
			return {"size": it.size, "offset": im.offset, "texture": im.texture, "anims": im.anims,
				"weapons": im.get("weapons", []), "wake": im.get("wake", {})}
	return {}


func _build_units() -> void:
	var strengths: Array = g.sim.session.battle[0] if g.sim.session.get("battle") is Array and g.sim.session.battle[0] is Array else []
	var estrengths: Array = g.sim.session.battle[1] if g.sim.session.get("battle") is Array and g.sim.session.battle[1] is Array else []
	for side in ["ally", "enemy"]:
		var codes: Array = opts.player_units if side == "ally" else opts.enemy_units
		for i in codes.size():
			var cur_list: Array = strengths if side == "ally" else estrengths
			add_unit(side, codes[i], formation_point(side, i, codes.size()), float(cur_list[i]) if i < cur_list.size() else -1.0)


# FormationManager.getLocalOffset("<side>_<count>", index)
func formation_point(side: String, i: int, count: int) -> Vector2:
	var sidx := 0 if side == "ally" else 1
	var pts: Array = data.get("formations", {}).get("%d_%d" % [sidx, clampi(count, 1, 5)], [])
	return Vector2(pts[i][0], pts[i][1]) if i < pts.size() else Vector2(200 + 400 * sidx, 400 - 200 * sidx)


func add_unit(side: String, code: String, p: Vector2, cur_hp := -1.0) -> Dictionary:
	if true:
		if true:
			var codes := [code]
			var i := 0
			# BattleUnit.init: broadside units (ships) face NW / SE, everything else NE / SW; "<dir>_run" first
			var unit_x: Variant = GameData.item_by_code(codes[i]).get("unit")
			var broad: bool = unit_x is Dictionary and unit_x.get("-broadside") == "1"
			var dir := ("nw" if broad else "ne") if side == "ally" else ("se" if broad else "sw")
			var v := _visual(codes[i], [dir + "_run", dir, "ne_run" if side == "ally" else "sw_run", "sw"])
			var node: Node2D = gfx.make_object(v, 0, 0) if not v.is_empty() else Node2D.new()
			# BattleUnit.init: x/y = formation point + image offset, the image's top-left sits there (no iso
			# centring like the island renderer); make_object laid the image out island-style, undo that
			# the loaded bitmap is centred on that point (measured against the video's health bars: land and
			# sea units were off by exactly half their image size)
			var img_tl := p
			var art_size := Vector2(60, 60)
			if not v.is_empty():
				var tl := -node.position
				var tsz := Vector2.ZERO
				if v.get("texture"):
					tsz = (load(v.texture) as Texture2D).get_size()
					tl += Iso.image_top_left(tsz, int(v.size[1]), Vector2(v.offset[0], v.offset[1]))
				node.position = p + Vector2(v.offset[0], v.offset[1]) - tsz * 0.5 - tl
				img_tl = p + Vector2(v.offset[0], v.offset[1]) - tsz * 0.5
				art_size = tsz
			else:
				node.position = p
			node.z_index = 10 + int(p.y / 10)
			stage.add_child(node)
			var it := GameData.item_by_code(codes[i])
			_drift(node, it)
			var mx: float = float(g.sim.battle.get_unit_max_strength(it, side == "ally", opts.get("params", {})))
			var cur: float = cur_hp if cur_hp >= 0.0 else mx
			var hb := UiScreen.new()
			hb.build(UiScreen.load_layout("unit_bar"))
			# BattleUnit.initBar/repositionBar: bar at the art's top-left + ((artW - barW) * 0.33|0.4, -15) + barOffset
			var art := _art_rect(node, v.get("wake", {}))
			var art_tl := art.position if art.size != Vector2.ZERO else p - Vector2(60, 105)
			var art_w := art.size.x if art.size != Vector2.ZERO else hb.size.x
			var bo := Vector2.ZERO
			if unit_x is Dictionary and unit_x.has("-barOffset"):
				var parts := str(unit_x["-barOffset"]).split(",")
				var k := (0 if side == "ally" else 1) * 2 if parts.size() > 2 else 0
				bo = Vector2(float(parts[k]), float(parts[k + 1]))
			hb.position = art_tl + Vector2(int((art_w - hb.size.x) * (0.33 if side == "ally" else 0.4)), -15 - hb.size.y * 0.5) + bo
			# BattleUnit.addClassIcon: the class icon (blue / red alt) and tier star only show while highlighted
			var cls: Dictionary = Catalog.data.get("unit_classes", {}).get(it.get("-unitClass", ""), {})
			hb.set_slot("icon", GameUi.tex(cls.get("icon" if side == "ally" else "alt", "")))
			hb.show_path("icon", false)
			hb.show_path("tierRating_mc", false)
			hb.z_index = 60
			hb.mouse_filter = Control.MOUSE_FILTER_IGNORE
			stage.add_child(hb)
			var u := {"code": codes[i], "item": it, "node": node, "bar": hb, "pos": p, "max": mx, "hp": cur,
				"weapons": v.get("weapons", []), "dead": cur <= 0, "img_tl": img_tl, "art_size": art_size,
				"broadside": broad, "dir": dir,
				"rect": art if art.size != Vector2.ZERO else Rect2(p - Vector2(60, 130), Vector2(120, 150))}
			units[side].append(u)
			_update_bar(u)
			return u
	return {}


func remove_unit(side: String, u: Dictionary) -> void:
	(units[side] as Array).erase(u)
	if is_instance_valid(u.node):
		u.node.queue_free()
	if is_instance_valid(u.bar):
		u.bar.queue_free()


# visible art bounds in stage space (image + animation frames; not the run placeholder or the wake)
func _art_rect(node: Node2D, wake: Variant) -> Rect2:
	var r := Rect2()
	var first := true
	var holder: Node = node
	if node.get_child_count() == 1 and not (node.get_child(0) is Sprite2D or node.get_child(0) is AnimatedSprite2D):
		holder = node.get_child(0)   # drift wrapper
	for c in holder.get_children():
		var b := Rect2()
		if c is Sprite2D and c.texture and not c.texture.resource_path.contains("CombatRootCharacter"):
			b = Rect2(c.position, c.texture.get_size())
		elif c is AnimatedSprite2D and c.get_index() > (0 if wake is Dictionary and not wake.is_empty() else -1):
			var t: Texture2D = c.sprite_frames.get_frame_texture("default", 0)
			if t:
				b = Rect2(c.position, t.get_size())
		if b.size == Vector2.ZERO:
			continue
		r = b if first else r.merge(b)
		first = false
	r.position += node.position
	return r


# BattleUnit.setupDrift: endless sine yoyo of the unit art (navy +5/+5, army -10/+10, air bobs x and y
# on separate random periods), duration scaled by the unit's driftMult
func _drift(node: Node2D, it: Dictionary) -> void:
	var art := Node2D.new()
	for c in node.get_children():
		c.reparent(art, false)
	node.add_child(art)
	var unit: Variant = it.get("unit")
	var mult := float(unit.get("-driftMult", "1")) if unit is Dictionary and unit.has("-driftMult") else 1.0
	match str(it.get("-subtype", "")):
		"navy":
			_yoyo(art, "position", Vector2(5, 5), randf_range(1.0, 1.5) * mult)
		"army":
			_yoyo(art, "position", Vector2(-10, 10), randf_range(1.0, 1.5) * mult)
		_:
			_yoyo(art, "position:y", 10.0, randf_range(0.9, 1.6) * mult)
			_yoyo(art, "position:x", 10.0, randf_range(0.9, 1.6) * mult)


func _yoyo(n: Node2D, prop: String, delta: Variant, dur: float) -> void:
	var from: Variant = n.get_indexed(prop)
	var tw := n.create_tween().set_loops()
	tw.tween_property(n, prop, from + delta, dur).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
	tw.tween_property(n, prop, from, dur).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)


func _update_bar(u: Dictionary) -> void:
	var hb: UiScreen = u.bar
	hb.set_text("strength_tf", str(int(ceilf(u.hp))))
	hb.set_text("tierRating_mc/tier_tf", str(u.item.get("unit", {}).get("-tier", "1")))
	var fill: Control = hb.nodes.get("bar_mc/bar")
	if fill:
		if not fill.has_meta("w"):
			fill.set_meta("w", fill.size.x)
		fill.size.x = float(fill.get_meta("w")) * clampf(u.hp / maxf(u.max, 1.0), 0.0, 1.0)
	if u.dead:
		hb.visible = false


func _build_bar() -> void:
	var ui := CanvasLayer.new()
	ui.layer = 21
	add_child(ui)
	var lay := UiScreen.load_layout("combat_bar")
	if lay.is_empty():
		return
	bar = UiScreen.new()
	bar.build(lay)
	ui.add_child(bar)
	var vp := get_viewport().get_visible_rect().size
	for p in ["consumable_bt", "pause", "exit_bt"]:   # the video's bar has an empty middle in every battle
		bar.show_path(p, false)
	_place_bar()
	bar.set_text("player_profile_card_mc/name_tf", "Emperor")
	# snUser.picture: the offline server's avatar (templates/img/avatars, the video's player picked NavyCP_01)
	bar.set_slot("player_profile_card_mc/icon", GameUi.tex("res://art/ui/player_avatar.png"))
	bar.set_text("player_profile_card_mc/level_tf", str(int(g.sim.player().level)))
	bar.set_text("enemy_profile_card_mc/name_tf", opts.get("enemy_name", "The Enemy"))
	bar.set_text("enemy_profile_card_mc/level_tf", "")
	var vcode: String = opts.get("villain", GameData.item_by_code(opts.get("map", "")).get("-villain", ""))
	var v: Dictionary = Catalog.data.get("villains", {}).get(vcode if vcode != "" else "v00", {})
	bar.set_slot("enemy_profile_card_mc/icon", GameUi.tex(v.get("icon100", v.get("icon", v.get("portrait", "")))))
	bar.action.connect(_on_bar)
	_card("player", 0)
	_card("enemy", 0)
	if not opts.get("allies", []).is_empty():
		# the picked ally waits on the battlefield as its portrait above the bar's left end (video 20:17)
		var uid := str(opts.allies[0])
		var b := TextureButton.new()
		b.texture_normal = GameUi.tex(Catalog.data.get("ally_portraits", {}).get(uid, ""))
		b.ignore_texture_size = true
		b.stretch_mode = TextureButton.STRETCH_KEEP_ASPECT_CENTERED
		b.size = Vector2(40, 40)
		b.position = Vector2(145, 478)
		b.z_index = 65
		b.pressed.connect(func():
			Sfx.play("buttonClick")
			_ally_strike(b))
		stage.add_child(b)
		_ally_btn = b


# CombatUI is 1:1 stage px in flash (755 px wide in the 766 px video): same proportion, bottom centre
func _place_bar() -> void:
	var vp := get_viewport().get_visible_rect().size
	var k := minf(GameConfig.ui_scale(vp), vp.x / bar.size.x)
	bar.scale = Vector2(k, k)
	bar.position = Vector2((vp.x - bar.size.x * k) * 0.5, vp.y - bar.size.y * k)


func _card(side: String, idx: int) -> void:
	if bar == null or idx < 0:
		return
	var list: Array = units.ally if side == "player" else units.enemy
	if idx >= list.size():
		return
	var u: Dictionary = list[idx]
	var pre := "player_unit_card_mc/" if side == "player" else "enemy_unit_card_mc/"
	bar.set_text(pre + ("my_unit_title_tf" if side == "player" else "enemy_unit_title_tf"), Catalog.item_name(u.item.get("-name", "")))
	bar.set_text(pre + "bonusAgainst_tf", "Great Against")
	bar.set_slot(pre + "icon", Catalog.icon(u.item.get("-name", "")))
	# "Great Against" row: the classes this unit beats, blue on our card, red on the enemy's
	var classes: Dictionary = Catalog.data.get("unit_classes", {})
	var good: Array = classes.get(u.item.get("-unitClass", ""), {}).get("good", []).filter(
		func(c): return classes.has(c) and not str(c).begins_with("mega"))
	for i in 3:
		var path: String = pre + "against_mc/icon%d" % i
		var e: Dictionary = classes.get(good[i], {}) if i < good.size() else {}
		bar.set_slot(path, GameUi.tex(e.get("icon" if side == "player" else "alt", "")))


func _on_bar(a: String, _s: UiScreen) -> void:
	if a == "retreat" and not busy:
		_finish(false)


# ------------------------------------------------------------------ input / turns

func _unhandled_input(event: InputEvent) -> void:
	if busy or _done or opts.get("setup", false):
		return
	var pos: Variant = null
	if event is InputEventScreenTouch and not event.pressed:
		pos = event.position
	elif event is InputEventMouseButton and event.pressed and event.button_index == MOUSE_BUTTON_LEFT and not DisplayServer.is_touchscreen_available():
		pos = event.position
	if pos == null:
		return
	var sp: Vector2 = stage.get_global_transform().affine_inverse() * (pos as Vector2)
	var hit := _hit(sp)
	if hit.is_empty():
		return
	get_viewport().set_input_as_handled()
	g.tut("combat_unit_click", units[hit[0]][hit[1]].code)
	if hit[0] == "ally":
		_select(hit[1])
	elif hit[0] == "enemy" and selected >= 0:
		tap_enemy(hit[1])


# touch has no hover: a tap on an enemy shows the hover state (red glow, class icon, target grade) and fires
func tap_enemy(e_idx: int) -> void:
	if busy or selected < 0:
		return
	busy = true
	var e: Dictionary = units.enemy[e_idx]
	_card("enemy", e_idx)
	_highlight(e, true)
	var grade := SimBattle.get_hit_chance(units.ally[selected].item, e.item)
	_clear_labels()
	_labels.append(_text((e.rect as Rect2).get_center() + Vector2(10, -10), GRADE_TEXT[grade], Color("#ff3a2a"), 22, 0.0))
	await get_tree().create_timer(0.35).timeout
	_highlight(e, false)
	attack(selected, e_idx)


func _select(idx: int) -> void:
	if selected >= 0 and selected < units.ally.size():
		_highlight(units.ally[selected], false)
	selected = idx
	_highlight(units.ally[idx], true)
	_card("player", idx)


# BattleUnit.highlight: GlowFilter (player 0x98F7FA, enemy 0xFF3333, blur 8, strength 20) + class icon
func _highlight(u: Dictionary, on: bool) -> void:
	var art: Node2D = u.node.get_child(0) if u.node.get_child_count() > 0 else u.node
	var enemy: bool = (units.enemy as Array).has(u)
	Glow.set_glow(art, (Color("#ff3333") if enemy else Color("#98f7fa")) if on and not u.dead else null)
	(u.bar as UiScreen).show_path("icon", on and not u.dead)


# screen point of a unit's art centre (bot + tutorial arrow)
func unit_screen_pos(side: String, idx: int) -> Vector2:
	return stage.get_global_transform() * (units[side][idx].rect as Rect2).get_center()


func _hit(sp: Vector2) -> Array:
	for side in ["enemy", "ally"]:
		for i in units[side].size():
			var u: Dictionary = units[side][i]
			if not u.dead and (u.rect as Rect2).grow(12).has_point(sp):
				return [side, i]
	return []


func _show_grades() -> void:
	_clear_labels()
	var a: Dictionary = units.ally[selected]
	for e: Dictionary in units.enemy:
		if not e.dead:
			var grade := SimBattle.get_hit_chance(a.item, e.item)
			_labels.append(_text(e.pos + Vector2(-60, -150), GRADE_TEXT[grade], Color("#ff5a3c") if grade == 2 else Color.WHITE, 24, 0.0))


func _clear_labels() -> void:
	for l in _labels:
		if is_instance_valid(l):
			l.queue_free()
	_labels.clear()


func _params(with_id: Variant = null) -> Dictionary:
	var p := {"target": opts.target, "fleet": opts.fleet}
	if opts.get("map"):
		p.map = opts.map
	if with_id != null:
		p.id = with_id
	return p


func attack(p_idx: int, e_idx: int) -> void:
	busy = true
	_clear_labels()
	var before_coins := int(g.sim.world().resources.coins)
	var resp := g.backend.call_service("WorldService.resolveBattle", [_params([p_idx, e_idx])])
	var d: Dictionary = resp.get("data", {})
	await _animate(units.ally[p_idx], units.enemy[e_idx], float(d.get("es", 0)), g.sim.battle.last_hit, true)
	g.tut("combat_sequence")
	var gained := int(g.sim.world().resources.coins) - before_coins
	if gained > 0:   # coins pop out of the hit unit and fly to the coin counter
		Doobers.spawn(stage, units.enemy[e_idx].pos + Vector2(0, -60), "coins", gained, Doobers.hud_target(g.hud, "coins"))
	if _check_end():
		return
	await get_tree().create_timer(0.7).timeout
	await enemy_turn()


func enemy_turn() -> void:
	var resp := g.backend.call_service("WorldService.resolveBattle", [_params()])
	var d: Dictionary = resp.get("data", {})
	var pu: Variant = d.get("playerUnit")
	var eu: Variant = d.get("enemyUnit")
	if pu != null and eu != null and int(eu) < units.enemy.size() and int(pu) < units.ally.size():
		await _animate(units.enemy[int(eu)], units.ally[int(pu)], float(d.get("ps", 0)), g.sim.battle.last_hit, false)
		g.tut("combat_sequence")
	if _check_end():
		return
	busy = false
	if selected >= 0 and units.ally[selected].dead:
		selected = -1


# BattleUnit.onUnitFire: every weapon of the attacker's image fires its firing FX (flash movieclip) at the
# weapon anchor, each after its own delay (5 grenadiers = 5 throws). onUnitHit / onUnitMiss: each weapon's hit
# FX (or land / water / air miss FX on a glancing blow) lands on the target art at a random offset
# (0.2-0.8 of the art width), staggered by the same delays; damage shows at first delay + hitDelay * 0.4.
func _animate(att: Dictionary, tgt: Dictionary, new_hp: float, hit: String, _player_turn: bool) -> void:
	var wlist: Array = att.weapons
	var wdefs: Dictionary = Catalog.data.get("weapons", {})
	var glance := hit == "glancinghit"
	var tsub := str(tgt.item.get("-subtype", ""))
	var miss_key := "missairfx" if TERRAIN.get(tsub, "") == "Air" else ("misswaterfx" if tsub == "navy" else "misslandfx")
	var hit_delay := 1.0
	var first_delay := 0.0
	for i in wlist.size():
		var wp: Dictionary = wlist[i]
		var w: Dictionary = wdefs.get(wp.id, {})
		var d := SimStateMachine.parse_duration(str(wp.get("delay", "0s")))
		if i == 0:
			first_delay = d
			hit_delay = SimStateMachine.parse_duration(str(w.get("hitDelay", "1.0s")))
		var anchor := Vector2(wp.anchor[0], wp.anchor[1])
		# FX drawn behind the unit when it faces away (broadside NW/SW, others NE/NW)
		var back: bool = (att.dir in ["nw", "sw"]) if att.broadside else (att.dir in ["ne", "nw"])
		_delayed(d, func(): _unit_fx(att, w.get("firingfx", ""), att.img_tl + anchor, back))
		var fx_id: String = w.get(miss_key if glance else "hitfx", "")
		var aw: float = (tgt.art_size as Vector2).x
		var r := randf_range(aw * 0.2, aw * 0.8) if wlist.size() > 0 else 0.0
		_delayed(hit_delay + d, func(): _unit_fx(tgt, fx_id, tgt.img_tl + Vector2(r, r), false))
	if wlist.is_empty():
		hit_delay = 0.6
	await get_tree().create_timer(hit_delay + first_delay + hit_delay * 0.4).timeout
	var dmg := int(tgt.hp - new_hp)
	tgt.hp = maxf(new_hp, 0.0)
	# hit text beside the target's art, never under the top hud strip (video 20:28 "Glancing Blow!")
	var tr: Rect2 = tgt.rect
	var ty := maxf(tr.position.y - 10.0, 60.0)
	_text(Vector2(tr.position.x - 20, ty), HIT_TEXT.get(hit, ""), Color("#ff3a2a") if not glance else Color("#ffffff"), 26, 1.2)
	if dmg > 0:
		_text(Vector2(tr.end.x - 10, maxf(tr.position.y + 10.0, 80.0)), "-%d" % dmg, Color("#ffeb6b"), 26, 1.0)
	if tgt.hp <= 0 and not tgt.dead:
		tgt.dead = true
		var death: String = tgt.item.get("unit", {}).get("death_fx", "") if tgt.item.get("unit") is Dictionary else ""
		var ds: Dictionary = Catalog.item(tgt.item.get("-name", "")).get("unit", {}) if Catalog.item(tgt.item.get("-name", "")).get("unit") is Dictionary else {}
		_unit_fx(tgt, ds.get("death_fx", death), tgt.img_tl + (tgt.art_size as Vector2) * 0.5, false)
		var fade := create_tween()
		fade.tween_property(tgt.node, "modulate:a", 0.0, 0.6)
	_update_bar(tgt)
	await get_tree().create_timer(0.5).timeout


func _delayed(secs: float, cb: Callable) -> void:
	if secs <= 0.0:
		cb.call()
		return
	get_tree().create_timer(secs).timeout.connect(cb)


static var _fx_lib: Dictionary = {}


# FireAndForgetAnimation.execute2D on the unit's art: the FX movieclip (or sprite-sheet anim) plays once at
# a stage point, attached to the drifting art so it moves with the unit
func _unit_fx(u: Dictionary, fx_id: String, at: Vector2, back: bool) -> void:
	if fx_id == "":
		return
	var fx: Dictionary = Catalog.data.get("fx", {}).get(fx_id, {})
	if fx.is_empty():
		return
	Sfx.play(fx.get("sound", ""))
	var an: Variant = fx.get("anim")
	if an == null:
		return
	var art: Node2D = u.node.get_child(0) if u.node.get_child_count() > 0 else u.node
	var local: Vector2 = at - u.node.position - art.position
	if _fx_lib.is_empty():
		var d: Variant = SimUtil.load_json("res://data/fx_clips.json")
		_fx_lib = d if d is Dictionary else {"libs": {}, "anims": {}}
	var ref: Variant = _fx_lib.anims.get(an)
	var node: Node2D = null
	if ref is Array:
		var lib: Dictionary = _fx_lib.libs.get(ref[0], {})
		var c := FlashClip.make(lib, ref[1])
		if c is FlashClip:
			(c as FlashClip).once = true
		else:
			get_tree().create_timer(1.0).timeout.connect(c.queue_free)
		node = c
	elif gfx.anim_defs.has(an):
		var def: Dictionary = gfx.anim_defs[an]
		var spr := AnimatedSprite2D.new()
		spr.sprite_frames = gfx._sprite_frames(an).duplicate()
		spr.sprite_frames.set_animation_loop("default", false)
		spr.centered = false
		spr.offset = -Vector2(def.root[0], def.root[1])
		spr.play("default")
		spr.animation_finished.connect(spr.queue_free)
		node = spr
	if node == null:
		return
	node.position = local
	art.add_child(node)
	if back:
		art.move_child(node, 0)


func _fx(fx_id: String, at: Vector2) -> void:
	var fx: Dictionary = Catalog.data.get("fx", {}).get(fx_id, {})
	if fx.is_empty():
		return
	Sfx.play(fx.get("sound", ""))


func _text(at: Vector2, text: String, color: Color, size: int, life: float) -> Label:
	var l := Label.new()
	l.text = text
	var ls := LabelSettings.new()
	ls.font = Feedback.font()
	ls.font_size = size
	ls.font_color = color
	ls.outline_size = 8
	ls.outline_color = Color("#3a0a00")
	l.label_settings = ls
	l.position = at
	l.z_index = 80
	stage.add_child(l)
	if life > 0.0:
		var tw := l.create_tween()
		tw.tween_property(l, "position:y", at.y - 40, life)
		tw.parallel().tween_property(l, "modulate:a", 0.0, life * 0.5).set_delay(life * 0.5)
		tw.tween_callback(l.queue_free)
	return l


func _hint(text: String) -> void:
	_text(Vector2(120, 20), text, Color.WHITE, 20, 3.5)


# ------------------------------------------------------------------ allies / end

func _ally_strike(b: BaseButton) -> void:
	if busy:
		return
	busy = true
	b.disabled = true
	var bt: Variant = g.sim.session.get("battle")
	var before: Array = (bt[1] as Array).duplicate() if bt is Array and bt[1] is Array else units.enemy.map(func(u): return u.hp)
	g.backend.call_service("WorldService.assignConsumable", [{"code": "A0A", "name": str(opts.allies[0]), "id": 0,
		"fleet": opts.fleet, "map": opts.get("map"), "ch": 1}])
	Sfx.play("as01")
	var aname := str(GameData.allies.get(str(opts.allies[0]), {}).get("friend", {}).get("first_name", "Ally"))
	_text(Vector2(230, 200), "%s Uses Air Strike!" % aname, Color("#ffffff"), 30, 1.6)
	b.visible = false
	bt = g.sim.session.get("battle")
	var after: Array = bt[1] if bt is Array and bt[1] is Array else before
	for i in units.enemy.size():
		var nh: float = float(after[i]) if i < after.size() else 0.0
		if i < before.size() and nh < float(before[i]):
			var eu: Dictionary = units.enemy[i]
			var aw: float = (eu.art_size as Vector2).x
			var r := randf_range(aw * 0.2, aw * 0.8)
			_unit_fx(eu, "Missile_Hit_SW", eu.img_tl + Vector2(r, r), false)
			_text(units.enemy[i].pos + Vector2(-20, -130), "-%d" % int(float(before[i]) - nh), Color("#ffeb6b"), 28, 1.0)
			units.enemy[i].hp = nh
			if nh <= 0:
				units.enemy[i].dead = true
				create_tween().tween_property(units.enemy[i].node, "modulate:a", 0.0, 0.6)
			_update_bar(units.enemy[i])
	g.tut("ally_used")
	await get_tree().create_timer(1.0).timeout
	if not _check_end():
		busy = false


func _check_end() -> bool:
	if g.sim.session.get("battle") != null:
		return false
	won = units.enemy.all(func(u): return u.dead or u.hp <= 0)
	g.tut("battle_end")
	_finish(won)
	return true


func _finish(p_won: bool) -> void:
	if _done:
		return
	_done = true
	busy = true
	won = p_won
	Sfx.play("goalcomplete" if won else "burn")
	await get_tree().create_timer(0.8).timeout
	g.backend.call_service("WorldService.exitBattle")
	ended.emit(won)
	# the Victory / Defeat popup opens over the battle (video 19:25); the battle leaves when that one closes
	var result: Variant = g.dialogs.stack[-1].screen if not g.dialogs.stack.is_empty() and g.dialogs.top_id() == "victory" else null
	while result != null and is_instance_valid(result) and not (result as Node).is_queued_for_deletion():
		await get_tree().process_frame
	_hud_over(false)
	if g.music:
		g.music.play_track("")
	queue_free()
	g.ui.call_deferred("_next_popup")
