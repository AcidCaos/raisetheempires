class_name Tutorial
extends CanvasLayer

# port of core/managers/tutorialManager (TutorialManager + TutorialStep) over settings.tutorial.step.
# All funcs of a step start together (TutorialStep constructor); the first wait func whose event fires
# advances to its -branch (step id or step text key) or to the next step. pauseTutorial deactivates the
# runner until a quest with _unlockTutorialOnStart starts. Locks/stencils are not enforced (visual guide).

const WAITS := {
	"waitForEpisodeContinue": "episode_continue", "waitForSpeechPopupContinue": "speech_continue",
	"waitForStoreClick": "store_click", "waitForMarketBuyClick": "market_buy",
	"waitForObjectPlacedClient": "placed_client", "waitForObjectPlaced": "placed", "waitForObjectSelected": "selected",
	"waitForQuestCompletion": "quest_complete", "waitForTaskClick": "task_click",
	"waitForContractScreenLoaded": "contract_open", "waitForContractMarketBuyClick": "contract_buy",
	"waitForPVPMarkerLoaded": "pve_marker", "waitForBattleStart": "battle_start", "waitForPopupContinue": "popup_continue",
	"waitForRepelClick": "repel_click", "waitForBattlePause": "battle_pause", "waitForCombatSequence": "combat_sequence",
	"waitForBattleHostBattleEnd": "battle_end", "waitForCombatEnd": "combat_exit", "waitForInventoryClick": "inventory_open",
	"waitForInventoryClosed": "inventory_closed", "waitForNewNationContinue": "new_nation_continue",
	"waitForObjectBuilt": "built", "waitForZoomOutClick": "zoom_out", "waitForFullScreenClick": "fullscreen",
	"waitForCombatUnitClick": "combat_unit_click", "waitForLetterClose": "letter_close",
	"waitForNeighborVisitClick": "visit_click", "waitForWorldLoaded": "world_loaded",
	"waitForQuestCompletePopupContinue": "quest_complete_popup", "waitForReturnHome": "return_home",
	"waitForInviteFriendsContinue": "invite_continue", "waitForStratMapClick": "strat_map_open",
	"waitForStratMapLoaded": "strat_map_loaded", "waitForStratMapHomeClick": "strat_map_home",
	"waitForIslandClick": "island_click", "waitForPreBattleUI": "prebattle_open", "waitForCombatUnitAdd": "prebattle_unit_add",
	"waitForCombatFightClick": "prebattle_fight", "waitForCombatAllySelectScreen": "ally_screen",
	"waitForCombatAllyAdd": "ally_add", "waitForCombatAllyNext": "ally_next", "waitForSpecificBattleStart": "battle_start",
	"waitForCombatAllyUsed": "ally_used", "waitForBattleCancel": "battle_cancel",
	"waitForCombatSpecialPowerSelectScreen": "power_screen", "waitforCombatSpecialPowerSelectScreenPreAnim": "power_screen",
	"waitForCombatConsumableSelected": "power_selected",
}

var g: Game
var steps: Array = []
var index := -1
var active := false
var waits: Array = []           # [[event, param, branch, quest]]
var _bar: UiScreen
var _bar_label: Label
var _bar_right := true
var _bar_shown := false
var _arrow_code := ""
var _arrow: Node2D
var _arrow_t := 0.0
var _log: Array = []
var _recent: Array = []        # [event, arg, msec, frame]: one player action can satisfy consecutive steps


func _init(game: Game) -> void:
	g = game
	layer = 30   # above battle (20-22) and dialogs (25): narrator bar + arrow guide every screen


