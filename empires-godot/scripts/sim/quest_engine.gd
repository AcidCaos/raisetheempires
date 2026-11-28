class_name SimQuests
extends RefCounted

# port of quest_engine.py. progress functions are Callables (task, progress, i, extra, quest_name) -> bool

const STANDARD_RESOURCES := ["coins", "oil", "wood", "aluminum", "copper", "gold", "iron", "uranium"]
const ORES := ["aluminum", "copper", "gold", "iron", "uranium"]
const RARES := {"rare": 0, "nrare0": 0, "nrare1": 1, "nrare2": 2, "nrare3": 3, "nrare4": 4}

var s: Sim


func _init(sim: Sim) -> void:
	s = sim


func session_quests() -> Array:
	if not s.session.has("quests"):
		s.session.quests = []
	return s.session.quests


static func merge_quest_progress(qc: Array, output_list: Array) -> void:
	if qc.is_empty():
		return
	var names := qc.map(func(q): return q.name)
	var rest := output_list.filter(func(e): return not names.has(e.name))
	output_list.clear()
	output_list.append_array(qc)
	output_list.append_array(rest)


static func get_tasks(quest: Dictionary) -> Array:
	return SimUtil.simple_list(quest.tasks.task)


func new_quest(quest: Dictionary) -> Dictionary:
	var progress := []
	var completes := []
	for t: Dictionary in get_tasks(quest):
		var r := prepopulate_task(t)
		progress.append(r[0])
		completes.append(r[1])
	var completed := 0
	for idx in range(completes.size() - 1, -1, -1):
		completed = (completed << 1) | (1 if completes[idx] else 0)
	return {"name": quest["_name"], "complete": completes.all(func(c): return c), "expired": false,
		"progress": progress, "completedTasks": completed}


func prepopulate_task(task: Dictionary) -> Array:
	var action: String = task["_action"]
	var total := SimUtil.i(task["_total"])
	if action == "countPlaced" and task.has("_item"):
		var item := GameData.item_by_code(task["_item"])
		var built_state := 0
		if item.has("stateMachineValues"):
			var sm := GameData.state_machine(item.stateMachineValues["-stateMachineName"], item.stateMachineValues.get("define", []))
			built_state = SimUtil.i(sm["-builtState"])
		var n := s.lookup_objects_by_item_name(item["-name"]).filter(
			func(e): return SimUtil.i(e.get("state", 0)) >= built_state).size()
		return [mini(n, total), n >= total]
	elif action == "countPlaced" and task.has("_unitClass"):
		var n := 0
		for item: Dictionary in GameData.items_by_unit_class(task["_unitClass"]):
			n += s.lookup_objects_by_item_name(item["-name"]).size()
		return [mini(n, total), n >= total]
	elif action == "countPlacements":
		var item := GameData.item_by_code(task.get("_item", task.get("_code")))
		var n := s.lookup_objects_by_item_name(item["-name"]).size()
		return [mini(n, total), n >= total]
	elif action == "inventoryCount":
		var n := SimUtil.i(s.player().inventory.items.get(task["_item"], 0))
		return [mini(n, total), n >= total]
	elif action == "population":
		var n := SimUtil.i(s.session.get("population", 0))
		return [mini(n, total), n >= total]
	elif action == "neighborsAdded":
		if task.get("_desc") == "quest_1140_task_01":
			return [0, false]
		var n := neighbor_count()
		return [mini(n, total), n >= total]
	elif action == "countUpgrades":
		var n := count_upgrades(task.unit)
		return [mini(n, total), n >= total]
	elif action == "autoComplete":
		return [1, true]
	return [0, false]


func neighbor_count() -> int:
	var n := 0
	for ally: Dictionary in GameData.allies.values():
		if ally.get("friend") and ally.get("neighbor"):
			n += 1
	return n


func count_upgrades(unit: Dictionary) -> int:
	var total := 0
	var research: Dictionary = s.world().research
	for k: String in research:
		var v: Array = research[k]
		if unit.has("_item"):
			if k == unit["_item"]:
				total += v.size()
		elif unit.has("_unitClass"):
			if GameData.item_by_code(k).get("-unitClass") == unit["_unitClass"]:
				total += v.size()
		elif unit.has("_subtype"):
			if GameData.item_by_code(k).get("-subtype") == unit["_subtype"]:
				total += v.size()
	return total


