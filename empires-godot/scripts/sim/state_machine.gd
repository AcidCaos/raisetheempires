class_name SimStateMachine
extends RefCounted

# port of state_machine.py

var s: Sim


func _init(sim: Sim) -> void:
	s = sim


func _sm_for(game_item: Dictionary, ref_code: Variant) -> Dictionary:
	var ref := {}
	if ref_code:
		ref = GameData.item_by_code(str(ref_code).split(":")[0])
	return GameData.state_machine(game_item.stateMachineValues["-stateMachineName"],
		game_item.stateMachineValues.get("define", []),
		ref.get("referenceValues", {}).get("define") if ref.get("referenceValues") is Dictionary else null)


func click_next_state(do_click: bool, id: Variant, meta: Dictionary, step: String, reference_item: Variant,
		speed_up := false, tending := false, save: Variant = null, playback_tend := false,
		tend_type: Variant = null, cancel := true) -> void:
	var cur_object: Dictionary = s.lookup_object(id) if not tending else Sim.lookup_object_save(save, id)
	var tend := tending or playback_tend
	var game_item := GameData.item_by_name(cur_object.itemName)
	var timestamp := s.now()
	if game_item.has("stateMachineValues"):
		var state_machine := _sm_for(game_item, cur_object.get("referenceItem"))
		var state := lookup_state(state_machine, cur_object.get("state", 0), cur_object, true)

		while state.has("-autoNext") and state["-stateName"] != state["-autoNext"]:
			var duration := parse_duration(str(state.get("-duration", "0")))
			var last := float(cur_object.get("lastUpdated", 0)) / 1000.0
			if last + duration <= timestamp or speed_up or tend:
				if last + duration > timestamp:
					speed_up = false
					tend = false
				var next_state_id: String = state["-autoNext"]
				var previous_state := state
				state = lookup_state(state_machine, next_state_id, cur_object, true)
				check_state(state_machine, state, cur_object, tending)
				if not tending:
					do_state_rewards(state, cur_object.get("referenceItem"), meta, playback_tend)
				if not cur_object.has("lastUpdated"):
					cur_object.lastUpdated = 0
				cur_object.lastUpdated = cur_object.lastUpdated + duration * 1000
				cur_object.state = next_state_id
				if not tending:
					s.quests.handle_world_state_change(meta, state, state_machine, game_item, step, previous_state,
						cur_object.get("referenceItem"), cur_object.get("referenceItem"))
			else:
				break

		if do_click or tend:
			var next_state_id: Variant = state.get("-cancelNext") if cancel else state.get("-clickNext")
			if next_state_id == null:
				next_state_id = state.get("-clickNext")
			if next_state_id == null:
				push_error("state has no clickNext")
				return
			if reference_item != cur_object.get("referenceItem"):
				state_machine = _sm_for(game_item, reference_item)
			var next_click_state := lookup_state(state_machine, next_state_id, cur_object, true)
			check_state(state_machine, next_click_state, cur_object, tending)
			if not tending:
				do_state_rewards(next_click_state, cur_object.get("referenceItem"), meta, playback_tend)
				s.quests.handle_world_state_change(meta, next_click_state, state_machine, game_item, step, state,
					reference_item, cur_object.get("referenceItem"))
			else:
				var tt: String = str(tend_type) if tend_type != null else ""
				if tt == "mine":
					var standard := ["coins", "oil", "wood", "aluminum", "copper", "gold", "iron", "uranium"]
					tt += standard[int(save.user_object.userInfo.player.playerResourceType)]
				elif tt == "harvest":
					var smv: Dictionary = game_item.stateMachineValues
					tt += ("_" + smv["-referenceType"]) if smv.has("-referenceType") else ""
					tt += ("_" + smv["-referenceSubtype"]) if smv.has("-referenceSubtype") else ""
				elif tt == "clear":
					tt += game_item["-subtype"]
				do_state_rewards(GameData.visitor_reward(tt), cur_object.get("referenceItem"), meta)

			while next_click_state.has("-autoNext") and str(next_state_id) != next_click_state["-autoNext"] \
					and str(next_click_state.get("-duration", "0")) in ["0", "0s"]:
				next_state_id = next_click_state["-autoNext"]
				var previous_state := next_click_state
				next_click_state = lookup_state(state_machine, next_state_id, cur_object, true)
				check_state(state_machine, next_click_state, cur_object, tending)
				if not tending:
					do_state_rewards(next_click_state, reference_item, meta, playback_tend)
					s.quests.handle_world_state_change(meta, next_click_state, state_machine, game_item, step,
						previous_state, reference_item, reference_item)

			cur_object.state = next_state_id
			cur_object.lastUpdated = timestamp * 1000
		else:
			cur_object.lastUpdated = timestamp * 1000
	else:
		cur_object.lastUpdated = timestamp * 1000
		if not tending:
			s.quests.handle_world_state_change(meta, {}, null, game_item, step, {}, reference_item, reference_item)


