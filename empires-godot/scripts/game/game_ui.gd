class_name GameUi
extends RefCounted

# fills the M3 screens with live sim data and turns their button actions into backend calls

const STORE_TAB_SLOTS := {"Houses": 1, "Military": 2, "Industry": 3, "Government": 4, "Units": 5, "Decorations": 8}
const PER_PAGE := 8

var g: Game
var _queue: Array = []        # pending popups [kind, arg]
var _store_tab := "Houses"
var _store_page := 0


func _init(game: Game) -> void:
	g = game
	g.dialogs.closed.connect(func(_id): _next_popup())


static func tex(path: Variant) -> Texture2D:
	return load(path) if path is String and path != "" else null


func res_icon(kind: String) -> Texture2D:
	return tex(Catalog.data.get("resource_icons", {}).get(kind))


# ------------------------------------------------------------------ popups queue

func queue_level_up(level: int) -> void:
	_queue.append(["levelup", level])
	_next_popup()


func queue_quest_complete(name: String) -> void:
	_queue.append(["quest_complete", name])
	_next_popup()


func _next_popup() -> void:
	if _queue.is_empty() or not g.dialogs.stack.is_empty():
		return
	# quest / level popups wait for the home island (not over the strategic map, pre-battle or a battle)
	if (g.strategic and is_instance_valid(g.strategic)) or (g.battle and is_instance_valid(g.battle)):
		return
	var e: Array = _queue.pop_front()
	match e[0]:
		"levelup": _open_level_up(e[1])
		"quest_complete": _open_quest_complete(e[1])


func _open_level_up(level: int) -> void:
	var scr := g.dialogs.open("levelup")
	scr.set_text("congratulations_tf", ("You've Reached Level %d!" % level).to_upper())   # video 1:12
	scr.set_text("share_bt/generic_tf", "Share Rewards!")
	scr.set_text("note_tf", "Only friends who play Empires & Allies will see this post.")
	var unlocked := []
	for n: String in Catalog.data.items:
		var it: Dictionary = Catalog.data.items[n]
		if it.level == level and it.art_ok and it.reference_name == null:
			unlocked.append(n)
	var inst := scr.instances("unlock")
	var n := mini(unlocked.size(), inst.size())
	# PU_LevelUp odd/even rows: the unlocks sit centred under "Now Available" (one Parliament = middle)
	var span: float = (inst[-1].pos[0] - inst[0].pos[0]) if inst.size() > 1 else 0.0
	var step: float = span / maxf(inst.size() - 1, 1)
	var x0: float = inst[0].pos[0] + (span - step * (n - 1)) * 0.5 if not inst.is_empty() else 0.0
	for k in n:
		var c := scr.instantiate("unlock", Vector2(x0 + step * k, inst[k].pos[1]))
		c.set_text("itemName_tf", Catalog.item_name(unlocked[k]))
		c.set_slot("icon", Catalog.icon(unlocked[k]))
	scr.set_text("canpurchase_tf", "Now Available:" if not unlocked.is_empty() else "")
	scr.action.connect(func(a, _s):
		if a == "ok":
			g.dialogs.close(scr))


