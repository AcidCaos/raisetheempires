class_name SimServices
extends RefCounted

# port of the empires-server.py request handlers (non-battle). Backend.call() dispatches the
# original AMF service names here; responses keep the server's shape {errorType, userId, metadata, data}.

const OFFLINE_UID := 100001
const SAVE_VERSION := "0.08a.2026_11_03"
const TEMPLATE_PATH := "res://data/sim/new_user_template.json"
const STEELE_ID := -1
const MIN_ADMIN_ID := -1
const MAX_ADMIN_ID := 123
const STANDARD_RESOURCES := ["coins", "oil", "wood", "aluminum", "copper", "gold", "iron", "uranium"]

var s: Sim


func _init(sim: Sim) -> void:
	s = sim


static func response(meta: Dictionary, data: Variant = []) -> Dictionary:
	return {"errorType": 0, "userId": 1, "metadata": meta, "data": data}


static func new_meta() -> Dictionary:
	return {"newPVE": 0}


# ------------------------------------------------------------------ user

# init_user(): generated from the python server by tools/record_oracle.py (exact same template)
func init_user() -> Dictionary:
	var t: Variant = SimUtil.load_json(TEMPLATE_PATH)
	var user: Dictionary = SimUtil.normalize(t)
	user.userInfo.player.uid = OFFLINE_UID
	user.userInfo.player.lastEnergyCheck = s.now()
	user.userInfo.world.objects = GameData.initial_island.objects.duplicate(true)
	user.userInfo.world.roadData = GameData.initial_island.roads.duplicate(true)
	user.neighbors = allies_info()
	return user


func allies_info() -> Array:
	var out := []
	for ally: Dictionary in GameData.allies.values():
		if ally.get("info") and ally.get("neighbor"):
			out.append(ally.info)
	return out


func user_response() -> Dictionary:
	var new_quests := []
	var meta: Dictionary
	if s.session.has("user_object"):
		var user: Dictionary = s.session.user_object
		user.userInfo.player.uid = OFFLINE_UID
		user.neighbors = allies_info()
		meta = {"newPVE": 0, "QuestComponent": s.quests.session_quests().filter(func(e): return e.complete == false)}
	else:
		s.session.user_object = init_user()
		s.session.quests = []
		s.session.save_version = SAVE_VERSION
		s.session.original_save_version = SAVE_VERSION
		s.session.saved_on = s.now()
		meta = {"newPVE": 0, "QuestComponent": []}
		s.quests.new_quest_with_sequels("Q0516", new_quests, meta)

	s.replenish_energy()
	s.session.battle = null
	s.session.fleets = {}
	s.session.population = s.lookup_yield()
	if not s.session.has("market"):
		s.session.market = {}
	s.user().experiments.empire_combataicancritical = 2
	for idx: int in [156, 157, 181, 182, 206, 207]:
		s.unlock_expansion(idx)

	var inv: Dictionary = s.player().inventory.items
	for pair: Array in [["B01", 20], ["B05", 25], ["B18", 25], ["B04", 25], ["B23", 25], ["B17", 25]]:
		if SimUtil.i(inv.get(pair[0], 0)) < pair[1]:
			inv[pair[0]] = pair[1]
	if int(s.player().xp) > 1880:
		if not s.world().objects.any(func(o): return o.itemName == "MechLab"):
			if SimUtil.i(inv.get("TL01", 0)) < 1:
				inv["TL01"] = 1

	s.quests.handle_quest_progress(meta, s.quests.progress_inventory_count())
	s.quests.handle_quest_progress(meta, s.quests.progress_neighbor_count())
	s.quests.handle_quest_progress(meta, s.quests.progress_upgrades_count())
	s.quests.activate_unlocked_quests(new_quests, meta)

	for n: Dictionary in s.user().neighbors:
		if SimUtil.s(n.get("uid")) in [str(MIN_ADMIN_ID), str(MAX_ADMIN_ID)]:
			n.level = int(s.player().level) + 5

	s.user().completedQuests = s.quests.session_quests().filter(func(e): return e.complete == true).map(func(e): return e.name)
	SimQuests.merge_quest_progress(new_quests, meta.QuestComponent)
	SimQuests.merge_quest_progress(new_quests, s.quests.session_quests())
	return {"errorType": 0, "userId": OFFLINE_UID, "metadata": meta, "data": s.user()}