# ------------------------------------------------------------------ progress predicates

func progress_quest_task(name: String, index: int) -> Callable:
	return func(task, progress, i, extra, quest_name): \
		return quest_name == name and i == index and progress_total_amount(task["_total"], task["_total"], extra, progress)


func progress_quest(name: String) -> Callable:
	return func(task, progress, i, extra, quest_name): \
		return quest_name == name and progress_total_amount(task["_total"], task["_total"], extra, progress)


func progress_feed(feed_name: String) -> Callable:
	return func(task, progress, i, extra, quest_name): \
		return task["_action"] == "feedReceived" and task.get("_feed") == feed_name \
			and progress_total_amount(task["_total"], task["_total"], extra, progress)


func handle_world_state_change(meta: Dictionary, state: Dictionary, state_machine: Variant, game_item: Dictionary,
		step: String, previous_state: Dictionary, reference_item: Variant, previous_reference_item: Variant) -> void:
	handle_quest_progress(meta, world_state_change(state, state_machine, game_item, step, previous_state,
		reference_item, previous_reference_item))


func world_state_change(state: Dictionary, state_machine: Variant, game_item: Dictionary, step: String,
		previous_state: Dictionary, reference_item: Variant, previous_reference_item: Variant) -> Callable:
	var fns := [
		progress_finish_building_count_placed(state, state_machine, game_item, previous_state),
		progress_auto_complete(),
		progress_place(game_item, step),
		progress_place_unit(game_item, step),
		progress_build(reference_item, previous_reference_item),
		progress_harvest(reference_item, previous_reference_item),
		progress_state(state, game_item),
		progress_inventory_count(),
		progress_harvest_consumable(state, reference_item),
	]
	# python any([...]) evaluates every predicate (side effects on extra) before combining
	return func(task, progress, i, extra, quest_name):
		var hit := false
		for f: Callable in fns:
			if f.call(task, progress, i, extra, quest_name):
				hit = true
		return hit


func progress_finish_building_count_placed(state: Dictionary, state_machine: Variant, game_item: Dictionary,
		previous_state: Dictionary) -> Callable:
	var filters := progress_match_filters(game_item)
	return func(task, progress, i, extra, quest_name):
		return task["_action"] in ["finishBuilding", "countPlaced"] \
			and filters.call(task, progress, i, extra, quest_name) \
			and progress < SimUtil.i(task["_total"]) \
			and state_machine is Dictionary and state.get("-stateName") == state_machine.get("-builtState") \
			and SimUtil.i(previous_state.get("-stateName")) < SimUtil.i(state.get("-stateName"))


func progress_match_filters(game_item: Dictionary) -> Callable:
	var pairs := [["_item", "-code"], ["_type", "-type"], ["_subtype", "-subtype"], ["_unitClass", "-unitClass"],
		["_warehouseType", "-warehouseType"], ["_superore", "-superore"], ["_resourceType", "-resourceType"],
		["_villain", "-villain"]]
	return func(task, progress, i, extra, quest_name):
		for pr: Array in pairs:
			if not implies(task, pr[0], game_item.get(pr[1], "")):
				return false
		return true


func progress_inventory_count() -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] == "inventoryCount" \
			and progress_inventory(task["_item"], task["_total"], extra, progress) \
			and progress < SimUtil.i(task["_total"])


func progress_inventory(item: String, maximum_total: Variant, extra: Dictionary, progress: Variant) -> bool:
	var total := mini(SimUtil.i(s.player().inventory.items.get(item, 0)), SimUtil.i(maximum_total))
	extra.total = total
	return total != SimUtil.i(progress)


func progress_neighbor_count() -> Callable:
	return func(task, progress, i, extra, quest_name):
		if task["_action"] != "neighborsAdded":
			return false
		var total := mini(neighbor_count(), SimUtil.i(task["_total"]))
		extra.total = total
		return total != SimUtil.i(progress) and progress < SimUtil.i(task["_total"])


