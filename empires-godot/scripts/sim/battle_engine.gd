class_name SimBattle
extends RefCounted

# port of battle_engine.py.
# session.battle = [friendly_strengths, baddie_strengths, active_consumables, context]
#   active_consumables entries: [consumable_item, [side, index_or_null], tries]
#   context: {"type": "BattleContext", "map_name", "island", "replaying"} (msgspec tagged struct)

var s: Sim
var last_hit := ""        # presentation only (not part of the session): directhit/glancinghit/criticalhit/kill...
var last_damage := 0


func _init(sim: Sim) -> void:
	s = sim


func zid() -> String:
	return str(SimServices.OFFLINE_UID)


func fleets() -> Dictionary:
	if not s.session.get("fleets") is Dictionary:
		s.session.fleets = {}
	return s.session.fleets


func has_battle() -> bool:
	return s.session.get("battle") != null


func has_battle_context() -> bool:
	return has_battle() and s.session.battle.size() > 3 and s.session.battle[3] is Dictionary


func ctx() -> Dictionary:
	return s.session.battle[3]


static func new_context(map_name: Variant = null, island: Variant = null, replaying := false) -> Dictionary:
	return {"type": "BattleContext", "map_name": map_name, "island": island, "replaying": replaying}


# ------------------------------------------------------------------ resolveBattle

func battle_complete_response(params: Dictionary) -> Dictionary:
	var init := init_battle(params)
	var friendlies: Array = init[0]
	var friendly_strengths: Array = init[1]
	var baddies: Array = init[2]
	var baddie_strengths: Array = init[3]
	var active: Array = init[4]
	var meta := {"newPVE": 0}
	var player_turn: bool
	var player_unit_id: Variant
	var enemy_unit_id: Variant
	if params.has("id"):
		player_unit_id = int(params.id[0])
		enemy_unit_id = int(params.id[1])
		player_turn = true
	else:
		player_turn = false
		var best := ai_best_attack(friendlies, friendly_strengths, baddies, baddie_strengths, active)
		enemy_unit_id = best[0]
		player_unit_id = best[2]

	var ally_target: Array
	var roll: float = 0.0
	if enemy_unit_id != null and player_unit_id != null:
		ally_target = ["ally", player_unit_id]
		var enemy_target := ["enemy", enemy_unit_id]
		var first_target := ally_target if player_turn else enemy_target
		var second_target := enemy_target if player_turn else ally_target

		var baddie_max := float(get_unit_max_strength(baddies[enemy_unit_id], false, params))
		var baddie_weak := get_unit_weak(baddies[enemy_unit_id])
		var baddie_type := get_unit_type(baddies[enemy_unit_id])
		var friendly_max := float(get_unit_max_strength(friendlies[player_unit_id], true))
		var friendly_weak := get_unit_weak(friendlies[player_unit_id])
		var friendly_type := get_unit_type(friendlies[player_unit_id])
		var friendly_strength := float(friendly_strengths[player_unit_id])
		var baddie_strength := float(baddie_strengths[enemy_unit_id])

		roll = unit_roll(friendly_weak if player_turn else baddie_weak, baddie_weak if player_turn else friendly_weak)
		var hv := get_hit_value(friendly_type if player_turn else baddie_type, baddie_type if player_turn else friendly_type)
		var crit: float = hv[0]
		var direct: float = hv[1]
		if player_turn:
			var cd := handle_accuracy_upgrades(crit, direct, friendlies, player_unit_id)
			crit = cd[0]
			direct = cd[1]
		var accuracy := (get_consumable_int(first_target, active, "-attack") - get_consumable_int(second_target, active, "-defend")) * 0.01
		crit -= accuracy
		direct -= accuracy
		var hit := roll >= direct
		var base_damage := 25.0
		var damage: float
		if player_turn:
			damage = base_damage * (3.0 * friendly_max + baddie_strength) / (3.0 * baddie_strength + friendly_max)
			damage = damage / 100.0 * baddie_max
		else:
			damage = base_damage * (3.0 * baddie_max + friendly_strength) / (3.0 * friendly_strength + baddie_max)
			damage = damage / 100.0 * friendly_max
		var extra := float(get_consumable_int(first_target, active, "-damage") - get_consumable_int(second_target, active, "-shield"))
		damage += maxf(extra, -damage)
		if player_turn:
			damage = handle_damage_upgrades(damage, friendlies, player_unit_id)
		damage = floorf(damage * 1000.0) / 1000.0
		var hit_type := "directhit"
		if not hit:
			damage *= 0.10
			hit_type = "glancinghit"
		elif roll != 2.0 and roll >= crit:
			damage *= 1.5
			hit_type = "criticalhit"
		var dmg := int(ceilf(damage))
		last_damage = dmg

		if player_turn:
			baddie_strengths[enemy_unit_id] -= dmg
			if baddie_strengths[enemy_unit_id] == 1:
				dmg += 1
				baddie_strengths[enemy_unit_id] -= 1
			if baddie_strengths[enemy_unit_id] <= 0:
				baddie_strengths[enemy_unit_id] = 0
				hit_type = "kill" if hit_type != "criticalhit" else "criticalkill"
				s.quests.handle_quest_progress(meta, s.quests.progress_battle_damage_count("battleKill", 1, friendlies[player_unit_id], baddies[enemy_unit_id]))
			do_battle_rewards(hit_type, baddie_max, dmg, friendly_max)
			s.quests.handle_quest_progress(meta, s.quests.progress_battle_damage_count("battleDamage", dmg, friendlies[player_unit_id], baddies[enemy_unit_id]))
		last_hit = hit_type
		if player_turn:
			pass
		elif dmg > 0 and is_shielded(ally_target, active):
			consume_shield(ally_target, active)
		else:
			friendly_strengths[player_unit_id] -= dmg
			if friendly_strengths[player_unit_id] <= 0:
				friendly_strengths[player_unit_id] = 0
	else:
		player_unit_id = _first_alive(friendly_strengths)
		enemy_unit_id = _first_alive(baddie_strengths)
		ally_target = ["ally", player_unit_id]
		roll = 0

	var result := {"attackerStunned": null, "psh": 1 if is_shielded(ally_target, active) else 0, "esh": 0,
		"ps": friendly_strengths[player_unit_id], "es": baddie_strengths[enemy_unit_id], "hv": null,
		"ur": roll if roll != floorf(roll) else int(roll),
		"playerUnit": player_unit_id, "enemyUnit": enemy_unit_id,
		"seeds": {"w": s.world().randSeedW, "z": s.world().randSeedZ}, "energy": null}

	process_consumable_end_turn(active, baddie_strengths, friendly_strengths, player_turn)
	handle_win(baddie_strengths, meta, params, friendlies, friendly_strengths)
	handle_loss(friendly_strengths)
	if not player_turn:
		consume_consumables(active)
	return {"errorType": 0, "userId": 1, "metadata": meta, "data": result}