func _open_quest_complete(name: String) -> void:
	var q: Dictionary = GameData.quest(name)
	if q.get("_hideCompleteDialog") == "true":
		g.tut("quest_complete_popup", name)
		_next_popup()
		return
	var scr := g.dialogs.open("quest_complete")
	scr.set_text("title_tf", Catalog.t(q.get("_title", name)))
	scr.set_text("goal_tf", "Goal Completed!")
	scr.set_text("popupBox_tf", Catalog.t(q.get("_complete", ""), ""))
	scr.set_text("accept_bt/generic_tf", "Okay")
	scr.set_text("note_tf", "")
	# uiloader_mc is the quest giver (advisor item questNormal image, default a01), drawn at its own size;
	# the quest's button icon belongs to the left list, not here
	var adv: Dictionary = Catalog.data.get("advisors", {}).get(q.get("_advisorId", "a01"), Catalog.data.get("advisors", {}).get("a01", {}))
	scr.set_slot("uiloader_mc", tex(adv.get("questNormal", "")))
	var ul: Variant = scr.nodes.get("uiloader_mc")
	if ul is TextureRect:
		(ul as TextureRect).stretch_mode = TextureRect.STRETCH_KEEP
	var inst := scr.instances("reward")
	var rewards := SimUtil.simple_list(q.get("reward"))
	# rewards_odd / rewards_even: the row is centred under "Reward:" (one reward = the middle card)
	var n := mini(rewards.size(), 3)
	var rt: Control = scr.nodes.get("title01_tf")
	var cx: float = (rt.position.x + rt.size.x * 0.5) if rt else 251.0
	for k in n:
		var r: Dictionary = rewards[k]
		var pos := Vector2(cx + (k - (n - 1) * 0.5) * 110.0, inst[0].pos[1] if not inst.is_empty() else 207.0)
		var c := scr.instantiate("reward", pos)
		c.set_text("name_tf", _reward_text(r))
		c.set_slot("uiloader_mc", _reward_icon(r))
	_on_closed(scr, "quest_complete_popup", name)
	scr.action.connect(func(a, _s):
		if a == "ok":
			g.dialogs.close(scr))


func _reward_text(r: Dictionary) -> String:
	var t: String = r.get("_type", r.get("-type", ""))
	var n := SimUtil.i(r.get("_count", r.get("-count", 1)))
	if t == "item":
		return "%d %s" % [n, Catalog.item_name(GameData.item_by_code(r.get("_item", "")).get("-name", ""))]
	return "%d %s" % [n, t.capitalize() if t != "xp" else "XP"]


func _reward_icon(r: Dictionary) -> Texture2D:
	var t: String = r.get("_type", r.get("-type", ""))
	if t == "item":
		return Catalog.icon(GameData.item_by_code(r.get("_item", "")).get("-name", ""))
	return res_icon(t)


# ------------------------------------------------------------------ store

func open_store(tab := "") -> void:
	if tab != "":
		_store_tab = tab
	_store_page = 0
	var scr := g.dialogs.open("store")
	for t: String in STORE_TAB_SLOTS:
		scr.set_slot("storeDialog_mc/tab%d/icon" % STORE_TAB_SLOTS[t], tex(Catalog.data.store.get(t, {}).get("icon")))
	for i in 10:
		if not i in STORE_TAB_SLOTS.values():
			scr.show_path("storeDialog_mc/tab%d" % i, false)
	# the tab buttons are blank 165 px boxes spaced 64 px apart: hit area = a 64 px column around each icon
	for t: String in STORE_TAB_SLOTS:
		var b: Variant = scr.nodes.get("storeDialog_mc/tab%d" % STORE_TAB_SLOTS[t])
		var ic: Variant = scr.nodes.get("storeDialog_mc/tab%d/icon" % STORE_TAB_SLOTS[t])
		if b is Control and ic is Control:
			var c: Vector2 = (ic as Control).position + (ic as Control).size * 0.5
			(b as Control).position = c - Vector2(32, 34)
			(b as Control).size = Vector2(64, 60)
	scr.action.connect(_on_store_action.bind(scr))
	_fill_store(scr)
	g.tut("store_open")