func progress_upgrades_count() -> Callable:
	return func(task, progress, i, extra, quest_name):
		if task["_action"] != "countUpgrades":
			return false
		var total := count_upgrades(task.unit)
		extra.total = mini(total, SimUtil.i(task["_total"]))
		return total != SimUtil.i(progress) and progress < SimUtil.i(task["_total"])


func progress_battle_damage_count(action: String, damage: int, ally_unit: Dictionary, baddy_unit: Dictionary) -> Callable:
	return func(task, progress, i, extra, quest_name):
		if task["_action"] != action:
			return false
		if not (implies(task, "_subtype", ally_unit.get("-subtype", "")) \
				and implies(task, "_unitClass", ally_unit.get("-unitClass", "")) \
				and implies(task, "_item", ally_unit.get("-code", "")) \
				and nested_implies(task, "targetInfo", "_unitClass", baddy_unit.get("-unitClass", "")) \
				and nested_implies_contains(task, "targetInfo", "_unitType",
					baddy_unit.get("unit", {}).get("-type", "") if baddy_unit.get("unit") is Dictionary else "")):
			return false
		extra["yield"] = mini(damage, SimUtil.i(task["_total"]))
		return progress < SimUtil.i(task["_total"])


func progress_resource_added_count(rewards: Dictionary, prefix: String) -> Callable:
	var resource_type := SimUtil.i(s.player().playerResourceType)
	var sorted_ores := []
	var cut := posmod(resource_type - 3, ORES.size())
	sorted_ores.append_array(ORES.slice(cut))
	sorted_ores.append_array(ORES.slice(0, cut))
	return func(task, progress, i, extra, quest_name):
		if task["_action"] != "resourceAdded":
			return false
		var t: String = task["_type"]
		var direct: Variant = rewards.get(prefix + t)
		if _truthy(direct) and progress_yield_amount(SimUtil.s(direct).split("|")[0], task["_total"], extra, progress):
			return true
		if RARES.has(t):
			var ore_v: Variant = rewards.get(prefix + sorted_ores[RARES[t]])
			if _truthy(ore_v) and progress_yield_amount(SimUtil.s(ore_v).split("|")[0], task["_total"], extra, progress):
				return true
		return false


static func _truthy(v: Variant) -> bool:
	if v == null:
		return false
	if v is String:
		return v != ""
	if v is int or v is float:
		return v != 0
	return true


func progress_market_added_count(amount: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] == "marketAdd" and progress_total_amount(amount, task["_total"], extra, progress)


func progress_total_amount(amount: Variant, maximum_total: Variant, extra: Dictionary, progress: Variant) -> bool:
	extra.total = mini(SimUtil.i(amount), SimUtil.i(maximum_total))
	return py_ne(amount, progress)


func progress_yield_amount(amount: Variant, maximum_total: Variant, extra: Dictionary, progress: Variant) -> bool:
	extra["yield"] = mini(SimUtil.i(amount), SimUtil.i(maximum_total))
	return py_ne(amount, progress)


# python "!=": different types (str vs int) are simply unequal; godot raises on String != int
static func py_ne(a: Variant, b: Variant) -> bool:
	var an := a is int or a is float
	var bn := b is int or b is float
	if an and bn:
		return a != b
	if typeof(a) != typeof(b):
		return true
	return a != b


func _ref_item(ref: Variant, idx: int) -> Dictionary:
	var parts := str(ref).split(":")
	if idx >= parts.size():
		return {}
	return GameData.item_by_code(parts[idx])