func tutorial_progress(step: String) -> Dictionary:
	var meta := new_meta()
	if step == "tut_step_inviteFriendsEndPauseTutorial":
		s.quests.handle_quest_progress(meta, s.quests.progress_neighbor_count())
	SimQuests.merge_quest_progress(meta.get("QuestComponent", []), s.quests.session_quests())
	s.player().tutorialProgress = step
	return response(meta)


# ------------------------------------------------------------------ world

# params = [step, {id, position, itemName}, [ {referenceItem, isGift, elapsed, cancel, ...} ]]
func perform_action(params: Array) -> Dictionary:
	var step: String = params[0]
	var obj: Dictionary = params[1]
	var extra: Array = params[2] if params.size() > 2 and params[2] is Array else []
	var req2: Variant = extra[0] if extra.size() > 0 else null
	var reference_item: Variant = req2.get("referenceItem") if req2 is Dictionary else null
	var from_inventory: Variant = req2.get("isGift") if req2 is Dictionary else null
	var cancel: Variant = req2.get("cancel") if req2 is Dictionary else null
	var position: Variant = obj.get("position")
	var item_name: Variant = obj.get("itemName")
	var wd := s.world()

	var id: Variant = obj.get("id")
	if step == "place":
		wd.globalObjectId = int(wd.globalObjectId) + 1
		id = wd.globalObjectId
		wd.objects.append({"id": id, "itemName": item_name, "position": position,
			"referenceItem": reference_item, "state": 0})

	var meta := new_meta()
	if step in ["setState", "clear", "move", "speedUp", "add", "list", "remove", "staffPosition"] \
			and not wd.objects.any(func(e): return SimUtil.s(e.id) == SimUtil.s(id)):
		return response(meta, {"id": id})
	if step in ["place", "setState"]:
		s.sm.click_next_state(true, id, meta, step, reference_item, false, false, null, false, null, SimQuests._truthy(cancel))

	if step == "setState":
		var o := s.lookup_object(id)
		if o.get("referenceItem") == null and reference_item != null:
			var ref_item := GameData.item_by_code(str(reference_item).split(":")[0])
			if item_name == "Mastery Factory 01" and SimUtil.i(ref_item.get("masteryTokenCost", "0")) > 0:
				s.player().inventory.items["VTK"] -= SimUtil.i(ref_item.masteryTokenCost)
			else:
				var costs: Dictionary = ref_item.get("cost", {})
				var c := {}
				for k: String in costs:
					if k != "-cash":
						c[k] = costs[k]
				s.sm.do_costs(c)
		o.referenceItem = reference_item

	if step == "clear":
		wd.objects.erase(s.lookup_object(id))
	if step == "move":
		s.lookup_object(id).position = position

	if step == "place":
		var item := GameData.item_by_name(item_name)
		if not from_inventory:
			var costs: Dictionary = item.get("cost", {})
			if item.has("-unitClass"):
				s.sm.do_costs(_only(costs, "-cash"))
			else:
				s.sm.do_costs(costs)
		else:
			var inv: Dictionary = s.player().inventory.items
			if inv.has(item["-code"]):
				inv[item["-code"]] -= 1
				if inv[item["-code"]] <= 0:
					inv.erase(item["-code"])

	if step == "speedUp":
		s.sm.click_next_state(false, id, meta, step, reference_item, true)

	if step == "add":
		var market := s.lookup_object(id)
		refund_market_order(market)
		place_market_order(market, req2, meta)

	var resp := response(meta, {"id": id})
	if step == "list":
		resp.data = [s.lookup_object(id)]
	if step == "remove":
		resp.data = ["success"]
		refund_market_order(s.lookup_object(id))
	if step == "sell":
		for idx in wd.objects.size():
			if wd.objects[idx].position == position:
				wd.objects.remove_at(idx)
				break
	if step == "staffPosition":
		var tpl := GameData.crew_template(item_name)
		var num_slots := SimUtil.simple_list(tpl.position).size()
		var deco := s.lookup_object(id)
		var crew: Array = deco.get("crewInfo", []) + ["-1"]
		deco.crewInfo = crew.slice(0, num_slots)
	if step == "decoCrewBuyOnce":
		var tpl := GameData.crew_template(item_name)
		var num_slots := SimUtil.simple_list(tpl.position).size()
		var crew := []
		crew.resize(num_slots)
		crew.fill("-1")
		s.lookup_object(id).crewInfo = crew
	if step == "randomRewards":
		var r := random_reward(GameData.item_by_name(item_name).get("-code", ""))
		resp.data.data = {"type": r[2], "item": r[0], "count": r[1]}
		if r[2] == "item":
			var inv: Dictionary = s.player().inventory.items
			inv[r[0]] = inv.get(r[0], 0) + r[1]
		elif r[2] == "cash":
			s.player().cash += r[1]
		else:
			wd.resources.coins += r[1]
	return resp