func _fill_store(scr: UiScreen) -> void:
	for c in scr.get_children():
		if c is UiScreen:
			c.queue_free()
	scr.set_text("storeDialog_mc/title_mc", Catalog.t(_store_tab + "MenuTitle", _store_tab) if false else "Build")
	var entries: Array = Catalog.data.store.get(_store_tab, {}).get("items", [])
	var inst := scr.instances("card")
	var start := _store_page * PER_PAGE
	for k in range(start, mini(start + PER_PAGE, entries.size())):
		var name: String = entries[k]
		var it := Catalog.item(name)
		var i: Dictionary = inst[k - start]
		var card := scr.instantiate("card", Vector2(i.pos[0], i.pos[1]), Vector2(i.scale[0], i.scale[1]))
		card.set_meta("item", name)
		card.set_text("itemCard_mc/itemName_tf", Catalog.item_name(name))
		card.set_slot("itemCard_mc/icon", Catalog.icon(name))
		var costs: Array = []
		for key: String in ["-coins", "-wood", "-oil", "-cash"]:
			if it.cost.has(key):
				costs.append([key.substr(1), SimUtil.ipipe(it.cost[key])])
		for j in 3:
			card.set_text("itemCard_mc/resource_tf_%d" % j, str(costs[j][1]) if j < costs.size() else "")
			card.set_slot("itemCard_mc/resourceIcon_mc_%d" % j, res_icon(costs[j][0]) if j < costs.size() else null)
		var locked: bool = it.level > int(g.sim.player().level)
		card.show_path("itemCard_mc/buy_bt", false)
		card.show_path("itemCard_mc/green_bt", false)
		card.show_path("itemCard_mc/build_bt", not locked)
		card.show_path("itemCard_mc/locked_mc", locked)
		card.set_text("itemCard_mc/label_tf_0", "Requires Level %d" % it.level if locked else "")
		card.set_text("itemCard_mc/cost_tf", "")


func _on_store_action(a: String, src: UiScreen, scr: UiScreen) -> void:
	Sfx.play("panelover")
	if a.begins_with("tab"):
		var idx := int(a.substr(3))
		for t: String in STORE_TAB_SLOTS:
			if STORE_TAB_SLOTS[t] == idx:
				_store_tab = t
				_store_page = 0
				_fill_store(scr)
	elif a == "next" or a == "prev":
		var n: int = Catalog.data.store.get(_store_tab, {}).get("items", []).size()
		_store_page = clampi(_store_page + (1 if a == "next" else -1), 0, maxi(0, (n - 1) / PER_PAGE))
		_fill_store(scr)
	elif a == "build" and src.has_meta("item"):
		var name: String = src.get_meta("item")
		if not can_afford(Catalog.item(name).cost):
			Feedback.toast(g.dialogs, "Not enough resources", 0)
			return
		g.dialogs.close(scr)
		g.tut("store_click", Catalog.item(name).code)
		g.tut("market_buy", Catalog.item(name).code)
		g.placement.start(name, false)


func can_afford(cost: Dictionary) -> bool:
	var r: Dictionary = g.sim.world().resources
	for key: String in ["-coins", "-wood", "-oil"]:
		if cost.has(key) and SimUtil.ipipe(cost[key]) > int(r[key.substr(1)]):
			return false
	if cost.has("-cash") and SimUtil.ipipe(cost["-cash"]) > int(g.sim.player().cash):
		return false
	return true


# ------------------------------------------------------------------ contracts