func progress_build(reference_item: Variant, previous_reference_item: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		if task["_action"] != "build" or reference_item == null or previous_reference_item != null:
			return false
		var code: String = str(reference_item).split(":")[0]
		if code in str(task.get("_item", "")).split(","):
			return true
		if equals(task, "_resourceType", _ref_item(reference_item, 0).get("-resourceType", "")):
			return true
		return equals(task, "_isUpgrade", "true") and _truthy(_ref_item(reference_item, 0).get("-type", "upgrade")) \
			and nested_implies(task, "unit", "_subtype", _ref_item(reference_item, 1).get("-subtype", ""))


func progress_harvest(reference_item: Variant, previous_reference_item: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		if task["_action"] != "harvest" or previous_reference_item == null or reference_item != null:
			return false
		var code: String = str(previous_reference_item).split(":")[0]
		if code in str(task.get("_item", "")).split(","):
			return true
		if equals(task, "_subtype", _ref_item(previous_reference_item, 0).get("-subtype", "")):
			return true
		return equals(task, "_isUpgrade", "true") and _truthy(_ref_item(previous_reference_item, 0).get("-type", "upgrade")) \
			and nested_implies(task, "unit", "_subtype", _ref_item(previous_reference_item, 1).get("-subtype", ""))


func progress_auto_complete() -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] in ["autoComplete", "population"]


func progress_place(game_item: Dictionary, step: String) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] in ["place", "countPlacements"] and task.get("_item", task.get("_code")) == game_item.get("-code") \
			and progress < SimUtil.i(task["_total"]) and step == "place"


func progress_place_unit(game_item: Dictionary, step: String) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] in ["countPlaced"] and task.get("_unitClass", "NONE") == game_item.get("-unitClass", "OTHER") \
			and progress < SimUtil.i(task["_total"]) and step == "place"


func progress_state(state: Dictionary, game_item: Dictionary) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] in ["state", "countState"] and state.has("-stateName") \
			and state["-stateName"] in str(task.get("_state", "")).split(",") \
			and (not task.has("_item") or task["_item"] == game_item.get("-code")) \
			and (not task.has("_subtype") or task["_subtype"] == game_item.get("-subtype")) \
			and progress < SimUtil.i(task["_total"])


func progress_action(action: String) -> Callable:
	return func(task, progress, i, extra, quest_name): return task["_action"] == action