static func _first_alive(strengths: Array) -> Variant:
	for idx in strengths.size():
		if strengths[idx] > 0:
			return idx
	return null


static func _sum(a: Array) -> float:
	var t := 0.0
	for v: Variant in a:
		t += float(v)
	return t


func process_consumable_end_turn(active: Array, baddie_strengths: Array, friendly_strengths: Array, player_turn: bool) -> void:
	for c: Array in active:
		var consumable: Dictionary = c[0]
		var target: Array = c[1]
		if not player_turn:
			if target[0] == "enemy" and target[1] == null:
				for idx in baddie_strengths.size():
					apply_dot_damage(consumable, idx, baddie_strengths)
			elif target[0] == "enemy":
				apply_dot_damage(consumable, int(target[1]), baddie_strengths)
		else:
			if target[0] == "ally" and target[1] == null:
				for idx in friendly_strengths.size():
					apply_dot_damage(consumable, idx, friendly_strengths)
			elif target[0] == "ally":
				apply_dot_damage(consumable, int(target[1]), friendly_strengths)


static func consume_consumables(active: Array) -> void:
	var kept := []
	for c: Array in active:
		if c[2] > 1:
			kept.append([c[0], c[1], c[2] - 1])
	active.clear()
	active.append_array(kept)


static func apply_dot_damage(consumable: Dictionary, idx: int, strengths: Array) -> void:
	var dot := SimUtil.i(consumable.get("consumable", {}).get("-dot", "0"))
	if dot and strengths[idx] > 0:
		strengths[idx] -= dot
		if strengths[idx] <= 0:
			strengths[idx] = 0


func handle_loss(friendly_strengths: Array) -> void:
	if _sum(friendly_strengths) == 0:
		s.session.battle = null


func handle_win(baddie_strengths: Array, meta: Dictionary, params: Dictionary, friendlies: Array, friendly_strengths: Array) -> void:
	if _sum(baddie_strengths) != 0:
		return
	s.session.last_battle = s.session.battle
	var replaying: bool = ctx().replaying
	var battle_island: Variant = ctx().island
	var target: Variant = params.get("target")
	s.quests.handle_quest_progress(meta, func(task, progress, i, extra, qn):
		return task["_action"] == "fight" and SimQuests.implies(task, "_fleetname", target))
	var cur := get_current_island(params)
	var map_name: Variant = cur[0]
	var current_island: Variant = cur[1]
	var map_item: Variant = cur[2]
	if replaying:
		current_island = battle_island
	if current_island != null:
		var isl := str(current_island)
		s.quests.handle_quest_progress(meta, func(task, progress, i, extra, qn):
			return task["_action"] == "islandWin" and SimQuests.equals(task, "_island", isl))
		var mult := get_reward_multiplier()
		var minimum := 100
		var modifier := (func(a): return int(ceilf(a * mult if a <= minimum else maxf(a * mult, minimum)))) if replaying else (func(a): return a)
		var item_modifier := (func(a): return 0) if replaying else (func(a): return a)
		var islands: Array = SimUtil.simple_list(map_item.island)
		s.quests.do_rewards("Campaign", islands[current_island].get("reward"), meta, modifier, item_modifier)
		if not replaying:
			s.quests.do_rewards("Liberty Bond", {"_type": "item", "_item": "xk01", "_count": "1"}, meta)
			var next_id: Variant = islands[current_island].get("-unlocks")
			if next_id != null:
				set_active_island_by_map(map_name, SimUtil.i(next_id))
			else:
				set_active_island_by_map(map_name, islands.size())
		var before := get_min_island_mastery_from_battle()
		increment_mastery()
		var after := get_min_island_mastery_from_battle()
		if after > before:
			s.quests.do_rewards("Mastery Token", {"_type": "item", "_item": "VTK", "_count": "1"}, meta)
	elif params.has("attackHostId"):
		pass   # pvp challenge against another player's save: no other players offline
	elif target == "FleetName":
		var fn: Dictionary = fleets().FleetName
		if fn.get("invaded_uid"):
			pass
		elif fn.get("status") == 4096:
			pass
		else:
			s.user().pvp.invaders.erase("u" + SimUtil.s(fn.uid))
	elif params.get("name") == "FleetName":
		var ef := _fleetname_fleet()
		if ef.get("invader"):
			if not ef.get("invaded_uid") and fleets().FleetName.get("status") != 4096:
				s.user().pvp.invaders.erase("u" + SimUtil.s(ef.uid))
	s.session.battle = null


func _fleetname_fleet() -> Dictionary:
	for k: String in fleets():
		var v: Variant = fleets()[k]
		if v is Dictionary and v.get("name") == "FleetName":
			return v
	return {}