func open_contract(obj: Dictionary, options: Array) -> void:
	var farm: bool = GameData.item_by_name(obj.itemName).get("-subtype") == "production"
	var scr := g.dialogs.open("resource_contract" if farm else "units_contract")
	scr.set_text("title_tf", Catalog.item_name(obj.itemName))
	# contract screens use "<Building>_Subtitle" (Barracks_Subtitle, SmallFarm_Subtitle; video 1:06)
	var sub := ""
	for key: String in [str(obj.itemName).replace(" ", ""), str(obj.itemName).split(" ")[0], str(obj.itemName).rstrip(" 0123456789").replace(" ", "")]:
		if sub == "" and Catalog.l10n.has(key + "_Subtitle"):
			sub = Catalog.l10n[key + "_Subtitle"]
	scr.set_text("subtitle_tf", sub if sub != "" else Catalog.t(obj.itemName + "_description", ""))
	var inst := scr.instances("card")
	var t: Dictionary = scr.templates.card
	var bbox := UiGallery._bbox(t.get("items", []))
	var origin := Vector2(inst[0].pos[0], inst[0].pos[1]) if not inst.is_empty() else Vector2(40, 120)
	for k in mini(options.size(), 4):
		var name: String = options[k]
		var it := Catalog.item(name)
		var card := scr.instantiate("card", origin + Vector2((k % 2) * (bbox.size.x + 8), (k / 2) * (bbox.size.y + 8)) - bbox.position)
		card.set_meta("item", name)
		card.set_text("itemName_tf", Catalog.item_name(name))
		card.set_slot("icon", Catalog.icon(name))
		var locked: bool = it.level > int(g.sim.player().level)
		var coins := SimUtil.ipipe(it.cost.get("-coins", "0"))
		var dur := SimStateMachine.parse_duration(str(it.duration)) if it.duration != null else 0.0
		var dtext := "%d mins" % int(dur / 60) if dur >= 60 else "%d secs" % int(dur)
		if farm:
			card.set_text("detail_mc/resource0_tf", str(coins))
			card.set_slot("detail_mc/resourceIcon0", res_icon("coins"))
			card.set_text("detail_mc/costTitle_tf", "Costs")
			card.set_text("detail_mc/rewardTitle_tf", "Produces")
			card.set_slot("detail_mc/resourceIcon1", res_icon("coins"))
			card.set_text("detail_mc/resource1_tf", "")
			card.show_path("buy_bt", false)
		else:
			card.set_text("detail_mc/resource0_tf", str(coins))
			card.set_slot("detail_mc/resourceIcon0", res_icon("coins"))
			card.set_text("detail_mc/resource1_tf", "")
			card.set_text("detail_mc/resource2_tf", "")
			card.set_text("strength_mc/strength_tf", str(it.strength) if it.strength != null else "")
			card.show_path("tierRating_mc", false)   # tier surfacing was off in the video
			card.set_text("detail_mc/class_tf", "Class")
			card.set_text("detail_mc/against_tf", "Great Against")
			# class icon + the classes it beats (UnitClass icons, blue)
			var classes: Dictionary = Catalog.data.get("unit_classes", {})
			var cls: String = str(it.get("unit_class", ""))
			card.set_slot("detail_mc/classIcon", tex(classes.get(cls, {}).get("icon", "")))
			var good: Array = classes.get(cls, {}).get("good", []).filter(func(c): return classes.has(c) and not str(c).begins_with("mega"))
			for i in 3:
				card.set_slot("detail_mc/against_mc/against%d" % i, tex(classes.get(good[i], {}).get("icon", "")) if i < good.size() else null)
			card.show_path("emp_bt", false)
			card.show_path("unlock_bt", false)
		card.set_text("detail_mc/duration_tf", dtext)
		card.set_text("build_bt/generic_tf", "Select")
		card.show_path("build_bt", not locked)
		card.show_path("locked_mc", locked)
		card.show_path("detail_mc", not locked)
		card.set_text("level_tf", "Requires Level %d" % it.level if locked else "")
	g.tut("contract_open")
	scr.action.connect(func(a, src):
		if a == "select" and src.has_meta("item"):
			var name: String = src.get_meta("item")
			if not can_afford(Catalog.item(name).cost):
				Feedback.toast(g.dialogs, "Not enough coins", 0)
				return
			g.tut("contract_buy", Catalog.item(name).code)
			g.dialogs.close(scr)
			g.act("setState", obj, {"referenceItem": Catalog.item(name).code}))


# ------------------------------------------------------------------ speed up / work in progress