func lookup_state(state_machine: Dictionary, i: Variant, cur_object: Dictionary, use_check_state: bool) -> Dictionary:
	var key := SimUtil.s(i)
	var found := {}
	for e: Dictionary in SimUtil.simple_list(state_machine.state):
		if e["-stateName"] == key:
			found = e
			break
	if found.is_empty():
		push_error("state %s not in state machine %s" % [key, state_machine.get("-name")])
	if use_check_state and cur_object.has("check_state") and cur_object.check_state.has(key):
		found = cur_object.check_state[key]
	return found


func check_state(state_machine: Dictionary, state: Dictionary, cur_object: Dictionary, tending: bool) -> void:
	if state.has("-checkState"):
		var cs := lookup_state(state_machine, state["-checkState"], cur_object, false)
		if not cur_object.has("check_state"):
			cur_object.check_state = {}
		cur_object.check_state[state["-checkState"]] = cs.duplicate(true)
		if cs.has("-xp") and not tending:
			s.roll_reward_random_float()
		if cs.has("-dooberType") and not tending:
			s.roll_reward_random_float()


static func parse_duration(duration: String) -> float:
	if duration == "rand:1d,4d":
		return 86400.0
	if "ms" in duration:
		return duration.substr(0, duration.length() - 2).to_float() / 1000.0
	if "s" in duration:
		return duration.substr(0, duration.length() - 1).to_float()
	if "m" in duration:
		return duration.substr(0, duration.length() - 1).to_float() * 60.0
	if "h" in duration:
		return duration.substr(0, duration.length() - 1).to_float() * 3600.0
	if "d" in duration:
		return duration.substr(0, duration.length() - 1).to_float() * 86400.0
	return duration.to_float()


const RESOURCE_KEYS := ["-oil", "-wood"]