func _ready() -> void:
	steps = SimUtil.simple_list(GameData.settings.get("tutorial", {}).get("step", []))
	_build_bar()
	# TutorialHighlighter: the TutorialArrow movieclip (ZGame symbol229, bounce is in its timeline) at 15 fps
	_arrow = Node2D.new()
	var lib: Variant = SimUtil.load_json("res://data/ui_clips.json")
	if lib is Dictionary and lib.get("roots", {}).has("TutorialArrow"):
		var clip := FlashClip.make(lib, lib.roots.TutorialArrow)
		if clip is FlashClip:
			(clip as FlashClip).fps = 15.0
		_arrow.add_child(clip)
		_arrow.set_meta("bounds", _clip_bounds(lib, lib.roots.TutorialArrow))
	_arrow.visible = false
	add_child(_arrow)


# ------------------------------------------------------------------ lifecycle

func start_or_resume() -> void:
	var prog := str(g.sim.player().get("tutorialProgress", ""))
	if prog == "skip":
		return
	if prog == "":
		_goto(0)
		return
	var i := find_step(prog)
	if i < 0:
		return
	var st: Dictionary = steps[i]
	if st.get("-rewindOnRefresh") == "true":
		i = maxi(0, i - SimUtil.i(st.get("-rewindSteps", "1")))
	elif st.get("-advanceOnRefresh") == "true":
		i += 1
	i = _validate(i)
	if i >= steps.size():
		return
	if _is_pause_step(i):
		index = i
		active = false
		return
	_goto(i, false)


func find_step(key: String) -> int:
	for i in steps.size():
		if steps[i].get("-id") == key or steps[i].get("-text") == key:
			return i
	return -1


func _is_pause_step(i: int) -> bool:
	return SimUtil.simple_list(steps[i].get("func", [])).any(func(f): return f.get("-name") == "pauseTutorial")


# TutorialManager.ValidateStartingStep: skip steps already done by the save
func _validate(i: int) -> int:
	for guard in 8:
		if i >= steps.size():
			return i
		var st: Dictionary = steps[i]
		var kind: String = st.get("-validateClientStep", "")
		if kind == "":
			return i
		var item: String = st.get("-validateClientItem", "")
		var ok := false
		for k in kind.split(","):
			if k == "built":
				ok = ok or _built(item)
			elif k == "placed":
				ok = ok or g.sim.world().objects.any(func(o): return GameData.item_by_name(o.itemName).get("-code") == item)
			elif k == "questComplete":
				ok = ok or g.sim.quests.session_quests().any(func(q): return q.name == item and q.complete)
		var action: String = st.get("-validateActionTrue" if ok else "-validateActionFalse", "")
		match action:
			"advance": i += SimUtil.i(st.get("-advanceSteps", "1"))
			"setStep": i = maxi(find_step(st.get("-jumpToStep", "")), i + 1)
			"rewind": return maxi(0, i - SimUtil.i(st.get("-rewindSteps", "1")))
			_: return i
	return i


func _built(code: String) -> bool:
	for o: Dictionary in g.sim.world().objects:
		if GameData.item_by_name(o.itemName).get("-code") == code:
			var sm := Catalog.state_machine(o)
			if not sm.is_empty() and SimUtil.i(o.get("state", 0)) >= SimUtil.i(sm.get("-builtState", 0)):
				return true
	return false


func _goto(i: int, report := true) -> void:
	_clear_step()
	index = i
	if index >= steps.size():
		active = false
		_hide_bar()
		g.call_service("UserService.tutorialProgress", ["skip"])
		return
	active = true
	var st: Dictionary = steps[index]
	_log.append(st["-id"])
	g.backend.call_service("UserService.tutorialProgress", [st["-id"]])
	for f: Dictionary in SimUtil.simple_list(st.get("func", [])):
		_run(f, st)
		if not active or index != i:
			return
	call_deferred("_replay", i)


func _replay(i: int) -> void:
	if index != i or not active:
		return
	var now := Time.get_ticks_msec()
	var frame := Engine.get_process_frames()
	_recent = _recent.filter(func(r): return now - r[2] < 1500 or frame - r[3] <= 3)
	for r: Array in _recent.duplicate():
		if _match(r[0], r[1]):
			_recent.erase(r)
			return