# ------------------------------------------------------------------ upgrades

func _upgrades_for(unit: Dictionary) -> Array:
	return s.world().research.get(unit.get("-code"), [])


func handle_damage_upgrades(damage: float, friendlies: Array, idx: int) -> float:
	for up: String in _upgrades_for(friendlies[idx]):
		var m: Dictionary = GameData.item_by_code(up).get("modifier", {})
		var md: Variant = m.get("-damage")
		if md:
			if m.get("-percent"):
				damage *= 1.0 + float(md) / 100.0
			else:
				damage += SimUtil.i(md)
	return damage


func handle_accuracy_upgrades(crit: float, direct: float, friendlies: Array, idx: int) -> Array:
	for up: String in _upgrades_for(friendlies[idx]):
		var ma: Variant = GameData.item_by_code(up).get("modifier", {}).get("-accuracy")
		if ma:
			crit -= float(ma) / 100.0
			direct -= float(ma) / 100.0
	return [crit, direct]


func handle_strength_upgrades(strength: Variant, unit: Dictionary) -> Variant:
	for up: String in _upgrades_for(unit):
		var m: Dictionary = GameData.item_by_code(up).get("modifier", {})
		var ms: Variant = m.get("-strength")
		if ms:
			if m.get("-percent"):
				strength = float(strength) * (1.0 + float(ms) / 100.0)
			else:
				strength += SimUtil.i(ms)
	return strength


func handle_shield_upgrades(friendlies: Array, idx: int) -> bool:
	for up: String in _upgrades_for(friendlies[idx]):
		if GameData.item_by_code(up).get("modifier", {}).get("-shields"):
			return true
	return false


# ------------------------------------------------------------------ init

func _units_from_strings(list: Variant) -> Array:
	return SimUtil.simple_list(list).map(func(u): return GameData.item_by_code(str(u).split(",")[0]))


func _units_from_counts(raw: Variant) -> Array:
	var out := []
	for sub: Variant in SimUtil.simple_list(raw):
		for k: String in sub:
			for n in SimUtil.i(sub[k]):
				out.append(GameData.item_by_code(k.substr(1)))
	return out


func _units_from_fleet_units(raw: Variant) -> Array:
	var out := []
	for sub: Dictionary in SimUtil.simple_list(raw):
		for u: Variant in sub.units:
			out.append(GameData.item_by_code(str(u).split(",")[0]))
	return out


func init_battle(params: Dictionary) -> Array:
	var friendlies: Array = []
	var baddies: Array = []
	var fl := fleets()
	if not params.has("target"):
		var fleet_or_name: Variant = params.get("fleet") if params.get("fleet") else params.get("name")
		if params.get("name") == "AI":
			if params.get("map") != null:
				var future := get_new_enemy_fleet_name()
				var fr_name := prev_fleet_name(prev_fleet_name(prev_fleet_name(future)))
				var bd_name := prev_fleet_name(prev_fleet_name(future))
				friendlies = _units_from_strings(fl[fr_name])
				baddies = _units_from_counts(fl[bd_name])
			else:
				var ef := _fleetname_fleet()
				baddies = _units_from_strings(ef.units)
				friendlies = _units_from_strings(fl[get_last_fleet_name()])
		elif params.get("name") == "FleetName":
			baddies = _units_from_strings(_fleetname_fleet().units)
			friendlies = _units_from_strings(fl[get_last_fleet_name()])
		elif fl.has(fleet_or_name) and SimUtil.simple_list(fl[fleet_or_name])[0] is String:
			friendlies = _units_from_strings(fl[fleet_or_name])
			if not fl.has(next_fleet_name(fleet_or_name)):
				baddies = _units_from_fleet_units(fl.FleetName)
			else:
				baddies = _units_from_counts(fl[next_fleet_name(fleet_or_name)])
		elif fl.has(fleet_or_name):
			baddies = _units_from_counts(fl[fleet_or_name])
			friendlies = _units_from_strings(fl[prev_fleet_name(fleet_or_name)])
		else:
			var task: Variant = null
			for q: Dictionary in s.quests.session_quests():
				if q.complete:
					continue
				for t: Dictionary in SimQuests.get_tasks(GameData.quest(q.name)):
					if t["_action"] == "fight" and t.get("_fleetname") == params.get("fleet"):
						task = t
						friendlies = _units_from_strings(fl[friendly_by_ally_fleet(params.get("name"))])
						break
				if task != null:
					break
			if task == null:
				push_error("No open quest fight-task matches fleet %s" % params.get("fleet"))
				return [[], [], [], [], []]
			var enemy_fleet := GameData.item_by_code(task["_item"])
			baddies = SimUtil.simple_list(enemy_fleet.baddie).map(func(b): return GameData.item_by_code(b["-item"]))
			if friendlies.is_empty():
				friendlies = _units_from_counts(task.fleet)
	elif str(params.target).begins_with("fleet"):
		baddies = _units_from_counts(fl[params.target])
		friendlies = _units_from_strings(fl[params.fleet])
	elif params.target == "FleetName":
		baddies = _units_from_fleet_units(fl.FleetName)
		friendlies = _units_from_strings(fl[params.fleet])
	else:
		var task: Variant = null
		for q: Dictionary in s.quests.session_quests():
			if q.complete:
				continue
			var hits := SimQuests.get_tasks(GameData.quest(q.name)).filter(
				func(t): return t["_action"] == "fight" and t.get("_fleetname") == params.target)
			if not hits.is_empty():
				task = hits[0]
				friendlies = _units_from_strings(fl[params.fleet])
				break
		if task == null:
			var hits := SimQuests.get_tasks(GameData.quest(params.target)).filter(func(t): return t["_action"] == "fight")
			task = hits[0]
		var enemy_fleet := GameData.item_by_code(task["_item"])
		baddies = SimUtil.simple_list(enemy_fleet.baddie).map(func(b): return GameData.item_by_code(b["-item"]))
		if friendlies.is_empty():
			friendlies = _units_from_counts(task.fleet)

	var friendly_strengths: Array
	var baddie_strengths: Array
	var active: Array
	var b: Variant = s.session.get("battle")
	if b == null or (b[0] == null and b[1] == null and b[2] == null):
		baddie_strengths = baddies.map(func(u): return get_unit_max_strength(u, false, params))
		friendly_strengths = friendlies.map(func(u): return get_unit_max_strength(u, true))
		active = []
		defenseshield_upgrade_activate(friendlies, active)
		s.session.battle = [friendly_strengths, baddie_strengths, active, new_context() if b == null else b[3]]
	else:
		friendly_strengths = b[0]
		baddie_strengths = b[1]
		active = b[2]
		if baddie_strengths == null:   # survival mode
			baddie_strengths = baddies.map(func(u): return get_unit_max_strength(u, false, params))
			var kept := active.filter(func(c): return c[1][0] == "ally")
			active.clear()
			active.append_array(kept)
			s.session.battle = [friendly_strengths, baddie_strengths, active, b[3]]
	return [friendlies, friendly_strengths, baddies, baddie_strengths, active]