func open_speed_up(obj: Dictionary, st: Dictionary, dur: float) -> void:
	var scr := g.dialogs.open("speed_up")
	var ref_name := Catalog.item_name(GameData.reference_item(obj).get("-name", obj.itemName))
	scr.set_text("card_mc/itemName_tf", ref_name)
	scr.set_slot("card_mc/icon", Catalog.icon(GameData.reference_item(obj).get("-name", obj.itemName)))
	var left := maxf(0.0, float(obj.get("lastUpdated", 0)) / 1000.0 + dur - g.now())
	scr.set_text("card_mc/countdown_tf", "%02d:%02d" % [int(left) / 60, int(left) % 60])
	scr.set_text("title_tf", "Work In Progress")
	scr.set_text("popupBox_tf", "You can take the following actions")
	scr.set_text("finish_bt/generic_tf", "Finish for 1")
	scr.set_text("generic_02_tf", "Pay 1 Point to finish the work")
	scr.set_text("cancel_bt/generic_tf", "Stop Work")
	scr.show_path("speedup_bt", false)
	scr.show_path("generic_01_tf", false)
	scr.show_path("generic_03_tf", false)
	scr.action.connect(_on_speed_up_action.bind(scr, obj))


func _on_speed_up_action(a: String, _src: UiScreen, scr: UiScreen, obj: Dictionary) -> void:
	if a == "finish":
		if int(g.sim.player().cash) < 1:
			Feedback.toast(g.dialogs, "Not enough cash", 0)
			return
		g.dialogs.close(scr)
		g.sim.player().cash -= 1
		g.act("speedUp", obj)
	elif a == "stop":
		g.dialogs.close(scr)
		g.act("setState", obj, {"cancel": true})


# ------------------------------------------------------------------ inventory

func open_inventory() -> void:
	var scr := g.dialogs.open("inventory")
	for i in 10:   # inventory tabs are not used in this build (video 17:28 shows one page)
		scr.show_path("tab%d" % i, false)
	var inv: Dictionary = g.sim.player().inventory.items
	var names := []
	for code: String in inv:
		var gi := GameData.item_by_code(code) if GameData.has_code(code) else {}
		if not gi.is_empty() and Catalog.item(gi["-name"]).get("art_ok", false) and SimUtil.i(inv[code]) > 0 \
				and gi.get("-placeable") == "true":
			names.append([gi["-name"], SimUtil.i(inv[code])])
	var inst := scr.instances("card")
	for k in mini(names.size(), inst.size()):
		var c := scr.instantiate("card", Vector2(inst[k].pos[0], inst[k].pos[1]), Vector2(inst[k].scale[0], inst[k].scale[1]))
		c.set_meta("item", names[k][0])
		c.set_text("itemCard_mc/itemName_tf", "%s x%d" % [Catalog.item_name(names[k][0]), names[k][1]])
		c.set_slot("itemCard_mc/icon", Catalog.icon(names[k][0]))
	g.tut("inventory_open")
	_on_closed(scr, "inventory_closed")
	scr.action.connect(func(a, src):
		if a == "use" and src.has_meta("item"):
			g.dialogs.close(scr)
			g.placement.start(src.get_meta("item"), true))


# ------------------------------------------------------------------ quests

# QuestManagerPopup (PU_QuestManager.swf): QuestCard list of the visible quests on the left (button icon +
# done/total tasks, selected frame), the advisor's questNormal image in the masked uiloader_mc, the quest hint in
# popupBox_tf (the speech bubble), task rows and reward cards centred under "Reward:"
func open_quest(name: String) -> void:
	var q: Variant = GameData.quest(name)
	if not q is Dictionary:
		return
	var scr := g.dialogs.open("quests")
	scr.set_text("title_tf", "My Quests")
	_on_closed(scr, "popup_continue", name)
	scr.set_meta("rows", [])
	_quest_cards(scr, name)
	_quest_details(scr, name)