func _clear_step() -> void:
	waits.clear()


func progress(branch: String) -> void:
	if branch != "":
		var j := find_step(branch)
		if j >= 0:
			_goto(j)
			return
	_goto(index + 1)


# quests: ZGameQuest.unlockTutorialOnStart
func on_quest_start(qname: String) -> void:
	var q: Variant = GameData.quest(qname)
	if not q is Dictionary:
		return
	var key: String = q.get("_unlockTutorialOnStart", "")
	if key != "":
		var j := find_step(key)
		if j > index:
			_goto(j)


# ------------------------------------------------------------------ funcs

func _run(f: Dictionary, st: Dictionary) -> void:
	var name: String = f.get("-name", "")
	var param: String = f.get("-param", "")
	if WAITS.has(name):
		var p := param
		if name == "waitForSpecificBattleStart":
			p = ""
		waits.append([WAITS[name], p, f.get("-branch", ""), f.get("-quest", "")])
		return
	match name:
		"showBar":
			if param.begins_with("true"):
				_show_bar(Catalog.t(st.get("-text", ""), ""), param.ends_with("UPPER_RIGHT"))
			else:
				_hide_bar()
		"showSpeechBubble":
			g.ui.open_speech(param)
		"showLetter":
			g.ui.open_letter(param)
		"showViral":
			g.ui.open_allies_joined()
		"arrowTarget", "arrowAttach":
			_arrow_code = param
		"clearArrows":
			_arrow_code = ""
		"sendEvent":
			match param:
				"UI_STORE": g.ui.open_store()
				"UI_INVENTORY": g.ui.open_inventory()
				"UI_FULL_SCREEN": pass
				"UI_PVP_PORTRAIT": g.focus_marker()
		"setStoreTab":
			g.ui.set_store_tab(param)
		"movecamera":
			var c := param.split(",")
			g.camera.position = Iso.cell_to_screen(float(c[0]), float(c[1]))
		"pauseTutorial":
			active = false
			_hide_bar()
			_arrow_code = ""
		"progressStep":
			call_deferred("progress", "")
		"enableStrategicMap", "disableStrategicMap":
			pass


# game events (Game.tut)
static var verbose := false


func event(ev: String, arg: Variant = null) -> void:
	if verbose:
		print("[tut] %d ev %s %s active=%s waits=%s" % [Time.get_ticks_msec(), ev, arg, active, waits.map(func(w): return w[0])])
	if not active:
		return
	if not _match(ev, arg):
		_recent.append([ev, arg, Time.get_ticks_msec(), Engine.get_process_frames()])


func _match(ev: String, arg: Variant) -> bool:
	for w: Array in waits.duplicate():
		if w[0] != ev:
			continue
		if w[1] != "" and arg != null and SimUtil.s(arg) != w[1]:
			continue
		if w[3] != "" and arg != null and SimUtil.s(arg) != w[3]:
			continue
		var branch: String = w[2]
		call_deferred("progress", branch)
		waits.clear()
		return true
	return false


# ------------------------------------------------------------------ narrator bar + arrow

func _build_bar() -> void:
	# NarratorUIItem: zgame.assets.ui.TutorialPopup (ring, Scarlett, flipped bubble, text) at the stage top
	_bar = UiScreen.new().build(UiScreen.load_layout("narrator"))
	_bar.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_bar_label = _bar.nodes.get("text_mc/generic_tf")
	if _bar_label:
		_bar_label.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	for n in _bar.get_children():
		n.set_meta("x0", n.position.x)
	_bar.visible = false
	add_child(_bar)