static func prev_fleet_name(name: String) -> String:
	var u := name.find("_")
	return name.substr(0, 5) + str(name.substr(5, u - 5).to_int() - 1) + name.substr(u)


static func next_fleet_name(name: String) -> String:
	var u := name.find("_")
	return name.substr(0, 5) + str(name.substr(5, u - 5).to_int() + 1) + name.substr(u)


func get_last_fleet_name() -> String:
	var i := 0
	var fl := fleets()
	var name := "fleet1_" + zid()
	while fl.has(name) or fl.has("fleet" + str(i + 1) + "_" + zid()):
		i += 1
		name = "fleet" + str(i) + "_" + zid()
	return "fleet" + str(i - 1) + "_" + zid()


func friendly_by_ally_fleet(name: Variant) -> String:
	for f: String in fleets():
		if f.begins_with("ally_") and fleets()[f] is Array and name in fleets()[f]:
			return f.substr(5)
	return ""


func get_new_enemy_fleet_name() -> String:
	var i := 1
	var name := "fleet1_" + zid()
	while fleets().has(name):
		i += 2
		name = "fleet" + str(i) + "_" + zid()
	return name


# ------------------------------------------------------------------ hit math

func unit_roll(attacker_weak: int, defender_weak: int) -> float:
	if attacker_weak:
		return -2.0
	if defender_weak:
		return 2.0
	return s.roll_random_between(0, 1)


func get_hit_value(type: String, defender_type: String) -> Array:
	var grade := combat_chain_grade(type, defender_type)
	for v: Dictionary in SimUtil.simple_list(GameData.settings.combatHitValues.value):
		if v["-type"] == grade:
			return [float(v["-critical"]), float(v["-direct"])]
	return [1.0, 1.0]


static func combat_chain_grade(type: String, defender_type: String) -> String:
	for c: Dictionary in SimUtil.simple_list(GameData.settings.combatChain.chain):
		if c["-type"] == type:
			if defender_type in str(c.get("-great", "")).split(","):
				return "great"
			if defender_type in str(c.get("-poor", "")).split(","):
				return "poor"
			return "good"
	return "good"


static func get_hit_chance(attacker: Dictionary, defender: Dictionary) -> int:
	return {"poor": 0, "good": 1, "great": 2}[combat_chain_grade(get_unit_type(attacker), get_unit_type(defender))]


static func get_unit_type(unit: Dictionary) -> String:
	return str(unit.get("unit", {}).get("-type", ",")).split(",")[0]


static func get_unit_terrain(unit: Dictionary) -> String:
	var parts := str(unit.get("unit", {}).get("-type", ",")).split(",")
	return parts[1] if parts.size() > 1 else ""


static func get_unit_secondary(unit: Dictionary) -> Variant:
	return unit.get("unit", {}).get("-secondary")


static func get_unit_weak(unit: Dictionary) -> int:
	return SimUtil.i(unit.get("unit", {}).get("-weak", "0"))


func get_unit_max_strength(unit: Dictionary, ally: bool, params: Variant = null) -> Variant:
	var strength: Variant = SimUtil.i(unit.get("unit", {}).get("-strength", "0"))
	var cur := get_current_island(params)
	var island: Variant = cur[1]
	var map_item: Variant = cur[2]
	if has_battle_context() and ctx().replaying:
		island = ctx().island
	if not ally and island != null and map_item is Dictionary:
		var isl: Dictionary = SimUtil.simple_list(map_item.island)[island]
		if isl.has("strength"):
			for e: Dictionary in SimUtil.simple_list(isl.strength):
				if e["-code"] == unit["-code"]:
					strength = float(strength) * float(e["-mult"])
	elif ally:
		strength = handle_strength_upgrades(strength, unit)
	return strength


func get_current_island(params: Variant) -> Array:
	if params is Dictionary and params.get("map") and str(params.map)[0] in ["C", "D"]:
		var map_item := GameData.item_by_code(params.map)
		var r := get_active_island_by_map(params.map, params.get("index"))
		return [r[0], r[1], map_item]
	return [null, null, null]


func get_active_island_by_map(map_name: String, index: Variant = -1) -> Array:
	var active: Dictionary = s.world().campaign.active
	if not active.has(map_name):
		active[map_name] = {"status": 0, "fleets": []}
	var status := int(active[map_name].status)
	var island_id := (status & 4293918720) >> 20
	return [map_name, island_id if index == null or int(index) < 0 else int(index)]