func _quest_cards(scr: UiScreen, current: String) -> void:
	var open := g.sim.quests.session_quests().filter(func(e): return not e.complete)
	var inst := scr.instances("qcard")
	var o := Vector2(inst[0].pos[0], inst[0].pos[1]) if not inst.is_empty() else Vector2(30, 90)
	for c in scr.get_children():
		if c is UiScreen and c.has_meta("qcard"):
			c.queue_free()
	for i in mini(open.size(), 6):   # NUM_CARDS_PER_PAGE, CARD_VERTICAL_OFFSET -3, CARD_VERTICAL_SPACING 69
		var e: Dictionary = open[i]
		var qd: Dictionary = GameData.quest(e.name)
		var c := scr.instantiate("qcard", o + Vector2(0, -3 + i * 69))
		c.set_meta("qcard", e.name)
		c.set_slot("icon_mc", tex(Catalog.data.quest_icons.get(qd.get("_buttonIcon", ""))))
		var tasks := SimQuests.get_tasks(qd)
		var done := 0
		for k in tasks.size():
			if k < e.progress.size() and int(e.progress[k]) >= SimUtil.i(tasks[k]["_total"]):
				done += 1
		c.set_text("count_tf", "%d/%d" % [done, tasks.size()])
		var sel: bool = e.name == current
		c.show_path("frame_default_selected", sel)
		c.show_path("highlightSelect", sel)
		c.show_path("frame_default", not sel)
		var qn: String = e.name
		c.action.connect(func(a, _s):
			if a == "qcard":
				_quest_cards(scr, qn)
				_quest_details(scr, qn))


func _quest_details(scr: UiScreen, name: String) -> void:
	var q: Dictionary = GameData.quest(name)
	var sq: Dictionary = {}
	for e: Dictionary in g.sim.quests.session_quests():
		if e.name == name:
			sq = e
	for c: Node in scr.get_meta("rows", []):
		if is_instance_valid(c):
			c.queue_free()
	var rows := []
	scr.set_text("header_tf", Catalog.t(q.get("_title", name)))
	scr.set_text("rewards_tf", "Reward:")
	scr.set_text("popupBox_tf", Catalog.t(q.get("_hint", ""), Catalog.t(q.get("_desc", ""), "")))   # textObj.hint
	var adv: Dictionary = Catalog.data.get("advisors", {}).get(q.get("_advisorId", "a01"), Catalog.data.get("advisors", {}).get("a01", {}))
	scr.set_slot("uiloader_mc", tex(adv.get("questNormal", "")))
	var ul: Variant = scr.nodes.get("uiloader_mc")
	if ul is TextureRect:   # loaded at native size from the loader's top-left; the mask shows the bust
		(ul as TextureRect).stretch_mode = TextureRect.STRETCH_KEEP
	var tasks := SimQuests.get_tasks(q)
	var inst := scr.instances("task")
	var t: Dictionary = scr.templates.task
	var bbox := UiGallery._bbox(t.get("items", []))
	var o := Vector2(inst[0].pos[0], inst[0].pos[1]) if not inst.is_empty() else Vector2(120, 140)
	for k in mini(tasks.size(), 3):
		var tk: Dictionary = tasks[k]
		var c := scr.instantiate("task", o + Vector2(0, k * (bbox.size.y + 4)))
		rows.append(c)
		var prog: int = sq.progress[k] if sq.has("progress") and k < sq.progress.size() else 0
		c.set_text("name_tf", Catalog.t(tk.get("_desc", ""), tk.get("_action", "")))
		c.set_text("progress_tf", "(%d/%d)" % [prog, SimUtil.i(tk["_total"])])
		c.set_slot("icon_mc", tex(Catalog.data.quest_icons.get(tk.get("_icon", ""))))
		c.show_path("check_mc", prog >= SimUtil.i(tk["_total"]))
		c.show_path("accept_bt", false)
	var rinst := scr.instances("reward")
	var rewards := SimUtil.simple_list(q.get("reward"))
	var n := mini(rewards.size(), 4)
	var rt: Control = scr.nodes.get("rewards_tf")
	var cx: float = (rt.position.x + rt.size.x * 0.5) if rt else 395.0
	var cw := 118.0   # rewardCard width (title 116)
	var y: float = rinst[0].pos[1] if not rinst.is_empty() else 406.0
	for k in n:   # rewards_four row centred under "Reward:"
		var c := scr.instantiate("reward", Vector2(cx - cw * 0.5 + (k - (n - 1) * 0.5) * cw, y))
		rows.append(c)
		var r: Dictionary = rewards[k]
		c.set_text("value_tf", str(SimUtil.i(r.get("_count", 1))))
		c.set_text("title_tf", _reward_text(r).split(" ", true, 1)[-1])
		c.set_slot("icon", _reward_icon(r))
	scr.set_meta("rows", rows)