func do_state_rewards(state: Dictionary, reference_item: Variant, meta: Dictionary, playback_tend := false) -> void:
	var p := s.player()
	p.xp += SimUtil.i(state.get("-xp", 0))
	var energy := SimUtil.i(state.get("-energy", 0))
	if playback_tend:
		energy = maxi(energy, 0)
	p.energy += energy
	p.cash += SimUtil.i(state.get("-cash", 0))
	p.socialXpGood += SimUtil.i(state.get("-socialXpGood", 0))
	p.socialXpBad += SimUtil.i(state.get("-socialXpBad", 0))

	var ez: String = SimUtil.s(state.get("-elementZ", 0))
	if ez != "0":
		var inv: Dictionary = p.inventory.items
		inv[ez] = inv.get(ez, 0) + 1

	var wd := s.world()
	var res: Dictionary = wd.resources
	res.coins += SimUtil.i(state.get("-coins", 0))
	res.energy += energy
	res.oil += SimUtil.ipipe(state.get("-oil", "0"))
	res.wood += SimUtil.ipipe(state.get("-wood", "0"))
	var order: Array = wd.resourceOrder
	res[order[0]] += SimUtil.ipipe(state.get("-rare", "0"))
	res[order[0]] += SimUtil.ipipe(state.get("-nrare0", "0"))
	res[order[1]] += SimUtil.ipipe(state.get("-nrare1", "0"))
	res[order[2]] += SimUtil.ipipe(state.get("-nrare2", "0"))
	res[order[3]] += SimUtil.ipipe(state.get("-nrare3", "0"))
	res[order[4]] += SimUtil.ipipe(state.get("-nrare4", "0"))
	for ore: String in ["aluminum", "copper", "gold", "iron", "uranium"]:
		res[ore] += SimUtil.ipipe(state.get("-" + ore, "0"))

	var item_inventory: Dictionary = p.inventory.items
	if SimUtil.i(state.get("-buildable", "0")):
		if reference_item:
			item_inventory[reference_item] = item_inventory.get(reference_item, 0) + 1
		else:
			push_warning("Buildable present but no reference item")

	var research: Dictionary = wd.research
	if SimUtil.i(state.get("-upgrade", "0")):
		if reference_item:
			var parts := str(reference_item).split(":")
			if not research.get(parts[1], []).has(parts[0]):
				research[parts[1]] = research.get(parts[1], []) + [parts[0]]
				s.quests.handle_quest_progress(meta, s.quests.progress_upgrades_count())

	var levels := apply_level_ups(false)
	s.quests.handle_quest_progress(meta, s.quests.progress_resource_added_count(state, "-"))
	if not levels.is_empty():
		s.quests.activate_after_level_up(meta)


# shared by do_state_rewards (state_machine.py) and do_rewards (quest_engine.py)
func apply_level_ups(set_resource_energy: bool) -> Array:
	var p := s.player()
	var res: Dictionary = s.world().resources
	var levels := GameData.levels.filter(func(level):
		return SimUtil.i(level["-num"]) > int(p.level) and SimUtil.i(level["-requiredXP"]) <= int(p.xp))
	for level: Dictionary in levels:
		var cap := SimUtil.i(GameData.energy_caps.get(level["-num"], 46))
		p.level = SimUtil.i(level["-num"])
		p.energy = cap
		if set_resource_energy:
			res.energy = cap
		p.energyMax = cap
		if level.get("reward") is Dictionary and level.reward.get("-type") == "cash":
			p.cash += SimUtil.i(level.reward["-count"])
		s.create_backup("Level " + level["-num"])
	return levels


func do_costs(costs: Dictionary) -> void:
	var p := s.player()
	p.xp -= SimUtil.i(costs.get("-xp", 0))
	p.energy -= SimUtil.i(costs.get("-energy", 0))
	p.cash -= SimUtil.i(costs.get("-cash", 0))
	p.socialXpGood -= SimUtil.i(costs.get("-socialXpGood", 0))
	p.socialXpBad -= SimUtil.i(costs.get("-socialXpBad", 0))
	var wd := s.world()
	var res: Dictionary = wd.resources
	res.coins -= SimUtil.i(costs.get("-coins", 0))
	res.energy -= SimUtil.i(costs.get("-energy", 0))
	res.oil -= SimUtil.ipipe(costs.get("-oil", "0"))
	res.wood -= SimUtil.ipipe(costs.get("-wood", "0"))
	var order: Array = wd.resourceOrder
	res[order[0]] -= SimUtil.ipipe(costs.get("-rare", "0"))
	res[order[0]] -= SimUtil.ipipe(costs.get("-nrare0", "0"))
	res[order[1]] -= SimUtil.ipipe(costs.get("-nrare1", "0"))
	res[order[2]] -= SimUtil.ipipe(costs.get("-nrare2", "0"))
	res[order[3]] -= SimUtil.ipipe(costs.get("-nrare3", "0"))
	res[order[4]] -= SimUtil.ipipe(costs.get("-nrare4", "0"))
