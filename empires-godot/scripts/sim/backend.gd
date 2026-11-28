class_name Backend
extends RefCounted

# in-process replacement for the AMF gateway (empires-server.post_gateway): same service names,
# same response shapes. the UI calls backend.call("WorldService.performAction", [...]).

var sim: Sim


func _init(p_sim: Sim) -> void:
	sim = p_sim


func call_service(name: String, params: Array = []) -> Dictionary:
	var sv := sim.services
	var p0: Variant = params[0] if params.size() > 0 else null
	match name:
		"UserService.initUser": return sv.user_response()
		"UserService.tutorialProgress": return sv.tutorial_progress(p0)
		"WorldService.performAction": return sv.perform_action(params)
		"UserService.setSeenFlag": return sv.seen_flag(p0)
		"WorldService.genericString": return sv.generic_string(p0)
		"UserService.streakBonus": return sv.streak_bonus(p0)
		"UserService.setWorldName": return sv.set_world_name(p0)
		"WorldService.updateRoads", "WorldService.moveRoad", "WorldService.sellRoad": return sv.update_roads(p0)
		"UserService.streamPublish": return sv.stream_publish(params)
		"UserService.saveOptions": return sv.save_options(p0)
		"WorldService.fullScreen": return sv.full_screen()
		"WorldService.viewZoom": return sv.view_zoom(p0.get("zoom") if p0 is Dictionary else p0)
		"WorldService.loadWorld": return sv.load_world(params)
		"VisitorService.help": return sv.tend_ally(params)
		"VisitorService.accept": return sv.accept_tend_ally(params)
		"VisitorService.decline": return sv.decline_tend_ally(params)
		"WorldService.addFleet": return sv.add_fleet(p0)
		"RequestService.partRequest": return sv.part_request(params)
		"RequestService.crewRequest": return sv.crew_request(params)
		"UserService.buyExpansion": return sv.buy_expansion(p0)
		"UserService.buyItem": return sv.buy_item_response(p0)
		"UserService.buyItems": return sv.buy_items(p0)
		"UserService.useItem": return sv.use_item(p0)
		"UserService.buyQuestTask": return sv.buy_quest_task(p0)
		"UserService.purchaseContractUnlock": return sv.purchase_contract_unlock(p0)
		"UserService.purchaseEnergyRefill": return sv.purchase_energy_refill(p0)
		"WorldService.select": return sv.select(p0)
		"WorldService.exitBattle": return sv.exit_battle()
		"WorldService.spawnFleet": return sim.battle.spawn_fleet(p0)
		"WorldService.resolveBattle": return sim.battle.battle_complete_response(p0)
		"WorldService.assignConsumable": return sim.battle.assign_consumable_response(p0)
		"WorldService.beginNextCampaign": return sim.battle.next_campaign_response(p0)
		"PVPService.getUsersInvaderChallenges": return sim.battle.invader_response()
		"PVPService.loadEnemyFleetForChallenge": return sim.battle.load_enemy_fleet_for_challenge(p0)
		"PVPService.loadChallenge": return sim.battle.load_challenge(p0)
		"PVPService.acceptFriendRepel": return sim.battle.accept_friend_repel(p0)
	return SimServices.response(SimServices.new_meta())   # dummy_response