# ------------------------------------------------------------------ name your empire

func open_name_nation() -> void:
	var scr := g.dialogs.open("name_nation")
	var edit := LineEdit.new()
	var lbl: Control = scr.nodes.get("input_tf")
	edit.text = str(g.sim.user().userInfo.get("worldName", "Rising Empire"))
	edit.max_length = 23
	if lbl:
		edit.position = lbl.position
		edit.size = lbl.size
		lbl.visible = false
	scr.add_child(edit)
	scr.set_text("title_tf", "Congratulations!")
	scr.set_text("subtitle_tf", "Name your Empire!")
	scr.set_text("detail_tf", "23 Characters Max")
	scr.set_text("accept_bt/generic_tf", "Save")
	scr.show_path("viral_bt", false)
	scr.action.connect(func(a, _s):
		if a == "save" and edit.text.strip_edges() != "":
			g.call_service("UserService.setWorldName", [edit.text.strip_edges()])
			g.dialogs.close(scr))
	_on_closed(scr, "new_nation_continue")


# ------------------------------------------------------------------ crew (Staff your Parliament)

func open_crew(obj: Dictionary) -> void:
	var tpl := GameData.crew_template(obj.itemName)
	var keys: Array = SimUtil.simple_list(tpl.get("position", [])).map(func(p): return p.get("-key", ""))
	var scr := g.dialogs.open("crew")
	scr.set_text("title_tf", "Staff your %s" % Catalog.item_name(obj.itemName))
	scr.set_text("description_tf", "Government Buildings need to be staffed with employees. Hire your friends to work in your %s. The more times your crew visits, the bigger the bonus you'll receive!" % Catalog.item_name(obj.itemName))
	scr.set_slot("icon", Catalog.icon(obj.itemName))
	var t: Dictionary = scr.templates.get("slot", {})
	var bbox := UiGallery._bbox(t.get("items", []))
	var crew: Array = obj.get("crewInfo", [])
	for k in keys.size():
		var c := scr.instantiate("slot", Vector2(40 + k * (bbox.size.x + 20), 120) - bbox.position)
		c.set_meta("index", k)
		c.set_text("itemName_tf", Catalog.t(keys[k], str(keys[k]).capitalize()))
		var filled := k < crew.size()
		c.show_path("green_bt", not filled)
		c.show_path("finish_bt", false)
		c.set_text("green_bt/generic_tf", "Buy for 3")
		c.set_text("fillPosition_mc/count_tf", "" if filled else "Fill position")
		if filled:
			c.set_slot("profileloader_mc", tex(Catalog.data.get("ally_portraits", {}).get(str(crew[k]), "")))
	var full := crew.size() >= keys.size()
	scr.set_text("build_bt/generic_tf", "Finish Building" if full else "Hire Friends")
	scr.action.connect(func(a, src):
		if a == "hire":
			g.dialogs.close(scr)
			if full:
				g.act("setState", obj)
			else:
				var friends: Array = (g.sim.user().get("neighbors", []) as Array).map(func(n): return n.get("uid"))
				g.call_service("RequestService.crewRequest", [friends, obj.id, obj.itemName, "crew"])
				open_crew(g.sim.lookup_object(obj.id))
		elif a == "buy_slot" and src.has_meta("index"):
			if int(g.sim.player().cash) < 3:
				Feedback.toast(g.dialogs, "Not enough cash", 0)
				return
			g.sim.player().cash -= 3
			g.dialogs.close(scr)
			g.call_service("WorldService.performAction", ["staffPosition", {"id": obj.id, "position": obj.position,
				"itemName": obj.itemName}, [{"index": src.get_meta("index")}]])
			open_crew(g.sim.lookup_object(obj.id)))