func set_active_island_by_map(map_name: String, island_id: int) -> void:
	var active: Dictionary = s.world().campaign.active
	if not active.has(map_name):
		active[map_name] = {"status": island_id << 20, "fleets": []}
	else:
		active[map_name].status = (int(active[map_name].status) & 1048575) | (island_id << 20)


# ------------------------------------------------------------------ pve fleets / invaders (offline subset)

func spawn_fleet(params: Dictionary) -> Dictionary:
	var meta := {}
	var tasks := SimQuests.get_tasks(GameData.quest(params.code))
	var hits := tasks.filter(func(t): return t["_action"] == "fight" and (not t.has("_fleetname") or t["_fleetname"] == params.get("fleet")))
	var task: Dictionary = hits[0]
	var location: Variant = task.get("_spawnLocation")
	if not location:
		fleets()[get_new_enemy_fleet_name()] = null   # register_random_fleet(None) reserves the name
	else:
		meta.newPVE = {"status": 2, "pos": location, "villain": task["_pveVillain"], "quest": params.code}
	return {"errorType": 0, "userId": 1, "metadata": meta, "data": []}


static func invader_entry(id: String) -> Dictionary:
	return {"state": 0, "status": 0, "pFID": "", "eFID": "fleet1_" + id, "eID": id,
		"isAI": false, "isPVE": false, "isAssist": false}


func invader_response() -> Dictionary:
	var out := []
	for k: String in s.user().pvp.invaders:
		if k != "pve":
			out.append(invader_entry(k.substr(1)))
	return SimServices.response(SimServices.new_meta(), out)


func load_enemy_fleet_for_challenge(enemy_fleet_id: String) -> Dictionary:
	var placeholder := ["PT24,,,,", "PT23,,,,", "PT02,,,,", "PT22,,,,", "PT12,,,,"]
	var parts := enemy_fleet_id.split("_")
	var attacker: Variant = s.user().pvp.invaders.get("u" + parts[1], {}).get("attacker_fleet", placeholder)
	var fleet := {"type": GameData.item_by_code(str(attacker[0]).split(",")[0])["-subtype"], "uid": parts[1],
		"invaded_uid": parts[2] if parts.size() > 2 else null, "name": "FleetName", "status": 0, "target": "",
		"consumables": [], "inventory": [], "playerLevel": 1, "specialBits": null, "lost": null,
		"lastUnitLost": null, "lastIndexLost": null, "allies": null, "battleTarget": null,
		"battleTimestamp": null, "ransomRandom": null, "ransomResource": null, "ransomAmount": null,
		"units": attacker, "store": [0], "fleets": [], "upgrades": null, "hp": null, "invader": true}
	fleets().FleetName = fleet
	return SimServices.response(SimServices.new_meta(), {"state": 0, "challengerFleet": fleet,
		"challengeInfo": {"status": 0, "state": 1}, "maxUnits": 5})


func load_challenge(param: Dictionary) -> Dictionary:
	fleets()[param.challengeeFleet.name] = param.challengeeFleet.units
	return SimServices.response(SimServices.new_meta(), {"eFID": "pve", "state": 1})


func accept_friend_repel(invader_uid: Variant) -> Dictionary:
	s.user().pvp.invaders.erase("u" + SimUtil.s(invader_uid))
	return SimServices.response(SimServices.new_meta())


# ------------------------------------------------------------------ campaign / mastery

func next_campaign_response(params: Dictionary) -> Dictionary:
	var meta := {"newPVE": 0}
	var cur := get_current_island(params)
	var island: Variant = cur[1]
	var map_item: Dictionary = cur[2]
	if island == null:
		island = 0
	var resp := {"errorType": 0, "userId": 1, "metadata": meta, "data": {"map": params.map, "island": island}}
	fleets()
	var enemy_fleet: Variant = SimUtil.simple_list(map_item.island)[island].fleet
	var fleet_name := get_new_enemy_fleet_name()
	var replaying: bool = params.has("index") and int(params.index) > -1
	var mastery := get_island_mastery(params.map, island)
	if mastery > 0:
		enemy_fleet = get_mastery_units(enemy_fleet, mastery)
	fleets()[fleet_name] = enemy_fleet
	var c := new_context(params.map, island, replaying)
	if not has_battle():
		s.session.battle = [null, null, null, c]
	else:
		s.session.battle[3] = c
	return resp


func get_mastery_units(enemy_fleet: Variant, mastery: int) -> Variant:
	var new_units := []
	for unit: Dictionary in _units_from_counts(enemy_fleet):
		var top := SimUtil.i(unit.unit.get("-tier", "1")) + mini(mastery, 2)
		var proposed := []
		for t in range(top, 0, -1):
			for e: Dictionary in GameData.items_by_type_and_subtype("Buildable", unit["-subtype"]):
				if e.get("unit") is Dictionary and not ("villain" in str(e.unit["-type"])) and not ("mega" in str(e.unit["-type"])) \
						and SimUtil.i(e.unit.get("-tier", "1")) == t and unit.get("-unitClass") == e.get("-unitClass"):
					proposed.append(e)
		proposed.sort_custom(func(a, b):
			var ta := SimUtil.i(a.unit.get("-tier", "1"))
			var tb := SimUtil.i(b.unit.get("-tier", "1"))
			return ta > tb if ta != tb else str(a["-code"]) < str(b["-code"]))
		new_units.append(proposed[0])
	return recompress_unit_fleet(new_units)


static func recompress_unit_fleet(units: Array) -> Variant:
	var prev: Variant = null
	var fleet := [{}]
	for u: Dictionary in units:
		var e: String = u["-code"]
		if fleet[-1].has("-" + e) and e != prev:
			fleet.append({})
		fleet[-1]["-" + e] = str(SimUtil.i(fleet[-1].get("-" + e, "0")) + 1)
		prev = e
	if fleet.size() > 1:
		return fleet
	return fleet[0] if not fleet[0].is_empty() else ""