# NarratorUIItem.FlipHorizontal (symbol coords): UPPER_RIGHT text_mc x 12 (symbol 6.95), Scarlett 192, ring 225,
# bubble x 0; UPPER_LEFT Scarlett 0, ring 33, bubble mirrored at x = width + 142 (art from -0.65 -> 142.65),
# text_mc x 179
func _flip(right: bool) -> void:
	for p: String in _bar.nodes:
		var n: Control = _bar.nodes[p]
		var x0: float = n.get_meta("x0")
		var dx := 0.0
		if p.begins_with("text_mc"):
			dx = 5.05 if right else 172.05
		elif not right and (p.begins_with("scarlettContainer_mc") or p.begins_with("ring_mc")):
			dx = -192.0
		elif not right and p.begins_with("speechBubble_mc"):
			dx = 143.3
		n.position.x = x0 + dx
		if n is TextureRect and p.begins_with("speechBubble_mc"):
			(n as TextureRect).flip_h = not right


# display bounds of the popup in its own coords (flash width / height used by updateLocation)
func _bar_bounds() -> Rect2:
	var r := Rect2()
	for p: String in _bar.nodes:
		var n: Control = _bar.nodes[p]
		if n is TextureRect:
			var b := Rect2(n.position, n.size)
			r = b if r.size == Vector2.ZERO else r.merge(b)
	return r


func _bar_k() -> float:
	return GameConfig.ui_scale(get_viewport().get_visible_rect().size)


# NarratorUIItem.updateLocation: UPPER_LEFT x 0, UPPER_RIGHT x = stageWidth - width - 15, y = 35 (hidden: -height)
func _bar_pos(shown: bool) -> Vector2:
	var vp := get_viewport().get_visible_rect().size
	var k := _bar_k()
	var o: Array = _bar.layout.get("origin", [0, 0])
	var reg := Vector2(o[0], o[1])          # symbol origin inside the screen control
	var b := _bar_bounds()
	var x := (vp.x - b.size.x * k - 15.0 * k) if _bar_right else 0.0
	var y := 35.0 * k if shown else -(b.end.y - reg.y) * k
	return Vector2(x, y) - reg * k


func _show_bar(text: String, right: bool) -> void:
	if text == "" or _bar_label == null:
		return
	_bar_label.text = text
	_bar_right = right
	_flip(right)
	_bar.scale = Vector2.ONE * _bar_k()
	_bar.visible = true
	var tw := _bar.create_tween()
	if not _bar_shown:   # slides down from above the stage in 0.5 s (TweenLite default Quad.easeOut)
		_bar.position = _bar_pos(false)
		tw.tween_property(_bar, "position", _bar_pos(true), 0.5).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	else:
		_bar.position = _bar_pos(true)
	_bar_shown = true


func _hide_bar() -> void:
	if _bar and _bar_shown:
		_bar_shown = false
		var tw := _bar.create_tween()
		tw.tween_property(_bar, "position", _bar_pos(false), 0.5)
		tw.tween_callback(func():
			if not _bar_shown:
				_bar.visible = false)


static func _clip_bounds(lib: Dictionary, cid: String) -> Rect2:
	var r := Rect2()
	for e: Array in lib.clips.get(cid, [[]])[0]:
		var im: Variant = lib.images.get(e[1])
		if im is Dictionary:
			var b := Rect2(Vector2(e[6], e[7]) + Vector2(im.pos[0], im.pos[1]) * Vector2(e[2], e[5]), Vector2(im.size[0], im.size[1]) * Vector2(e[2], e[5]))
			r = b if r.size == Vector2.ZERO else r.merge(b)
	return r


func _process(delta: float) -> void:
	_arrow_t += delta
	var at: Variant = g.target_screen_pos(_arrow_code) if active and _arrow_code != "" else null
	_arrow.visible = at != null
	if at != null:   # tip of the arrow on the target point (TutorialHighlighter: x - w/2, y - h)
		var k := _bar_k()
		var b: Rect2 = _arrow.get_meta("bounds", Rect2(-20, -40, 40, 40))
		_arrow.scale = Vector2(k, k)
		_arrow.position = (at as Vector2) - Vector2(b.get_center().x, b.end.y) * k