# ------------------------------------------------------------------ tutorial dialogs

func _on_closed(scr: UiScreen, ev: String, arg: Variant = null) -> void:
	scr.tree_exiting.connect(func(): g.tut(ev, arg))


func open_speech(speech_id: String) -> void:
	var scr := g.dialogs.open("speech")
	if scr == null:
		return
	scr.set_text("generic_tf", Catalog.t(speech_id + "_Body", ""))
	scr.set_text("exit_bt/generic_tf", "Continue")
	scr.action.connect(func(a, _s):
		if a == "continue":
			g.dialogs.close(scr))
	_on_closed(scr, "speech_continue")


func open_letter(letter_id: String) -> void:
	var lt := {}
	for l: Dictionary in SimUtil.simple_list(GameData.settings.get("letters", {}).get("letter", [])):
		if l.get("-id") == letter_id:
			lt = l
	var scr := g.dialogs.open("letter")
	if scr == null:
		return
	scr.set_text("title_tf", Catalog.t(lt.get("-title", ""), "Classified"))
	scr.set_text("generic_tf", Catalog.t(lt.get("-desc", ""), ""))
	scr.set_text("stamp_mc/generic_tf", str(Catalog.l10n.get(lt.get("-stampText", ""), "")))   # no raw keys
	scr.show_path("stamp_mc", Catalog.l10n.has(lt.get("-stampText", "")))
	for k in ["name_tf", "height_tf", "age_tf", "role_tf"]:
		scr.set_text(k, "")
	scr.set_text("accept_bt/generic_tf", "Close")
	var v: Dictionary = Catalog.data.get("villains", {}).get(lt.get("-villain", ""), {})
	scr.set_slot("villainPortrait_mc/villainloader_mc", tex(v.get("portrait", v.get("icon100", ""))))
	_on_closed(scr, "letter_close")


func open_episode(ep_id: String) -> void:
	var ep := {}
	for e: Dictionary in SimUtil.simple_list(GameData.settings.get("episodes", {}).get("episode", [])):
		if e.get("-id") == ep_id:
			ep = e
	var scr := g.dialogs.open("episode")
	if scr == null:
		return
	scr.set_text("title_tf", Catalog.t(ep.get("-title", ""), ""))   # two-line episode title
	scr.set_text("description_tf", Catalog.t(ep.get("-body", ""), ""))
	scr.set_slot("iconLoader", tex(Catalog.data.get("episodes", {}).get(ep_id, "")))
	scr.set_text("close_bt/generic_tf", "Continue")
	_on_closed(scr, "episode_continue")


func open_allies_joined() -> void:
	var scr := g.dialogs.open("speech")
	if scr == null:
		return
	var names: Array = (g.sim.user().get("neighbors", []) as Array).map(func(n): return str(GameData.allies.get(SimUtil.s(n.get("uid")), {}).get("friend", {}).get("first_name", "Ally")))
	scr.set_text("generic_tf", "Add Allies to your Empire! %s have joined your empire as allies. Together we will defeat the Dark Alliance!" % ", ".join(names))
	scr.set_text("exit_bt/generic_tf", "Continue")
	scr.action.connect(func(a, _s):
		if a == "continue":
			g.dialogs.close(scr))
	_on_closed(scr, "invite_continue")


func set_store_tab(label: String) -> void:
	if not STORE_TAB_SLOTS.has(label):
		return
	_store_tab = label
	_store_page = 0
	for e: Dictionary in g.dialogs.stack:
		if e.id == "store":
			_fill_store(e.screen)