func increment_mastery() -> void:
	var campaign: Dictionary = s.world().campaign
	if not has_battle_context():
		return
	var c := ctx()
	if not campaign.mastery.has(c.map_name):
		campaign.mastery[c.map_name] = 0
	var m := int(campaign.mastery[c.map_name])
	if (m >> (int(c.island) * 2)) & 3 != 3:
		campaign.mastery[c.map_name] = m + (1 << (int(c.island) * 2))


func get_island_mastery(map_name: String, island: int) -> int:
	return (int(s.world().campaign.mastery.get(map_name, 0)) >> (island * 2)) & 3


func get_island_mastery_from_battle() -> int:
	if not has_battle_context() or not ctx().replaying:
		return 0
	return get_island_mastery(ctx().map_name, int(ctx().island))


func get_min_island_mastery_from_battle() -> int:
	if not has_battle_context() or not ctx().replaying:
		return 0
	var map_name: String = ctx().map_name
	var n := SimUtil.simple_list(GameData.item_by_code(map_name).get("island", [])).size()
	var m := 1 << 30
	for idx in n:
		m = mini(m, get_island_mastery(map_name, idx))
	return m


func get_mastery_scalar() -> float:
	var m := get_island_mastery_from_battle()
	return 1.0 + 0.5 * (m - 1) if m > 0 else 1.0


func get_reward_multiplier() -> float:
	if not has_battle_context() or not ctx().replaying:
		return 1.0
	var span := 10
	var lead_map := get_lead_map()
	var lead_item := GameData.item_by_code(lead_map)
	var lead_island: int = get_active_island_by_map(lead_map)[1]
	var cur_item := GameData.item_by_code(ctx().map_name)
	if lead_map != ctx().map_name or lead_island != int(ctx().island):
		var factor := span - mini(SimUtil.i(SimUtil.simple_list(lead_item.island)[lead_island]["-globalIslandIndex"]) \
			- SimUtil.i(SimUtil.simple_list(cur_item.island)[int(ctx().island)]["-globalIslandIndex"]), span)
		return factor * (1.0 / span) if factor > 0 else 0.01
	return 1.0


func get_lead_map() -> String:
	var lead := "C001"
	var campaign: Dictionary = s.world().campaign
	while true:
		var item := GameData.item_by_code(lead)
		var island: int = get_active_island_by_map(lead)[1] if campaign.active.has(lead) else 0
		if island < SimUtil.simple_list(item.get("island", [])).size():
			return lead
		if not item.has("-unlocks"):
			return "C001"
		lead = item["-unlocks"]
	return lead


# ------------------------------------------------------------------ consumables

func assign_consumable_response(params: Dictionary) -> Dictionary:
	var init := init_battle(params)
	var friendlies: Array = init[0]
	var friendly_strengths: Array = init[1]
	var baddies: Array = init[2]
	var baddie_strengths: Array = init[3]
	var active: Array = init[4]
	var meta := {"newPVE": 0}
	var targeted := false
	var enemy_turn := false
	var casting_ai := false
	var selected: Variant = null
	var consumables := GameData.items_by_type_and_subtype("consumable", "consumable")

	if params.get("code") == "A0A":
		var damaged := false
		for idx in friendlies.size():
			if friendly_strengths[idx] < get_unit_max_strength(friendlies[idx], true):
				damaged = true
		var level := 6
		var name: String = SimUtil.s(params.get("name", "0"))
		if name == "-1":
			level = int(s.player().level) + 5
		elif name.length() > 0 and (name[0] >= "A" and name[0] <= "z") and not name[0].is_valid_int():
			level = SimUtil.i(GameData.item_by_code(name).level)
		else:
			for n: Dictionary in s.user().get("neighbors", []):
				if SimUtil.s(n.uid) == name:
					level = int(n.level)
		var valid := consumables.filter(func(c):
			var cc: Dictionary = c.get("consumable", {})
			return not c.has("-secondary") and SimUtil.i(c.get("requiredLevel", "0")) <= level \
				and (damaged or cc.get("-target") == "enemy" or SimUtil.i(cc.get("-di", "0")) >= 0) \
				and not c.has("requiredDate") and str(cc.get("-allypower", "true")) != "false")
		if s.player().tutorialProgress == "tut_step_krunsch1AllyUsed":
			valid = [GameData.item_by_code("N04")]
		var r := s.roll_random_between(0, valid.size() - 1)
		selected = valid[SimUtil.py_round(r)]
		s.quests.handle_quest_progress(meta, s.quests.progress_use_aoa_consumable(selected))
	elif params.get("name") == "AI":
		var secondaries := []
		for idx in baddies.size():
			var sec: Variant = get_unit_secondary(baddies[idx])
			if sec != null and not is_stunned(["enemy", idx], active):
				secondaries.append(sec)
		if secondaries.is_empty():
			push_error("no secondary")
			return SimServices.response(meta)
		var sc := GameData.item_by_code(secondaries[0])
		enemy_turn = true
		var chance := s.roll_random_float()
		casting_ai = chance < float(sc.consumable["-castpercent"])
		selected = null
	else:
		selected = GameData.item_by_code(params.code)
		targeted = true
		enemy_turn = is_affected_by_consumable(["AI", null], {"consumable": {}}, active)
		s.quests.handle_quest_progress(meta, s.quests.progress_use_general_consumable(selected, enemy_turn))

	if selected != null:
		var cc: Dictionary = selected.consumable
		var target: Array
		if cc.get("-type") != "all":
			if (cc.get("-target") == "enemy") != enemy_turn:
				var live := get_alive_unit_index(baddie_strengths)
				var tb: int
				if targeted:
					tb = SimUtil.i(params.id)
				else:
					tb = live[SimUtil.py_round(s.roll_random_between(0, SimUtil.py_round(live.size() - 1)))] if live.size() > 1 else live[0]
				apply_consumable_direct_impact(meta, selected, tb, baddies, baddie_strengths, params, false, active)
				target = ["enemy", tb]
			else:
				var live := get_alive_unit_index(friendly_strengths)
				var tf: int
				if targeted:
					tf = SimUtil.i(params.id)
				elif enemy_turn:
					tf = -1
					for idx in friendly_strengths.size():
						if friendly_strengths[idx] > 0 and not is_affected_by_consumable(["ally", idx], selected, active):
							tf = idx
							break
				else:
					tf = live[SimUtil.py_round(s.roll_random_between(0, SimUtil.py_round(live.size() - 1)))] if live.size() > 1 else live[0]
				apply_consumable_direct_impact(meta, selected, tf, friendlies, friendly_strengths, params, true, active)
				target = ["ally", tf]
		else:
			if (cc.get("-target") == "enemy") != enemy_turn:
				for idx in baddies.size():
					apply_consumable_direct_impact(meta, selected, idx, baddies, baddie_strengths, params, false, active)
				if not targeted and not enemy_turn and get_alive_unit_index(baddie_strengths).size() > 1:
					s.roll_random_float()
				target = ["enemy", null]
			else:
				for idx in friendlies.size():
					apply_consumable_direct_impact(meta, selected, idx, friendlies, friendly_strengths, params, true, active)
				if not targeted and not enemy_turn and get_alive_unit_index(friendly_strengths).size() > 1:
					s.roll_random_float()
				target = ["ally", null]
		if SimUtil.i(cc.get("-duration", "0")) > 0:
			active.append([selected, target, SimUtil.i(cc.get("-duration", "0"))])
		if selected["-name"] == "consumable75":
			for idx in friendlies.size():
				active.append([selected, ["ally", idx], 9999999])
		if targeted and enemy_turn:
			process_consumable_end_turn(active, baddie_strengths, friendly_strengths, false)
		elif not enemy_turn:
			process_consumable_end_turn(active, baddie_strengths, friendly_strengths, true)
		handle_win(baddie_strengths, meta, params, friendlies, friendly_strengths)
		handle_loss(friendly_strengths)
		if targeted and enemy_turn:
			consume_consumables(active)
	if casting_ai:
		active.append([{"consumable": {}}, ["AI", null], -1])
	return SimServices.response(meta)