static func _only(d: Dictionary, key: String) -> Dictionary:
	return {key: d[key]} if d.has(key) else {}


func refund_market_order(market: Dictionary) -> void:
	var res: Dictionary = s.world().resources
	if market.get("type") == "resource":
		res[STANDARD_RESOURCES[SimUtil.i(market.item)]] += market.units
	market.type = null
	market.item = null
	market.units = null


func place_market_order(market: Dictionary, order: Dictionary, meta: Dictionary) -> void:
	var res: Dictionary = s.world().resources
	if order.type == "resource":
		res[STANDARD_RESOURCES[SimUtil.i(order.item)]] -= order.units
		s.quests.handle_quest_progress(meta, s.quests.progress_market_added_count(order.units))
	market.type = order.type
	market.item = order.item
	market.units = order.units


# game_settings.randomReward (python random.choices; not reproducible across runtimes)
func random_reward(item_code: String) -> Array:
	var casino: Dictionary = GameData.settings.casino
	for b: Dictionary in SimUtil.simple_list(casino.rewards):
		if b["-item"] != item_code:
			continue
		var names := []
		var weights := []
		var amounts := []
		var types := []
		for r: Dictionary in SimUtil.simple_list(b.reward):
			names.append(r.get("-type") if r.get("-type") != "item" else r.get("-item"))
			weights.append(SimUtil.i(r.get("-weight")))
			amounts.append(SimUtil.i(r.get("-count")))
			types.append(r.get("-type"))
		var total := 0
		for w: int in weights:
			total += w
		var pick := randi() % maxi(total, 1)
		for idx in weights.size():
			pick -= weights[idx]
			if pick < 0:
				return [names[idx], amounts[names.find(names[idx])], types[names.find(names[idx])]]
	return ["coins", 0, "coins"]


func seen_flag(flag: String) -> Dictionary:
	var flags: Dictionary = s.player().seenFlags
	flags[flag] = flags.get(flag, 0) + 1
	return response(new_meta())


func generic_string(param: Variant) -> Dictionary:
	var meta := new_meta()
	var want := SimUtil.s(param)
	s.quests.handle_quest_progress(meta, func(task, progress, i, extra, qn):
		return task["_action"] == "genericString" and SimQuests.equals(task, "_string", want))
	return response(meta)


func streak_bonus(param: Dictionary) -> Dictionary:
	var meta := new_meta()
	s.quests.do_rewards("Streak", {"_type": "coins", "_count": param.amount}, meta)
	return response(meta)