func progress_harvest_consumable(state: Dictionary, reference_item: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		# python: task["_action"] in "inventoryAdded" (substring test)
		if not (str(task["_action"]) in "inventoryAdded") or state.get("-harvestingState") != "1" or reference_item == null:
			return false
		var item := _ref_item(reference_item, 0)
		return implies(task, "_type", item.get("-type", "")) and implies(task, "_subtype", item.get("-subtype", "")) \
			and implies_contains(task, "_item", str(reference_item).split(":")[0])


func progress_buy_consumable(item: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] == "inventoryAdded" and item is Dictionary and implies(task, "_type", item.get("-type", "")) \
			and implies(task, "_subtype", item.get("-subtype", "")) and implies_contains(task, "_item", item["-code"])


func progress_gifted_parts(item: Variant, count: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] == "inventoryAdded" and item is Dictionary and implies(task, "_type", item.get("-type", "")) \
			and implies(task, "_subtype", item.get("-subtype", "")) and implies_contains(task, "_item", item["-code"]) \
			and progress_yield_amount(count, task["_total"], extra, progress)


func progress_use_aoa_consumable(item: Variant) -> Callable:
	return func(task, progress, i, extra, quest_name):
		return task["_action"] == "useConsumable" and task.get("_neighbor") == "true" and item is Dictionary \
			and implies(task, "_type", item.get("-type", "")) and implies(task, "_subtype", item.get("-subtype", "")) \
			and implies_contains(task, "_item", item["-code"])


func progress_use_general_consumable(item: Dictionary, enemy_turn: bool) -> Callable:
	if not enemy_turn:
		var p := s.player()
		if item.get("-subtype") == "secondary":
			p.mana.value -= SimUtil.i(item.consumable["-mana"])
		elif p.tutorialProgress != "tut_step_powerUpPowerUsed" and p.tutorialProgress != "tut_step_powerUpPowerSelected":
			p.inventory.items[item["-code"]] -= 1
	return func(task, progress, i, extra, quest_name):
		return task["_action"] == "useConsumable" and not enemy_turn and implies(task, "_type", item.get("-type", "")) \
			and implies(task, "_subtype", item.get("-subtype", "")) and implies_contains(task, "_item", item["-code"])


# ------------------------------------------------------------------ parameter matchers

static func equals(task: Dictionary, key: String, value: Variant) -> bool:
	return task.get(key, "_NO_MATCH_") == value


static func implies(task: Dictionary, key: String, value: Variant) -> bool:
	return task.get(key) == null or task.get(key) == value


static func nested_implies(task: Dictionary, key: String, key2: String, value: Variant) -> bool:
	var v: Variant = task.get(key)
	if v is String and v == "":
		return true
	var inner: Dictionary = v if v is Dictionary else {}
	return inner.get(key2) == null or inner.get(key2) == value


static func nested_implies_contains(task: Dictionary, key: String, key2: String, value: String) -> bool:
	var v: Variant = task.get(key)
	if v is String and v == "":
		return true
	var inner: Dictionary = v if v is Dictionary else {}
	if inner.get(key2) == null:
		return true
	var options := str(inner.get(key2)).split(",")
	for x in value.split(","):
		if x in options:
			return true
	return false


static func implies_contains(task: Dictionary, key: String, value: String) -> bool:
	if task.get(key) == null:
		return true
	var options := str(task.get(key)).split(",")
	for x in value.split(","):
		if x in options:
			return true
	return false


# ------------------------------------------------------------------ progress / activation

func handle_quest_progress(meta: Dictionary, progress_function: Callable) -> void:
	s.replenish_energy()
	var incomplete := session_quests().filter(func(e): return e.complete == false)
	for session_quest: Dictionary in incomplete:
		var new_quests := []
		var report_quest := false
		var quest: Variant = GameData.quest(session_quest.name)
		if quest == null:
			continue
		var tasks := get_tasks(quest)
		var prog: Array = session_quest.progress
		for i in mini(tasks.size(), prog.size()):
			var task: Dictionary = tasks[i]
			var extra := {"yield": 1}
			if progress_function.call(task, prog[i], i, extra, session_quest.name):
				report_quest = true
				if task["_action"] == "population":
					prog[i] = mini(s.lookup_yield(), SimUtil.i(task["_total"]))
				else:
					prog[i] = extra.get("total", prog[i] + extra["yield"])
				if prog[i] >= SimUtil.i(task["_total"]):
					session_quest.completedTasks = int(session_quest.completedTasks) | (1 << i)
		if int(session_quest.completedTasks) >= (1 << tasks.size()) - 1:
			session_quest.complete = true
			do_quest_rewards(quest, meta)
			activate_sequels(session_quest, new_quests, meta)
		if report_quest:
			if not meta.has("QuestComponent"):
				meta.QuestComponent = []
			merge_quest_progress([session_quest] + new_quests, meta.QuestComponent)
			merge_quest_progress(new_quests, session_quests())


func activate_sequels(session_quest: Dictionary, new_quests: Array, meta: Dictionary) -> void:
	var raw: Variant = GameData.quest(session_quest.name).get("sequels", "")
	var sequels := []
	if raw is Dictionary and raw.has("sequel"):
		sequels = SimUtil.simple_list(raw.sequel)
	for sequel: Dictionary in sequels:
		new_quest_with_sequels(sequel["_name"], new_quests, meta)


func new_quest_with_sequels(name: String, new_quests: Variant, meta: Dictionary, force := false) -> void:
	if session_quests().any(func(e): return e.name == name):
		return
	if new_quests is Array and new_quests.any(func(e): return e.name == name):
		return
	var q: Variant = GameData.quest(name)
	if matches_requirement(q) or force:
		var nq := new_quest(q)
		new_quests.append(nq)
		if nq.complete:
			do_quest_rewards(q, meta)
			activate_sequels(nq, new_quests, meta)
			activate_unlocked_quests(new_quests, meta)


func activate_unlocked_quests(new_quests: Array, meta: Dictionary) -> void:
	var sq := session_quests()
	var open_quests := sq.filter(func(e): return e.complete == false)
	if open_quests.size() > 20:
		return
	var completed := {}
	var known := {}
	for e: Dictionary in sq:
		known[e.name] = true
		if e.complete == true:
			completed[e.name] = true
	var selection := []
	var order := 0
	for qname: String in GameData.prequels:
		if known.has(qname):
			continue
		var p: Array = GameData.prequels[qname]
		if not p.is_empty() and not p.any(func(v): return completed.has(v)):
			continue
		var quest: Variant = GameData.quest(qname)
		if matches_requirement(quest):
			selection.append([_sort_key(quest), order, quest])
			order += 1
	selection.sort_custom(func(a, b):   # stable: original order breaks ties like python's sort
		for k in a[0].size():
			if a[0][k] != b[0][k]:
				return a[0][k] < b[0][k]
		return a[1] < b[1])
	var sc := 0
	for entry: Array in selection:
		if open_quests.size() + sc > 20:
			continue
		new_quest_with_sequels(entry[2]["_name"], new_quests, meta)
		sc += 1


static func _sort_key(q: Dictionary) -> Array:
	var start := "0/0/0"
	if q.get("requiredDate") is Dictionary:
		start = q.requiredDate.get("_start", "0/0/0")
	var d := start.split("/")
	return [SimUtil.i(q.get("_priority", "1000")), SimUtil.i(d[2]), SimUtil.i(d[0]), SimUtil.i(d[1])]


func matches_requirement(quest: Variant) -> bool:
	if not quest is Dictionary:
		return false
	if quest.has("requires"):
		var r: Variant = quest.requires
		if not (r is Dictionary and r.get("_type") == "level" and SimUtil.i(r.get("_count")) <= int(s.player().level)):
			return false
	if quest.has("_activateExperimentNeeded"):
		var exps: Dictionary = s.user().get("experiments", {})
		var need: String = quest["_activateExperimentNeeded"]
		if not exps.has(need) or not (SimUtil.s(exps[need]) in str(quest.get("_activateExperimentVariants", "")).split(",")):
			return false
	return not str(quest["_name"]).begins_with("QFD")


func activate_after_level_up(meta: Dictionary) -> void:
	var new_quests := []
	if not meta.has("QuestComponent"):
		meta.QuestComponent = []
	activate_unlocked_quests(new_quests, meta)
	merge_quest_progress(new_quests, meta.QuestComponent)
	merge_quest_progress(new_quests, session_quests())


func do_quest_rewards(quest: Dictionary, meta: Dictionary) -> void:
	do_rewards("Quest", quest.get("reward"), meta)


func do_rewards(label: String, raw_rewards: Variant, meta: Dictionary,
		inc_modifier: Callable = func(a): return a, item_modifier: Callable = func(a): return a) -> void:
	var rewards := SimUtil.simple_list(raw_rewards)
	var inc := {}
	var items := {}
	for r: Dictionary in rewards:
		var t: Variant = r.get("_type", r.get("-type"))
		var count := SimUtil.i(r.get("_count", r.get("-count", 1)))
		if r.get("_type") != "item" and r.get("-type") != "item":
			inc[t] = inc_modifier.call(count)
		if r.get("_type") == "item" or r.get("-type") == "item":
			items[r.get("_item", r.get("-item"))] = item_modifier.call(count)
	var p := s.player()
	p.energy += SimUtil.i(inc.get("energy", 0))
	p.xp += SimUtil.i(inc.get("xp", 0))
	p.cash += SimUtil.i(inc.get("cash", 0))
	p.socialXpGood += SimUtil.i(inc.get("socialXpGood", 0))
	p.socialXpBad += SimUtil.i(inc.get("socialXpBad", 0))
	var wd := s.world()
	var res: Dictionary = wd.resources
	res.coins += SimUtil.i(inc.get("coins", 0))
	res.energy += SimUtil.i(inc.get("energy", 0))
	res.oil += SimUtil.i(inc.get("oil", 0))
	res.wood += SimUtil.i(inc.get("wood", 0))
	var order: Array = wd.resourceOrder
	res[order[0]] += SimUtil.i(inc.get("rare", 0))
	res[order[0]] += SimUtil.i(inc.get("nrare0", 0))
	res[order[1]] += SimUtil.i(inc.get("nrare1", 0))
	res[order[2]] += SimUtil.i(inc.get("nrare2", 0))
	res[order[3]] += SimUtil.i(inc.get("nrare3", 0))
	res[order[4]] += SimUtil.i(inc.get("nrare4", 0))
	var levels := s.sm.apply_level_ups(true)
	if not items.is_empty():
		var inv: Dictionary = p.inventory.items
		for k: Variant in items:
			inv[k] = inv.get(k, 0) + items[k]
	handle_quest_progress(meta, progress_resource_added_count(inc, ""))
	if not levels.is_empty():
		activate_after_level_up(meta)