static func get_alive_unit_index(strengths: Array) -> Array:
	var out := []
	for idx in strengths.size():
		if strengths[idx] > 0:
			out.append(idx)
	return out


func apply_consumable_direct_impact(meta: Dictionary, sel: Dictionary, t: int, units: Array, strengths: Array,
		params: Dictionary, ally: bool, active: Array) -> void:
	var cc: Dictionary = sel.consumable
	var current: Variant = strengths[t]
	var di := SimUtil.i(cc.get("-di", 0))
	var damage: Variant = di
	var against := SimUtil.simple_list(cc.get("against", ""))
	var live := get_alive_unit_index(strengths)
	for a: Dictionary in against:
		if a["-type"] in [get_unit_type(units[t]), get_unit_terrain(units[t])]:
			damage = float(damage) * float(a["-mod"])
	var side := "ally" if ally else "enemy"
	if damage > 0 and is_shielded([side, t], active):
		consume_shield([side, t], active)
	elif strengths[t] > 0:
		if cc.get("-type") == "all" and sel.get("-subtype") == "secondary" and cc.has("-percent"):
			if s.roll_random_float() > SimUtil.i(cc["-percent"]) / 100.0:
				damage = 0
		strengths[t] -= damage
		if not ally and 1 >= strengths[t] and strengths[t] > 0:
			strengths[t] = 0
		if strengths[t] <= 0:
			strengths[t] = 0
			if ally:
				s.quests.handle_quest_progress(meta, s.quests.progress_battle_damage_count("battleKill", 1, {}, units[t]))
				do_battle_rewards("kill", current, current, 0)
		var mx: Variant = get_unit_max_strength(units[t], ally, params)
		if strengths[t] > mx:
			strengths[t] = mx
	if cc.has("-chipFactor"):
		var tpos := live.find(t)
		for idx in live.size():
			var cur2: Variant = strengths[live[idx]]
			var col: Variant = int(ceilf(adjacent_factor(tpos, idx, live.size()) * SimUtil.i(cc["-chipFactor"]) * SimUtil.i(cc.get("-di", 0)) / 100.0))
			for a: Dictionary in against:
				if a["-type"] in [get_unit_type(units[live[idx]]), get_unit_terrain(units[live[idx]])]:
					col = float(col) * float(a["-mod"])
			strengths[live[idx]] -= col
			if not ally and 1 >= strengths[live[idx]] and strengths[live[idx]] > 0:
				strengths[live[idx]] = 0
			if strengths[live[idx]] <= 0:
				strengths[live[idx]] = 0
				if ally:
					s.quests.handle_quest_progress(meta, s.quests.progress_battle_damage_count("battleKill", 1, {}, units[live[idx]]))
					do_battle_rewards("kill", cur2, cur2, 0)


static func adjacent_factor(u1: int, u2: int, count: int) -> int:
	if u1 == u2 or count == 1:
		return 0
	match count:
		2: return 4
		3: return [[0, 4, 3], [4, 0, 3], [3, 4, 0]][u1][u2]
		4: return [[0, 4, 0, 0], [4, 0, 3, 0], [0, 4, 0, 3], [0, 0, 4, 0]][u1][u2]
		5: return [[0, 4, 3, 0, 0], [4, 0, 3, 2, 0], [4, 3, 0, 2, 1], [0, 4, 3, 0, 2], [0, 0, 4, 3, 0]][u1][u2]
	return 0