func set_world_name(name: String) -> Dictionary:
	s.user().userInfo.worldName = name
	return response(new_meta())


func update_roads(roads: Array) -> Dictionary:
	s.world().roadData = roads
	return response(new_meta())


func stream_publish(params: Array) -> Dictionary:
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_feed(params[0]))
	return response(meta)


func save_options(options: Dictionary) -> Dictionary:
	s.player().options = options
	return response(new_meta())


func full_screen() -> Dictionary:
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_action("fullscreen"))
	return response(meta)


func view_zoom(zoom: Variant) -> Dictionary:
	var meta := new_meta()
	var want := SimUtil.s(zoom)
	s.quests.handle_quest_progress(meta, func(task, progress, i, extra, qn):
		return task["_action"] == "zoom" and SimQuests.equals(task, "_zoom", want))
	return response(meta)


func select(param: Dictionary) -> Dictionary:
	var meta := new_meta()
	var code: Variant = param.itemCode
	s.quests.handle_quest_progress(meta, func(task, progress, i, extra, qn):
		return task["_action"] == "select" and SimQuests.equals(task, "_item", code))
	return response(meta)


# ------------------------------------------------------------------ visiting / allies

func load_world(params: Array) -> Dictionary:
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_action("visit"))
	var uid := SimUtil.i(params[0])
	var ally: Dictionary
	if uid == int(s.player().uid):
		ally = s.user().userInfo
	else:
		ally = init_user().userInfo
		if uid == STEELE_ID:
			ally.world.sizeX = 100
			ally.world.sizeY = 100
		ally.player.uid = uid
		var src: Dictionary = GameData.allies.get(str(uid), {})
		if src.has("objects"):
			ally.world.objects = src.objects
		if src.has("roads"):
			ally.world.roadData = src.roads
		for k: String in ["expansions", "worldName", "titanName"]:
			if src.has(k):
				ally[k] = src[k]
	ally.pvpMode = params[2] if params.size() > 2 else null
	ally.pvpImmunity = {"expTS": null}
	ally.visitorEnergy = 5
	return response(meta, ally)


# offline: allies are NPC islands, so tending only rewards the visitor (no remote save to store)
func tend_ally(params: Array) -> Dictionary:
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_action("tending"))
	var src: Dictionary = GameData.allies.get(SimUtil.s(params[0]), {})
	if src.has("objects"):
		var save := {"user_object": {"userInfo": {"player": {"playerResourceType": 3},
			"world": {"objects": src.objects.duplicate(true)}}}}
		s.sm.click_next_state(false, params[1], meta, "", null, false, true, save, false, params[2])
	return response(meta)


func accept_tend_ally(params: Array) -> Dictionary:
	var meta := new_meta()
	var reqs: Dictionary = s.user().visitorHelpRequests
	for item: String in str(reqs[params[0]]).split(","):
		s.sm.click_next_state(false, int(item), meta, "", null, false, false, null, true)
	reqs.erase(params[0])
	return response(meta)


func decline_tend_ally(params: Array) -> Dictionary:
	s.user().visitorHelpRequests.erase(params[0])
	return response(new_meta())


func crew_request(params: Array) -> Dictionary:
	var friends: Array = params[0]
	var building := s.lookup_object(params[1])
	if params[3] == "crew":
		var current: Array = building.get("crewInfo", [])
		var tpl := GameData.crew_template(params[2])
		var num_slots := SimUtil.simple_list(tpl.position).size()
		var accept := friends.filter(func(f): return GameData.allies.get(SimUtil.s(f), {}).get("neighbor"))
		var avail := maxi(mini(num_slots - current.size(), num_slots), 0)
		var crew := current + accept.slice(0, avail)
		building.crewInfo = crew.map(func(x): return SimUtil.s(x))
	return response(new_meta())


func part_request(params: Array) -> Dictionary:
	var item := GameData.item_by_name(params[0])
	var inv: Dictionary = s.player().inventory.items
	var n: int = params[3].size()
	inv[item["-code"]] = inv.get(item["-code"], 0) + n
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_gifted_parts(item, n))
	s.quests.handle_quest_progress(meta, s.quests.progress_inventory_count())
	return response(meta)


# ------------------------------------------------------------------ store

func buy_item_response(param: Dictionary) -> Dictionary:
	var meta := new_meta()
	buy_item(meta, param.code, param.amount)
	return response(meta)


func buy_item(meta: Dictionary, code: String, amount: Variant) -> void:
	var item := GameData.item_by_code(code)
	var res: Dictionary = s.world().resources
	var n := SimUtil.i(amount)
	if item.get("-type") == "mercenary" or item.get("-subtype") == "expansion":
		pass
	elif item.has("-resourceType") and item["-resourceType"] != "energy":
		res[item["-resourceType"]] += n * SimUtil.i(item.get("resourceYield", "1"))
	else:
		var inv: Dictionary = s.player().inventory.items
		inv[code] = inv.get(code, 0) + 1
	var costs: Dictionary = item.get("cost", {})
	if costs.has("-cash"):
		s.player().cash -= get_cash_cost(item, n)
	else:
		var c := {}
		for k: String in costs:
			c[k] = str(SimUtil.ipipe(costs[k]) * n)
		s.sm.do_costs(c)
	s.quests.handle_quest_progress(meta, s.quests.progress_buy_consumable(item))


func buy_items(param: Dictionary) -> Dictionary:
	var meta := new_meta()
	var data: Dictionary = param.itemData
	for code: String in data:
		buy_item(meta, code, data[code])
	return response(new_meta())


func use_item(code: String) -> Dictionary:
	s.player().inventory.items[code] -= 1
	return response(new_meta())


func purchase_energy_refill(_param: Variant) -> Dictionary:
	var p := s.player()
	p.energy += int(p.energyMax - p.energy)
	p.cash -= int(p.energyMax - p.energy)
	return response(new_meta())


func buy_quest_task(param: Dictionary) -> Dictionary:
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_quest_task(param.name, SimUtil.i(param.taskIndex)))
	return response(meta)


func buy_expansion(param: Dictionary) -> Dictionary:
	s.unlock_expansion(SimUtil.i(param.index))
	var meta := new_meta()
	s.quests.handle_quest_progress(meta, s.quests.progress_action("expansionsPurchased"))
	return response(meta)


func purchase_contract_unlock(param: Dictionary) -> Dictionary:
	var item := GameData.item_by_code(param.itemCode)
	var cost := SimUtil.i(GameData.settings.gamesettings["-contractUnlockMultiple"]) * get_cash_cost(item, 1)
	var p := s.player()
	p.cash -= cost
	var inv: Dictionary = p.inventory.items
	inv[param.itemCode] = inv.get(param.itemCode, 0) + 1
	p.unlockedContracts.append(param.itemCode)
	return response(new_meta())


func get_cash_cost(item: Dictionary, amount: int) -> int:
	var cash_cost := float(item.cost["-cash"])
	var required_level := SimUtil.i(item.get("requiredLevel", "0"))
	var lvl := int(s.player().level)
	var d := 0.0
	if item.has("requiredDate"):
		if required_level >= 25:
			if lvl >= 51: d = 0.25
			elif lvl >= 35: d = 0.15
		elif required_level >= 15:
			if lvl >= 51: d = 0.30
			elif lvl >= 35: d = 0.20
			elif lvl >= 20: d = 0.10
	return int(ceilf(cash_cost * amount * (1.0 - d)))


func add_fleet(param: Dictionary) -> Dictionary:
	if not s.session.get("fleets") is Dictionary:
		s.session.fleets = {}
	s.session.fleets[param.name] = param.units
	if param.has("allies"):
		s.session.fleets["ally_" + param.name] = param.allies
	return response(new_meta())


func exit_battle() -> Dictionary:
	s.session.battle = null
	return response(new_meta())