static func target_matches(ct: Array, target: Array) -> bool:
	return ct[0] == target[0] and (ct[1] == target[1] or ct[1] == null)


static func is_stunned(target: Array, active: Array) -> bool:
	for c: Array in active:
		if target_matches(c[1], target) and c[0].get("consumable", {}).get("-disable") == "stun":
			return true
	return false


static func is_affected_by_consumable(target: Array, used: Dictionary, active: Array) -> bool:
	for c: Array in active:
		if target_matches(c[1], target) and c[0] == used:
			return true
	return false


static func get_consumable_int(target: Array, active: Array, field: String) -> int:
	var total := 0
	for c: Array in active:
		if target_matches(c[1], target):
			total += SimUtil.i(c[0].get("consumable", {}).get(field, "0"))
	return total


static func consume_shield(hit: Array, active: Array) -> void:
	var kept := active.filter(func(c): return c[0].get("consumable", {}).get("-givesAbility") != "shield" or not target_matches(c[1], hit))
	active.clear()
	active.append_array(kept)


static func is_shielded(target: Array, active: Array) -> bool:
	for c: Array in active:
		if target_matches(c[1], target) and c[0].get("consumable", {}).get("-givesAbility") == "shield":
			return true
	return false


func defenseshield_upgrade_activate(friendlies: Array, active: Array) -> void:
	for idx in friendlies.size():
		if handle_shield_upgrades(friendlies, idx):
			active.append([GameData.item_by_code("N75"), ["ally", idx], 9999999])


# ------------------------------------------------------------------ ai

func ai_best_attack(players: Array, pstr: Array, baddies: Array, bstr: Array, active: Array) -> Array:
	var first_random := s.roll_random_float()
	var best_units := []
	for idx in players.size():
		if pstr[idx] > 0:
			best_units.append(ai_best_unit(baddies, bstr, players[idx], first_random, active, "enemy") + [idx])
	var max_grade: int = -1000000
	for b: Array in best_units:
		max_grade = maxi(max_grade, b[1])
	var pairings := best_units.filter(func(b): return b[1] == max_grade and b[1] >= 0)
	var best_pairing: Array
	if not pairings.is_empty():
		best_pairing = pairings[SimUtil.py_round(s.roll_random_between(0, pairings.size() - 1)) if pairings.size() > 1 else 0]
		best_pairing = [pairings[0][0], best_pairing[1], best_pairing[2]]
	else:
		best_pairing = [null, 0, null]

	var best_units_2 := []
	for idx in baddies.size():
		if bstr[idx] > 0:
			best_units_2.append(ai_best_unit(players, pstr, baddies[idx], first_random, active, "ally") + [idx])
	var max_grade_2: int = -1000000
	for b: Array in best_units_2:
		max_grade_2 = maxi(max_grade_2, b[1])
	var best_players := best_units_2.filter(func(b): return b[1] == max_grade_2).map(func(b): return b[0])
	var best_pairing_2: Array
	if not best_players.is_empty() and best_players[0] != null:
		var bp: int = best_players[0]
		var second_random := s.roll_random_float()
		best_pairing_2 = ai_best_unit(baddies, bstr, players[bp], second_random, active, "enemy") + [bp]
	elif not best_players.is_empty():
		var second_random := s.roll_random_float()
		best_pairing_2 = [null, 0, null]
	else:
		best_pairing_2 = [null, 0, null]
	var ratio: float = float(best_pairing_2[1]) / float(max_grade) if max_grade > 0 else 0.0
	var third_random := s.roll_random_float()
	var opposite_day := third_random < 0.2
	return best_pairing if (ratio < 0.5) != opposite_day else best_pairing_2


func ai_best_unit(first_units: Array, strengths: Array, second_unit: Dictionary, random: float, active: Array, group: String) -> Array:
	var best_grade := -1
	for idx in first_units.size():
		if strengths[idx] > 0 and not is_stunned([group, idx], active):
			best_grade = maxi(best_grade, get_hit_chance(first_units[idx], second_unit))
	var best := []
	for idx in first_units.size():
		if strengths[idx] > 0 and not is_stunned([group, idx], active) and get_hit_chance(first_units[idx], second_unit) == best_grade:
			best.append(idx)
	if not best.is_empty():
		return [best[SimUtil.py_round(random * (best.size() - 1))], best_grade]
	return [null, -1]


# ------------------------------------------------------------------ rewards

func do_battle_rewards(hit_type: String, max_strength: Variant, damage: Variant, friendly_max_strength: Variant) -> void:
	var coins: Variant = int(ceilf(float(max_strength) * float(damage) * 0.01))
	var rare: Variant = int(ceilf(float(max_strength) * float(damage) * 0.0001))
	var rare_count := 0
	var xp: Variant = 1
	var energy := 0
	var rare_type := int(fmod(float(friendly_max_strength), 5.0))
	if hit_type == "glancinghit":
		coins = 0
	elif hit_type == "criticalkill":
		coins *= 3
		rare_count = 3
		xp = 3
		energy = 1 if s.roll_reward_random_float() <= 0.8 else 0
		energy += 1 if s.roll_reward_random_float() <= 0.2 else 0
	elif hit_type == "criticalhit":
		rare_count = 1
		energy = 1 if s.roll_reward_random_float() <= 0.25 else 0
	rare *= rare_count
	var scalar := get_mastery_scalar()
	if scalar != 1.0:
		coins = coins * scalar
		xp = xp * scalar
		rare = rare * scalar
		energy = 0
	var wd := s.world()
	wd.resources.coins += coins
	s.player().xp += xp
	if rare:
		wd.resources[wd.resourceOrder[rare_type]] += rare
	if energy:
		s.player().energy += energy
		wd.resources.energy += energy
