import math

import msgspec
from flask import session, g

from game_settings import lookup_item_by_code, game_settings, get_zid, lookup_items_by_type_and_subtype, lookup_wave
from logger import report_battle_log
from quest_engine import lookup_quest, get_tasks, simple_list, get_seed_w, get_seed_z, roll_random_between, \
    handle_quest_progress, progress_action, roll_random_float, all_lambda, progress_parameter_equals, do_rewards, \
    roll_reward_random_float, progress_battle_damage_count, progress_useAOA_consumable, progress_useGeneral_consumable, \
    progress_parameter_implies
from depots import depot_units, depot_by_id, take_depot_unit, add_depot_unit
from save_engine import get_saves, store_session


class StaleBattleReference(Exception):
    """Raised when a request references a fleet/battle the server no longer has
    (e.g. a queued client request replayed after the battle/session was reset)."""
    pass


def battle_complete_response(params):
    activate_battle_for(params)
    friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables = init_battle(params)
    strengths_before = list(friendly_strengths)
    context = current_battle_context()
    if context is not None and context.kind and not context.player_fleet and params.get('fleet'):
        context.player_fleet = params['fleet']
    meta = {"newPVE": 0}

    if 'id' in params:
        [player_unit_id, enemy_unit_id] = params['id']  #player turn
        player_turn = True
    else:
        player_turn = False
        enemy_unit_id, _, player_unit_id = ai_best_attack(friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables)

    if enemy_unit_id is not None and player_unit_id is not None:
        ally_target = ("ally", player_unit_id)
        enemy_target = ("enemy", enemy_unit_id)
        first_target = ally_target if player_turn else enemy_target
        second_target = enemy_target if player_turn else ally_target

        # print("repr baddies", baddies)
        baddie_max_strength = get_unit_max_strength(baddies[enemy_unit_id], False, params)
        baddie_weak = get_unit_weak(baddies[enemy_unit_id])
        baddie_unit_type = get_unit_type(baddies[enemy_unit_id])

        friendly_max_strength = get_unit_max_strength(friendlies[player_unit_id], True)
        friendly_weak = get_unit_weak(friendlies[player_unit_id])
        friendly_unit_type = get_unit_type(friendlies[player_unit_id])

        friendly_strength = friendly_strengths[player_unit_id]
        baddie_strength = baddie_strengths[enemy_unit_id]

        init_seed = ["init seed", get_seed_w(), get_seed_z()]
        roll = unit_roll(friendly_weak if player_turn else baddie_weak, baddie_weak if player_turn else friendly_weak)

        crit, direct = get_hit_value(friendly_unit_type if player_turn else baddie_unit_type, baddie_unit_type if player_turn else friendly_unit_type)
        if player_turn:
            crit, direct = handle_accurancy_upgrades(crit, direct, friendlies, player_unit_id)

        accuracy = (get_consumable_accuracy(first_target, active_consumables) - get_consumable_evasion(second_target, active_consumables)) * 0.01
        crit -= accuracy
        direct -= accuracy

        hit = roll >= direct

        base_damage = get_combat_damage_base(friendlies[player_unit_id], baddies[enemy_unit_id]) if player_turn \
            else get_combat_damage_base(baddies[enemy_unit_id], friendlies[player_unit_id])

        if player_turn:
            damage = base_damage * (3 * friendly_max_strength + baddie_strength) / (3 * baddie_strength + friendly_max_strength)
            damage = damage / 100 * baddie_max_strength
        else:
            damage = base_damage * (3 * baddie_max_strength + friendly_strength) / (3 * friendly_strength + baddie_max_strength)
            damage = damage / 100 * friendly_max_strength


        consumable_extra_damage = \
            get_consumable_damage(first_target, active_consumables) - \
            get_consumable_shield(second_target, active_consumables)
        damage += max(consumable_extra_damage, -damage) # can't get negative damage by shield

        if consumable_extra_damage:
            print("Consumable extra damage", max(consumable_extra_damage, -damage))

        if player_turn:
            damage = handle_damage_upgrades(damage, friendlies, player_unit_id)

        damage = math.floor(damage * 10 ** 3) / 10 ** 3

        glance = 0.10
        critter = 1.5

        hit_type = "directhit"

        if not hit:
            damage *= glance
            hit_type = "glancinghit"
        elif roll != 2 and roll >= crit:
            damage *= critter
            hit_type = "criticalhit"

        damage = math.ceil(damage)

        if player_turn:
            baddie_strengths[enemy_unit_id] -= damage
            if baddie_strengths[enemy_unit_id] == 1:
                damage +=1
                baddie_strengths[enemy_unit_id] -= 1
                print("Enemy inced to prevent 1 strength")
            if baddie_strengths[enemy_unit_id] <= 0:
                baddie_strengths[enemy_unit_id] = 0 #dead
                print("Enemy unit", enemy_unit_id, "down")
                hit_type = "kill" if hit_type != "criticalhit" else "criticalkill"
                handle_quest_progress(meta, progress_battle_damage_count("battleKill", 1, friendlies[player_unit_id], baddies[enemy_unit_id]))
                # session["battle"] = None
            print("Attacking for", damage , "damage, enemy hp:", baddie_strengths[enemy_unit_id], roll, "after seed", get_seed_w(),get_seed_z(), repr(init_seed))
            doBattleRewards(hit_type, baddie_max_strength, damage, friendly_max_strength)
            handle_quest_progress(meta, progress_battle_damage_count("battleDamage", damage, friendlies[player_unit_id], baddies[enemy_unit_id]))

        elif damage > 0 and is_shielded(ally_target, active_consumables) == True:
            consume_shield(ally_target, active_consumables)

        else:
            friendly_strengths[player_unit_id] -= damage
            if friendly_strengths[player_unit_id] <= 0:
                friendly_strengths[player_unit_id] = 0  # dead
                print("Player unit", player_unit_id, "down")
                # session["battle"] = None
            print("Taken", damage, "damage, player hp:", friendly_strengths[player_unit_id], roll, "after seed", get_seed_w(),get_seed_z(), repr(init_seed))
    else:
        print("Stun skipped turn")
        player_unit_id = next((i for strength, i in zip(friendly_strengths,range(len(friendly_strengths))) if strength > 0), None)
        enemy_unit_id = next((i for strength, i in zip(baddie_strengths,range(len(baddie_strengths))) if strength > 0), None)
        ally_target = ("ally", player_unit_id)
        roll = 0

    result = {"attackerStunned": None, "psh": 1 if is_shielded(ally_target, active_consumables) else 0, "esh": 0, "ps": friendly_strengths[player_unit_id], "es": baddie_strengths[enemy_unit_id], "hv": None, "ur": roll,
     "playerUnit": player_unit_id, "enemyUnit": enemy_unit_id, "seeds": {"w": get_seed_w(), "z": get_seed_z()},
     "energy": None}

    process_consumable_end_turn(active_consumables, baddie_strengths, friendly_strengths, player_turn)
    remove_killed_player_units(strengths_before, friendly_strengths)
    handle_win(baddie_strengths, meta, params, friendlies, friendly_strengths)
    handle_loss(friendly_strengths)

    report_battle_log(friendly_strengths, baddie_strengths, player_turn, player_unit_id, enemy_unit_id, active_consumables)
    if not player_turn:
        consume_consumables(active_consumables)
    battle_complete_response = {"errorType": 0, "userId": 1, "metadata": meta, "data": result}
    return battle_complete_response

#             "-disable": "stun",
# "-attack": "-99", accurancy debuff
# "-attack": "99",  buff accurancy
# "-shield": "5", BuffHunkerDown
#              "-defend": "99", BuffEvasive
# "-dot": "5" , PoisonGas

def process_consumable_end_turn(active_consumables, baddie_strengths, friendly_strengths, player_turn):
    for consumable_tuple in active_consumables:
        (consumable, target, tries) = consumable_tuple

        if not player_turn: # enemy dot after enemy turn
            if target[0] == "enemy" and target[1] is None:
                # apply to all baddies
                for selected_baddie in range(len(baddie_strengths)):
                    apply_dot_damage(consumable, selected_baddie, baddie_strengths, "Baddie")
            elif target[0] == "enemy":
                # apply to target[1]
                apply_dot_damage(consumable, target[1], baddie_strengths, "Baddie")
        else: # player dot after player turn
            if target[0] == "ally" and target[1] is None:
                for selected_friendly in range(len(friendly_strengths)):
                    apply_dot_damage(consumable, selected_friendly, friendly_strengths, "Friendly")
            elif target[0] == "ally":  #if  target[0] == "ally":
                apply_dot_damage(consumable, target[1], friendly_strengths, "Friendly")

    # active_consumables[:] = [(consumable, target, tries - (1 if is_consumable_for_turn(target, player_turn) else 0)) for consumable, target, tries
    #                          in active_consumables if tries > (1 if is_consumable_for_turn(target, player_turn) else 0)]


def consume_consumables(active_consumables):
    active_consumables[:] = [(consumable, target, tries - 1) for consumable, target, tries
                             in active_consumables if tries > 1]



def is_consumable_for_turn(target, player_turn):
    return (target[0] == "ally" and player_turn) or (target[0] in ["enemy", "AI"] and not player_turn)


def apply_dot_damage(consumable, selected_unit, strengths, target_description):
    dot_damage = int(consumable["consumable"].get("-dot", "0"))
    if dot_damage:
        print("Applying", dot_damage, "damage over time")

        if strengths[selected_unit] > 0:
            strengths[selected_unit] -= dot_damage
            print(target_description, selected_unit, "strength", strengths[selected_unit])
            if strengths[selected_unit] <= 0:
                strengths[selected_unit] = 0
                print(target_description, selected_unit, "down by consumable")


def handle_loss(friendly_strengths):
    if sum(friendly_strengths) == 0:
        print("Player defeated")
        context = current_battle_context()
        # a lost survival wave can still be continued (continueGame): keep what the continue needs
        finish_battle(context, continuable=context is not None and context.kind == "survival")
        if context is not None and context.kind == "survival" and session.get("survival"):
            session["survival"]["lost"] = True  # the client can still pay to continue the wave (continueGame)
        session["battle"] = None


def handle_win(baddie_strengths, meta, params, friendlies, friendly_strengths):
    if sum(baddie_strengths) == 0:
        print("Enemy defeated")
        session["last_battle"] = session["battle"]

        replaying = session["battle"][3].replaying
        battle_island = session["battle"][3].island


        handle_quest_progress(meta, all_lambda(progress_action("fight"),
                                               progress_parameter_implies("_fleetname", params.get("target"))))
        map_name, current_island, map_item = get_current_island(params)

        if replaying:
            current_island = battle_island
        if current_island is not None:
            handle_quest_progress(meta, all_lambda(progress_action("islandWin"),
                                                   progress_parameter_equals("_island", str(current_island))))
            reward_multiplier = get_reward_multiplier()
            combat_replay_reward_minimum = 100# combatReplayRewardMinimum

            modifier = (lambda a: math.ceil(
                a * reward_multiplier if a <= combat_replay_reward_minimum else max(a * reward_multiplier,
                                                                                    combat_replay_reward_minimum))) if replaying else lambda a: a
            item_modifier = (lambda a: 0) if replaying else lambda a: a
            do_rewards("Campaign", map_item['island'][current_island].get("reward"), meta, inc_modifier=modifier, item_modifier=item_modifier)
            if not replaying:
                do_rewards("Liberty Bond", {"_type": "item", "_item": "xk01", "_count": "1"}, meta)

            if not replaying:
                next_island_id = map_item['island'][current_island].get('-unlocks')
                if next_island_id is not None:
                    print("Activating next island", map_name, next_island_id)
                    set_active_island_by_map(map_name, int(next_island_id))
                else:
                    print("Current island group finished", map_name)
                    set_active_island_by_map(map_name, len(map_item['island']))
            else:
                print("Currently replaying no island activation needed")
            tokens_before = get_min_island_mastery_from_battle()
            increment_mastery()
            tokens_after = get_min_island_mastery_from_battle()
            if tokens_after > tokens_before:
                do_rewards("Mastery Token", {"_type": "item", "_item": "VTK", "_count": "1"}, meta)

        elif "attackHostId" in params:
            print("challenge won")
            invasion_complete(params["attackHostId"], params, friendlies, friendly_strengths)
        elif params.get('target') == "FleetName":
            if session["fleets"]["FleetName"].get("invaded_uid"):
                print("neighbor repel won")
                neighbor_repelled(session["fleets"]["FleetName"])
            elif session["fleets"]["FleetName"]["status"] == 4096:
                print("survival won")
            else:
                print("repel won")
                del session['user_object']["pvp"]["invaders"]["u" + session["fleets"]["FleetName"]["uid"]]
        elif params.get('name') == "FleetName":
            [(fleet_name, enemy_fleet)] = [(k, v) for k, v in session['fleets'].items() if isinstance(v, dict) and v.get('name') == "FleetName"]
            if enemy_fleet["invader"]:
                if enemy_fleet.get("invaded_uid"):
                    print("neighbor repel with consumable won")
                    neighbor_repelled(enemy_fleet)
                elif session["fleets"]["FleetName"]["status"] == 4096:
                    print("survival with consumable won")
                else:
                    print("repel with consumable won")
                    del session['user_object']["pvp"]["invaders"]["u" + enemy_fleet['uid']]
            else:
                print("challenge with consumable won")
                invasion_complete(enemy_fleet['uid'], params, friendlies, friendly_strengths)
        context = current_battle_context()
        survival = session.get("survival")
        if context is not None and context.kind == "survival" and survival:
            survival["wave_won"] = True  # the client asks for the next wave (loadSurvivalMode without a set)
            if survival["wave"] >= survival_last_wave():
                print("Survival mode completed")
                finish_battle(context)
                session["survival"] = None
        else:
            finish_battle(context)
        session["battle"] = None


def neighbor_repelled(enemy_fleet):
    [save] = [save for save in get_saves() if
              str(save['user_object']["userInfo"]["player"]["uid"]) == str(enemy_fleet.get("invaded_uid"))]
    save['user_object']["pvp"]["invaders"]["u" + str(enemy_fleet.get("uid"))]["dID"] = get_zid()
    store_session(save)


def invasion_complete(enemy_fleet_uid, params, friendlies, friendly_strengths):
    [save] = [save for save in get_saves() if
              str(save['user_object']["userInfo"]["player"]["uid"]) == str(enemy_fleet_uid)]
    save['user_object']["pvp"]["invaders"]["u" + str(get_zid())]["status"] = 2
    save['user_object']["pvp"]["invaders"]["u" + str(get_zid())]["attacker_fleet"] = [format_player_fleet(friendlies[i]["-code"]) for i in get_alive_unit_index(friendly_strengths)]
    store_session(save)


def cancel_unstarted_invasions():
    for save in get_saves():
        if save['user_object']["pvp"]["invaders"].get("u" + str(get_zid()), {}).get("status") == 1:
            del save['user_object']["pvp"]["invaders"]["u" + str(get_zid())]
            store_session(save)


def get_next_fleet(fleet_name):
    return session['fleets'][get_next_fleet_name(fleet_name)]


def save_unit_code(code):
    """The code a battle unit has in the save. The parts of the player's Titan fight under a code for the side they are
    on (left arm PT10, right arm PT20) and are both the same part in the inventory and the research (PT60), which the
    settings call their template (MegaUnitUtils.getMegaUnitTemplateCode)."""
    return (lookup_item_by_code(code).get("unit") or {}).get("template", code)


def unit_research(code):
    return session['user_object']["userInfo"]["world"]["research"].get(save_unit_code(code)) or []


def handle_damage_upgrades(damage, friendlies, player_unit_id):
    upgrades = unit_research(friendlies[player_unit_id]["-code"])
    for upgrade in upgrades:
        upgrade_item = lookup_item_by_code(upgrade)
        mod_damage = upgrade_item["modifier"].get("-damage")
        if mod_damage:
            if upgrade_item["modifier"].get("-percent"):
                damage *= 1 + float(mod_damage) / 100
                print("Applying damage upgrade for", mod_damage, "percent")
            else:
                damage += int(mod_damage)
                print("Applying damage upgrade for", mod_damage, "more")
    return damage


def handle_accurancy_upgrades(crit, direct, friendlies, player_unit_id):
    upgrades = unit_research(friendlies[player_unit_id]["-code"])
    for upgrade in upgrades:
        upgrade_item = lookup_item_by_code(upgrade)
        mod_accuracy = upgrade_item["modifier"].get("-accuracy")
        if mod_accuracy:
            crit -= float(mod_accuracy) / 100
            direct -= float(mod_accuracy) / 100
            print("Applying hit chance upgrade for", mod_accuracy, "percent")

    return crit, direct


def handle_strength_upgrades(strength, unit):
    upgrades = unit_research(unit["-code"])
    for upgrade in upgrades:
        upgrade_item = lookup_item_by_code(upgrade)
        mod_damage = upgrade_item["modifier"].get("-strength")
        if mod_damage:
            if upgrade_item["modifier"].get("-percent"):
                strength *= 1 + float(mod_damage) / 100
                print("Applying strength upgrade for", mod_damage, "percent")
            else:
                strength += int(mod_damage)
                print("Applying strength upgrade for", mod_damage, "more")
    return strength


def handle_shield_upgrades(friendlies, player_unit_id):
    upgrades = unit_research(friendlies[player_unit_id]["-code"])
    for upgrade in upgrades:
        upgrade_item = lookup_item_by_code(upgrade)
        mod_shield = upgrade_item["modifier"].get("-shields")
        if mod_shield:
            return True
    return False


def init_battle(params):
    g.friendly_fleet = None  # the session fleet the friendlies come from (None: a quest's own units)
    try:
        if 'target' not in params:
            fleet_or_name = params['fleet'] if params['fleet'] else params['name']
            if params.get("name") == "AI":
                if params['map'] is not None:
                    context = current_battle_context()
                    if context is not None and context.player_fleet in session['fleets'] and context.enemy_fleet in session['fleets']:
                        friendlies_fleet_name, baddies_fleet_name = context.player_fleet, context.enemy_fleet
                    else:
                        future_enemy_fleet = get_new_enemy_fleet_name()
                        friendlies_fleet_name = get_previous_fleet_name(get_previous_fleet_name(get_previous_fleet_name(future_enemy_fleet)))
                        baddies_fleet_name = get_previous_fleet_name(get_previous_fleet_name(future_enemy_fleet))
                    if friendlies_fleet_name not in session['fleets'] or baddies_fleet_name not in session['fleets']:
                        raise StaleBattleReference(
                            f"AI consumable cast: computed fleet names {friendlies_fleet_name!r}/"
                            f"{baddies_fleet_name!r} not in session (fleet-numbering mismatch, "
                            f"e.g. battle fleet {params.get('fleet')!r} uses a different sequence)")
                    g.friendly_fleet = friendlies_fleet_name
                    friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                                  session['fleets'][friendlies_fleet_name]]
                    baddies = [lookup_item_by_code(baddy[1:]) for sub_fleet in
                               simple_list(session['fleets'][baddies_fleet_name])
                               for baddy, count in sub_fleet.items()
                               for i in range(int(count))]
                else:
                    [(fleet_name, enemy_fleet)] = [(k, v) for k, v in session['fleets'].items() if
                                                   isinstance(v, dict) and v.get('name') == "FleetName"]
                    print("Survival AI fleet" if enemy_fleet["status"] == 4096 else "Invader AI fleet")
                    baddies = [lookup_item_by_code(baddy.split(',')[0])
                               for baddy in enemy_fleet["units"]]
                    g.friendly_fleet = battle_player_fleet_name()
                    friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                                  session['fleets'][g.friendly_fleet]]
            elif params['name'] == "FleetName":
                print("Invader target consumable")
                [(fleet_name, enemy_fleet)] = [(k, v) for k, v in session['fleets'].items() if isinstance(v, dict) and v.get('name') == "FleetName"]
                baddies = [lookup_item_by_code(baddy.split(',')[0])
                           for baddy in enemy_fleet["units"]]
                g.friendly_fleet = battle_player_fleet_name()
                friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                              session['fleets'][g.friendly_fleet]]
            elif fleet_or_name in session['fleets'] and isinstance(simple_list(session['fleets'][fleet_or_name])[0], str):
                print("Ally direct target")
                g.friendly_fleet = fleet_or_name
                friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                              session['fleets'][fleet_or_name]]
                if get_next_fleet_name(fleet_or_name) not in session['fleets']:
                    baddies = [lookup_item_by_code(baddy.split(',')[0]) for sub_fleet in
                               simple_list(session['fleets']['FleetName'])
                               for baddy in sub_fleet["units"]]
                else:
                    baddies = [lookup_item_by_code(baddy[1:]) for sub_fleet in
                               simple_list(session['fleets'][get_next_fleet_name(fleet_or_name)])
                               for baddy, count in sub_fleet.items()
                               for i in range(int(count))]
            elif fleet_or_name in session['fleets']:
                baddies = [lookup_item_by_code(baddy[1:]) for sub_fleet in simple_list(session['fleets'][fleet_or_name])
                           for baddy, count in sub_fleet.items()
                           for i in range(int(count))]
                g.friendly_fleet = get_previous_fleet_name(fleet_or_name)
                friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                              session['fleets'][g.friendly_fleet]]
            else:
                open_quests = [e["name"] for e in session["quests"] if e["complete"] == False]
                task = None
                friendlies = None
                for q in open_quests:
                    quest = lookup_quest(q)
                    tasks = get_tasks(quest)
                    matching_tasks = [t for t in tasks if t["_action"] == "fight" and t.get("_fleetname") == params['fleet']]
                    if matching_tasks:
                        task = matching_tasks[0]
                        g.friendly_fleet = get_friendly_by_ally_fleet(params['name'])
                        friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                                      session['fleets'][g.friendly_fleet]]
                        break

                if task is None:
                    raise StaleBattleReference(
                        f"No open quest fight-task matches fleet {params.get('fleet')!r}")

                enemy_fleet = lookup_item_by_code(task["_item"])
                baddies = [lookup_item_by_code(baddie_slot["-item"]) for baddie_slot in simple_list(enemy_fleet["baddie"])]
                if not friendlies:
                    friendlies = [lookup_item_by_code(friendly[1:]) for friendly, count in task["fleet"].items() for i in
                                  range(int(count))]
        elif params['target'].startswith('fleet'):
            if params['target'] not in session['fleets'] or params['fleet'] not in session['fleets']:
                raise StaleBattleReference(
                    f"Fleet {params.get('target')!r} or {params.get('fleet')!r} no longer in session")
            baddies = [lookup_item_by_code(baddy[1:]) for sub_fleet in simple_list(session['fleets'][params['target']])
                       for baddy, count in sub_fleet.items()
                       for i in range(int(count))]
            g.friendly_fleet = params['fleet']
            friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                          session['fleets'][params['fleet']]]
        elif params['target'] == "FleetName":
            print("Invader target")
            baddies = [lookup_item_by_code(baddy.split(',')[0]) for sub_fleet in
                       simple_list(session['fleets']['FleetName'])
                       for baddy in sub_fleet["units"]]
            g.friendly_fleet = params['fleet']
            friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                          session['fleets'][params['fleet']]]
        else:
            open_quests = [e["name"] for e in session["quests"] if e["complete"] == False]
            task = None
            friendlies = None
            for q in open_quests:
                quest = lookup_quest(q)
                tasks = get_tasks(quest)
                task = [t for t in tasks if t["_action"] == "fight" and t.get("_fleetname") == params['target']]
                if task:
                    task = task[0]
                    g.friendly_fleet = params['fleet']
                    friendlies = [lookup_item_by_code(friendly.split(',')[0]) for friendly in
                                  session['fleets'][params['fleet']]]
                    break

            if not task:
                quest = lookup_quest(params['target'])
                tasks = get_tasks(quest)
                [task] = [t for t in tasks if t["_action"] == "fight"]

            enemy_fleet = lookup_item_by_code(task["_item"])
            baddies = [lookup_item_by_code(baddie_slot["-item"]) for baddie_slot in simple_list(enemy_fleet["baddie"])]
            if not friendlies:
                friendlies = [lookup_item_by_code(friendly[1:]) for friendly, count in task["fleet"].items() for i in
                              range(int(count))]

        if not has_battle() or (session["battle"][0] is None and session["battle"][1] is None and session["battle"][2] is None):
            baddie_strengths = [get_unit_max_strength(baddie, False, params) for baddie in baddies]
            friendly_strengths = [get_unit_max_strength(friendly, True) for friendly in friendlies]
            active_consumables = []
            defenseshield_upgrade_activate(friendlies, active_consumables)
            session["battle"] = (friendly_strengths, baddie_strengths, active_consumables,
                                 BattleContext() if not has_battle() else session["battle"][3])
        else:
            (friendly_strengths, baddie_strengths, active_consumables, battle_context) = session["battle"]
            if baddie_strengths is None:  # survival mode
                baddie_strengths = [get_unit_max_strength(baddie, False, params) for baddie in baddies]
                active_consumables[:] = [(consumable, target, tries) for consumable, target, tries
                                         in active_consumables if target[0] == "ally"]
                session["battle"] = (friendly_strengths, baddie_strengths, active_consumables, battle_context)
        return friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables
    except Exception as ex:
        # requires python >=3.11
        # ex.add_note(f"Registered fleets: { repr(session.get('fleets')) }")
        # ex.add_note(f"Battle: { repr(session.get('battle')) }")
        # ex.add_note(f"Params: { repr(params) }")

        print(f"Registered fleets: { repr(session.get('fleets')) }")
        print(f"Battle: { repr(session.get('battle')) }")
        print(f"Params: { repr(params) }")
        raise

def get_previous_fleet_name(name):
    print("Using previous fleet as friendlies for ally consumables")
    return name[:5] + str(int(name[5:name.index('_')]) - 1) + name[name.index('_'):]


def get_next_fleet_name(name):
    print("Using next fleet as baddies for ally targeted consumables")
    return name[:5] + str(int(name[5:name.index('_')]) + 1) + name[name.index('_'):]


def battle_player_fleet_name():
    context = current_battle_context()
    if context is not None and context.player_fleet in session["fleets"]:
        return context.player_fleet
    return get_last_fleet_name()


def get_last_fleet_name():
    i = 0
    fleet_name = "fleet1_" + str(get_zid())
    while fleet_name in session["fleets"] or "fleet" + str(i+1) + "_" + str(get_zid()) in session["fleets"]:
        i += 1
        fleet_name = "fleet" + str(i) + "_" + str(get_zid())
    return "fleet" + str(i-1) + "_" + str(get_zid())


def get_friendly_by_ally_fleet(name):
    print("Using corresponding friendly fleet for ally consumable")
    return [fleet[5:] for fleet in session["fleets"] if fleet.startswith('ally_') and name in session["fleets"][fleet]][0]


def decode_unit_count_list(raw_units):
    return [baddy[1:] for sub_fleet in
            simple_list(raw_units)
            for baddy, count in sub_fleet.items()
            for i in range(int(count))]


def encode_unit_string(code, hp='', shield=''):
    return '%s,%s,%s,,' % (code, hp, shield)


def encode_unit_strings(codes):
    return [encode_unit_string(code) for code in codes]


def decode_unit_string(unit_string):
    return unit_string.split(',')[0]


def decode_unit_strings(unit_strings):
    return [decode_unit_string(unit_string) for unit_string in unit_strings]


def unit_roll(attacker_weak, defender_weak):
    if attacker_weak:
        return -2
    elif defender_weak:
        return 2
    else:
        return roll_random_between(0, 1)


def get_hit_value(type, defender_type):
    grade = get_combat_chain_grade(type, defender_type)

    [value] = [e for e in game_settings['settings']['combatHitValues']['value'] if e['-type'] == grade]

    return (float(value["-critical"]), float(value["-direct"]))


def get_combat_chain_grade(type, defender_type):
    # print("chain grade", type, defender_type)
    [chain] = [e for e in game_settings['settings']['combatChain']['chain'] if e['-type'] == type]
    if defender_type in chain.get('-great', '').split(','):
        grade = 'great'
    elif defender_type in chain.get('-poor', '').split(','):
        grade = 'poor'
    else:
        grade = 'good'
    return grade


def get_hit_chance(attacker, defender):
    return {
        'poor':0,
        'good':1,
        'great':2,
    }[get_combat_chain_grade(get_unit_type(attacker), get_unit_type(defender))]


def spawn_fleet(params):
    meta = {}

    # params['code']
    # params['fleet']

    quest = lookup_quest(params['code'])
    tasks = get_tasks(quest)

    [task] = [t for t in tasks if t["_action"] == "fight" and ("_fleetname" not in t or t["_fleetname"] == params["fleet"])]

    # meta["newPVE"] = {"status": 2, "pos": "58,60,0", "villain": "v18"}
    #  meta["newPVE"] = {"status": 2, "pos": "60,63,0", "villain": "v18", "quest": "Q6016"}
    print("q", repr(quest))

    location = task.get("_spawnLocation")
    if not location:
        print("Non PVE, fleet by fight button on quest screen")
        register_random_fleet(None)  # reserves fleet names
        # for i in range(10):
        #     x = random.randrange(10, 90)
        #     y = random.randrange(10, 90)
        #     occupied_objects = lookup_objects_save_by_position(session, x, y, 5)
        #     print(params['code'], "Attempt", i + 1, "placing fleet", params["fleet"], "at", x, y, "has", len(occupied_objects), "objects aroumd")
        #     location = str(x) + "," + str(y)
        #     if occupied_objects:
        #         break
    else:
        meta["newPVE"] = {"status": 2, "pos": location, "villain": task["_pveVillain"], "quest": params['code']}
    spawn_fleet = {"errorType": 0, "userId": 1, "metadata": meta,
                          "data": []}
    return spawn_fleet


def next_campaign_response(params):
    meta = {"newPVE": 0}

    # map_item = lookup_item_by_code(map["map"])
    #
    # if map["map"] not in session['campaign'] or not session['campaign'][map["map"]]:
    #     session['campaign'][map["map"]] = {"island": -1}
    #
    # session['campaign'][map["map"]]["island"] += 1
    #
    # island = session['campaign'][map["map"]]["island"]
    #

    map_name, island, map_item = get_current_island(params)

    if island is None:
        island = 0

    next_campaign_response = {"errorType": 0, "userId": 1, "metadata": meta,
                              "data": {"map": params["map"], "island": island}}

    if 'fleets' not in session:
        session["fleets"] = {}

    enemy_fleet = map_item["island"][island]['fleet']
    #TODO what if defeated?
    fleet_name = get_new_enemy_fleet_name()

    replaying = "index" in params and params["index"] > -1

    mastery = get_island_mastery(params["map"], island)
    if mastery > 0:
        enemy_fleet = get_mastery_units(enemy_fleet, mastery)

    session["fleets"][fleet_name] = enemy_fleet
    print(f"Enemy fleet { fleet_name }:", enemy_fleet)

    battle_context = BattleContext(map_name=params["map"], island=island, replaying=replaying, kind="campaign",
                                   enemy_fleet=fleet_name)

    #lookup_items_by_type_and_subtype("Buildable", "air")

    pause_current_battle()  # an unfinished battle keeps its own state instead of lending it to this one
    session["battle"] = (None, None, None, battle_context)

    return next_campaign_response


def get_mastery_units(enemy_fleet, mastery):

    # fleet can be complex!!
    # "fleet": [
    #     {
    #         "-U43": "2",
    #         "-PCK": "1"
    #     },
    #     {"-U43": "2"}
    # ],

    initial_units = [lookup_item_by_code(baddy[1:]) for sub_fleet in simple_list(enemy_fleet)
                     for baddy, count in sub_fleet.items()
                     for i in range(int(count))]

    new_units = []
    for unit in initial_units:
        proposed_units = [e for i in range(int(unit["unit"].get("-tier", "1")) + min(mastery, 2), 0, -1) for e in
                  lookup_items_by_type_and_subtype("Buildable", unit["-subtype"]) if
                  "unit" in e and "villain" not in e["unit"]["-type"] and "mega" not in e["unit"][
                      "-type"] and int(e["unit"].get("-tier", "1")) == i and unit["-unitClass"] == e[
                      "-unitClass"]]
        proposed_units.sort(key=lambda x: (-int(x["unit"].get("-tier", "1")), x['-code']))
        new_units.append(proposed_units[0])

    return recompress_unit_fleet(new_units)
    #for each unit
    #lookup_items_by_type_and_subtype("Buildable", "air")  <<subtype
    # tier = unit iter + mastery level, BUT fallback to lower tier if no unit
    # some units have no tier = tier 1
    # match unit class (e.g,airsupport)
    # can't be villain


def increment_mastery():
    campaign = session['user_object']['userInfo']['world']['campaign']
    if not has_battle_context():
        return
    battle_context = session["battle"][3]

    if battle_context.map_name not in campaign["mastery"]:
        campaign["mastery"][battle_context.map_name] = 0

    if campaign["mastery"][battle_context.map_name] >> battle_context.island * 2 & 0b11 != 0b11:
        campaign["mastery"][battle_context.map_name] += (1 << battle_context.island * 2)


def get_island_mastery_from_battle():
    if not has_battle_context() or not session["battle"][3].replaying:
        return 0

    battle_context = session["battle"][3]
    return get_island_mastery(battle_context.map_name, battle_context.island)


def get_island_mastery(map_name, island):
    island_mastery = session['user_object']['userInfo']['world']['campaign']["mastery"].get(map_name, 0)

    return island_mastery >> island * 2 & 0b11

    #return island_mastery[island] if island < len(island_mastery) else 0


def get_min_island_mastery_from_battle():
    if not has_battle_context() or not session["battle"][3].replaying:
        return 0

    battle_context = session["battle"][3]
    return get_min_island_mastery(battle_context.map_name)


def get_min_island_mastery(map_name):
    return min(get_island_mastery(map_name, i) for i in range(len(lookup_item_by_code(map_name).get('island',[]))))


def get_mastery_scalar():
    mastery = get_island_mastery_from_battle()
    #return 0.5 ** mastery if mastery < 3 else 0
    return 1 + 0.5 * (mastery - 1) if mastery > 0 else 1 #with mastery experiment campaignMasteryScalars


def recompress_unit_fleet(units):
    unit_codes = [e["-code"] for e in units]
    prev_unit = None
    fleet = [{}]
    for e in unit_codes:
        if "-" + e in fleet[len(fleet)-1] and e != prev_unit:
            fleet.append({})
        fleet[len(fleet) - 1]["-" + e] = str(int(fleet[len(fleet) - 1].get("-" + e, '0')) + 1)
        prev_unit = e
    return fleet if len(fleet) > 1 else fleet[0] if len(fleet[0]) > 0 else ''


def get_reward_multiplier():
    if not has_battle_context() or not session["battle"][3].replaying:
        return 1

    combat_replay_reward_span = 10 #combatReplayRewardSpan

    battle_context = session["battle"][3]

    lead_map = get_lead_map()
    lead_map_item = lookup_item_by_code(lead_map)
    _, lead_island_id = get_active_island_by_map(lead_map)

    current_map_item = lookup_item_by_code(battle_context.map_name)

    if lead_map != battle_context.map_name or lead_island_id != battle_context.island:
        #overleveled distance till current island
        factor = combat_replay_reward_span - min(int(lead_map_item["island"][lead_island_id]["-globalIslandIndex"]) -
            int(current_map_item["island"][battle_context.island]["-globalIslandIndex"]), combat_replay_reward_span)
        return factor * (1/combat_replay_reward_span) if factor > 0 else 0.01
    else:
        return 1

def get_lead_map():
    initial_map = "C001"

    campaign = session['user_object']['userInfo']['world']['campaign']
    lead_map = initial_map

    while True:
        map_item = lookup_item_by_code(lead_map)
        _, island = get_active_island_by_map(lead_map) if lead_map in campaign['active'].keys() else (None, 0)
        if island < len(map_item.get("island", [])):
            return lead_map
        if "-unlocks" not in map_item:
            return initial_map
        lead_map = map_item["-unlocks"]


def register_fleetname_fleet(enemy_fleet):
    session["fleets"]["FleetName"] = enemy_fleet
    print("FleetName Enemy fleet:", enemy_fleet)


def register_random_fleet(fleet):
    if 'fleets' not in session:
        session["fleets"] = {}

    enemy_fleet = fleet
    fleet_name = get_new_enemy_fleet_name()

    session["fleets"][fleet_name] = enemy_fleet
    print("Random Enemy fleet:", enemy_fleet)


def get_new_enemy_fleet_name():
    i = 1
    fleet_name = "fleet1_" + str(get_zid())
    while fleet_name in session["fleets"]:
        i += 2
        fleet_name = "fleet" + str(i) + "_" + str(get_zid())
    return fleet_name


# new TAssignConsumable("AI",null,0,0,null) 2nd ability
#getRandomConsumableForMercenary=merc getRandomConsumableForPlayer=ally steele?
# getRandomConsumableForLevel(param1:int, param2:String, param3:String, param4:String) : ConsumableItem
#new TAssignConsumable(param2,MERC_CONSUMABLE_ITEM_CODE,_loc5_,param1,param3),true)  A0A
def assign_consumable_response(params):
    activate_battle_for(params)
    friendlies, friendly_strengths, baddies, baddie_strengths, active_consumables = init_battle(params)
    strengths_before = list(friendly_strengths)
    meta = {"newPVE": 0}
    targeted = False
    enemy_turn = False
    casting_ai = False

    consumables = lookup_items_by_type_and_subtype("consumable", "consumable")
    if params["code"] == "A0A":   # Ally / merc
        player_fleet = g.get("friendly_fleet")  # params['fleet'] is the fleet the power-up targets
        if player_fleet and params.get('name'):  # a page load must not give the ally's power-up back
            used_allies = session.setdefault("fleet_info", {}).setdefault(player_fleet, {}).setdefault("used_allies", [])
            if params['name'] not in used_allies:
                used_allies.append(params['name'])
        damaged = any([strength < get_unit_max_strength(unit, True) for unit, strength in zip(friendlies, friendly_strengths)])
        if params.get('name') == "-1":
            level = session["user_object"]["userInfo"]["player"]["level"] + 5  #steele = player level + 5
        else:
            level = 6
            if params.get('name', '0')[0].isalpha():
                merc = lookup_item_by_code(params["name"])
                level = int(merc["level"])
            else:
                for neighbor in session['user_object']["neighbors"]:
                    if neighbor["uid"] == int(params.get('name', '0')):
                        level = neighbor["level"]
        valid_consumables = [c for c in consumables if "-secondary" not in c and \
                             int(c.get("requiredLevel", "0")) <= level and \
                             (damaged or c["consumable"].get("-target") == 'enemy' or c["consumable"].get("-target") == 'enemy' or int(c["consumable"].get("-di","0")) >= 0) and \
                             'requiredDate' not in c and \
                             c["consumable"].get("-allypower", "true") != "false"]

        if session['user_object']["userInfo"]["player"]["tutorialProgress"] == 'tut_step_krunsch1AllyUsed':
            print("During tut_step_krunsch1AllyUsed: fixed N04 Air Strike")
            # only one occurrence of fixed allyConsumable uses an N04
            valid_consumables = [lookup_item_by_code("N04")]

        selected_random_consumable_roll = roll_random_between(0, len(valid_consumables) - 1)

        selected_random_consumable = js_round(selected_random_consumable_roll) # required roll fixed allyconsumable in tutorialstep
        selected_consumable = valid_consumables[selected_random_consumable]
        handle_quest_progress(meta, progress_useAOA_consumable(selected_consumable))
    elif params.get("name") == "AI":
        secondaries = [get_unit_secondary(b) for b, i in zip(baddies, range(len(baddies))) if get_unit_secondary(b) is not None and not is_stunned(("enemy", i), active_consumables)]
        if len(secondaries) > 1:
            print("WARN: more that one secondary", repr(secondaries))
        if not secondaries:
            print("ERROR: no secondary", repr(secondaries))
            raise Exception("ERROR: no secondary", repr(secondaries))

        selected_consumable = lookup_item_by_code(secondaries[0])
        enemy_turn = True

        cast_chance = roll_random_float()
        cast_percent = float(selected_consumable["consumable"]["-castpercent"])

        print(("Not c" if cast_chance >= cast_percent else "C") + "asting secondary power", cast_chance, ">=", cast_percent)
        selected_consumable = None #second targeted call will be made

        casting_ai = cast_chance < cast_percent

        #selected_consumable = None
    else:
        selected_consumable = lookup_item_by_code(params["code"])
        targeted = True
        enemy_turn = is_affected_by_consumable(("AI", None), {"consumable":{}}, active_consumables)
        handle_quest_progress(meta, progress_useGeneral_consumable(selected_consumable,enemy_turn))



    # TODO: AI secondary abily Z-units
    if selected_consumable is not None:
        ally_target = None
        if params["code"] == "A0A":
            # The client picks the random target of an ally/merc power-up before the power-up does any damage, also
            # for powers that hit every unit (BattleAllyConsumable.createEffect). Rolling it later, or not at all
            # when the power-up killed every unit, leaves the server's random seeds one roll behind the client's,
            # and the next battle goes out of sync ("TResolveBattle: unit strength out of sync").
            targets_enemy = selected_consumable["consumable"].get("-target") == 'enemy'
            heals = not targets_enemy and float(selected_consumable["consumable"].get("-di", "0")) < 0
            if targets_enemy:
                ally_target = get_random_live_unit_index(baddie_strengths, baddies, False, False, params)
            else:
                ally_target = get_random_live_unit_index(friendly_strengths, friendlies, True, heals, params)

        if selected_consumable["consumable"].get("-type") != "all":
            if (selected_consumable["consumable"].get("-target") == 'enemy') ^ enemy_turn:
                live_baddies_index = get_alive_unit_index(baddie_strengths)
                if targeted:
                    targeted_baddie = int(params["id"])
                elif ally_target is not None:
                    targeted_baddie = ally_target
                #TODO enemy support heals, accuracy,...
                else:
                    targeted_baddie = live_baddies_index[js_round(roll_random_between(0, len(live_baddies_index) - 1))] if len(live_baddies_index) > 1 else live_baddies_index[0]
                apply_consumable_direct_impact(meta, selected_consumable, targeted_baddie, baddies, baddie_strengths, params, False, active_consumables)
                    # session["battle"] = None`
                # handle_win(baddie_strengths, meta, {})  #TODO next map?
                # handle_loss()

                target = ('enemy', targeted_baddie)
            else:
                live_friendly_index = get_alive_unit_index(friendly_strengths)
                if targeted:
                    targeted_friendly = int(params["id"])
                elif enemy_turn:
                    targeted_friendly = next(
                        i for s, i in zip(friendly_strengths, range(len(friendly_strengths))) if
                        s > 0 and not is_affected_by_consumable(("ally", i), selected_consumable, active_consumables))
                elif ally_target is not None:
                    targeted_friendly = ally_target
                else:
                    targeted_friendly = live_friendly_index[
                        js_round(roll_random_between(0, len(live_friendly_index) - 1))] if len(
                        live_friendly_index) > 1 else live_friendly_index[0]
                apply_consumable_direct_impact(meta, selected_consumable, targeted_friendly, friendlies, friendly_strengths,
                                               params, True, active_consumables)
                target = ('ally', targeted_friendly)
        else:

            # TODO: more consumables




            print("Consumable", selected_consumable["-code"], selected_consumable["consumable"].get("-diweapon", ""), "affects all")

            if (selected_consumable["consumable"].get("-target") == 'enemy') ^ enemy_turn:
                for i in range(len(baddies)):
                    apply_consumable_direct_impact(meta, selected_consumable, i, baddies, baddie_strengths, params, False, active_consumables)
                target = ('enemy', None)
            else:
                print("target allies")
                for i in range(len(friendlies)):
                    apply_consumable_direct_impact(meta, selected_consumable, i, friendlies, friendly_strengths, params, True, active_consumables)
                target = ('ally', None)

            # for i in range(len(baddie_strengths)):
                # baddie_strengths[i] -= 15
                # print("Baddie", i, "strength", baddie_strengths[i])
                # if baddie_strengths[i] <= 0:
                #     baddie_strengths[i] = 0
                #     print("Baddie", i, "down by consumable")


        if int(selected_consumable["consumable"].get("-duration", "0")) > 0:
            active_consumables.append((selected_consumable, target, int(selected_consumable["consumable"].get("-duration", "0"))))

        if selected_consumable["-name"] == "consumable75":
            print(selected_consumable)
            defenseshield_activate(friendlies, active_consumables, selected_consumable)

        if targeted and enemy_turn:
            print("Consumable use ends enemy turn")
            process_consumable_end_turn(active_consumables, baddie_strengths, friendly_strengths, False)
        elif not enemy_turn:
            process_consumable_end_turn(active_consumables, baddie_strengths, friendly_strengths, True)

        remove_killed_player_units(strengths_before, friendly_strengths)
        handle_win(baddie_strengths, meta, params, friendlies, friendly_strengths)
        handle_loss(friendly_strengths)

        report_battle_log(friendly_strengths, baddie_strengths, not enemy_turn, None, None,
                          active_consumables)

        if targeted and enemy_turn:
            consume_consumables(active_consumables)
    if casting_ai:
        active_consumables.append(({"consumable": {}}, ("AI", None), -1))

    assign_consumable_response = {"errorType": 0, "userId": 1, "metadata": meta,
                          "data": []}
    return assign_consumable_response


COMBAT_DAMAGE_VARIANT = 2  # experiment "empire_combat_damage": +5 base damage per tier of difference, minimum base 10


def get_unit_tier(unit):
    return int(unit.get("unit", {}).get("-tier", "1"))  # UnitItem.tier


def get_combat_damage_value(name, default):
    """GameSettingsInit.getCombatDamageValue: settings combatDamage hold one value per variant of the
    "empire_combat_damage" experiment, the variant the client got in its experiments."""
    values = game_settings['settings'].get('combatDamage', {}).get('-' + name)
    variant = session['user_object'].get("experiments", {}).get("empire_combat_damage", 0)
    if not values:
        return default
    values = values.split(',')
    return float(values[variant]) if 0 <= variant < len(values) else default


def get_combat_damage_base(attacker, defender):
    """BattleAI.GetDamageBase: higher-tier attackers hit harder, lower-tier ones softer."""
    damage_base = get_combat_damage_value("combatDamageBase", 25)
    tier_difference = get_unit_tier(attacker) - get_unit_tier(defender)
    if tier_difference != 0:
        damage_base += tier_difference * get_combat_damage_value("combatDamageTierIncrement", 0)
        damage_base = max(get_combat_damage_value("combatDamageBaseMin", 25), damage_base)
    return damage_base


def get_alive_unit_index(strengths):
    return [i for s, i in zip(strengths, range(len(strengths))) if s > 0]


def js_round(number):
    """The client's Math.round: halves go up. Python's round() sends halves to the even number (round(0.5) == 0), so
    a roll like 0.125 * 4 picked a different unit than the client did ("TResolveBattle: unit IDs out of sync")."""
    return math.floor(number + 0.5)


def get_random_live_unit_index(strengths, units, ally, prefer_damaged, params):
    """Same pick and same rolls as the client's Fleet.getRandomLiveUnitIndexFromFleet: heals go to a damaged unit
    if there is one, and there's only a roll when there is more than one candidate."""
    candidates = get_alive_unit_index(strengths)
    if prefer_damaged:
        damaged = [i for i in candidates if strengths[i] < get_unit_max_strength(units[i], ally, params)]
        if damaged:
            candidates = damaged
    if not candidates:
        return 0
    if len(candidates) == 1:
        return candidates[0]
    return candidates[js_round(roll_random_between(0, len(candidates) - 1))]


def apply_consumable_direct_impact(meta, selected_consumable, targeted_unit, units, units_strengths, params, ally, active_consumables):
    unit_current_strength = units_strengths[targeted_unit]
    direct_impact = int(selected_consumable["consumable"].get("-di", 0))
    damage = direct_impact
    against = simple_list(selected_consumable["consumable"].get("against", ''))
    live_index = get_alive_unit_index(units_strengths)
    # TODO: also units have against mod damage: Man_O_War_Battleship, Spec_Ops_Man_O_War_Battleship, LE_Elite_ManOWar_Battleship,
    # pirateship04(npc), pirateship03(npc), pirateinfantry02 PU2(npc), pirateInfantry02 PU4(npc), pirateAntiAir02(npc), pirateAntiAir03(npc),
    # pirateBalloon01(npc), pirateFighter01, pirateBomber01, pirateFighter02, pirateBomber02, pirateFighter03,pirateBomber03, pirateFighter05, pirateBomber05,
    # pirateUBoat03, pirateCaptainKrunsch and many more
    for a in against:
        if a['-type'] in (get_unit_type(units[targeted_unit]), get_unit_terrain(units[targeted_unit])):
            damage *= float(a['-mod'])
    if damage > 0 and is_shielded(("ally" if ally else "enemy",targeted_unit), active_consumables) == True:
        consume_shield(("ally" if ally else "enemy",targeted_unit), active_consumables)

    elif units_strengths[targeted_unit] > 0: #can't damage/heal dead units

        if selected_consumable["consumable"].get("-type") == "all" and selected_consumable["-subtype"] == "secondary":
            if "-percent" in selected_consumable["consumable"]:
                if roll_random_float() > int(selected_consumable["consumable"]["-percent"])/100:
                   damage =0

        units_strengths[targeted_unit] -= damage
        if not ally and 1 >= units_strengths[targeted_unit] > 0:
            units_strengths[targeted_unit] = 0
            print("Enemy inced to prevent 1 strength")
        if units_strengths[targeted_unit] <= 0:
            units_strengths[targeted_unit] = 0  # dead
            print("Enemy unit" if not ally else "Friendly unit", targeted_unit, "down")
            if ally:
                handle_quest_progress(meta, progress_battle_damage_count("battleKill", 1, {},
                                                                         units[targeted_unit]))
                doBattleRewards("kill", unit_current_strength, unit_current_strength, 0)

        if units_strengths[targeted_unit] > get_unit_max_strength(units[targeted_unit], ally, params):
            print("Limiting heal to max strength")
            units_strengths[targeted_unit] = get_unit_max_strength(units[targeted_unit], ally, params)
        print("Consumable", selected_consumable["-code"], selected_consumable["consumable"].get("-diweapon", ""), "used to " + ("friendly" if ally else "baddie:"), targeted_unit, "di", direct_impact, "damage", damage)
    else:
        print("Consumable", selected_consumable["-code"], selected_consumable["consumable"].get("-diweapon", ""), "not used to dead " + ("friendly" if ally else "baddie:"), targeted_unit, "di", direct_impact, "damage", damage)

    if "-chipFactor" in selected_consumable["consumable"]:
        # dead units are removed from battle side so units adjacent to the dead unit are now counted as adjacent to
        # each other for collateral damage
        for i in range(len(live_index)):
            collateral_unit_current_strength = units_strengths[live_index[i]]
            colateral_damage = math.ceil(get_adjacent_factor(live_index.index(targeted_unit), i, len(live_index)) *
                                         int(selected_consumable["consumable"]["-chipFactor"]) *
                                         int(selected_consumable["consumable"].get("-di", 0)) / 100)
            for a in against:
                if a['-type'] in (get_unit_type(units[live_index[i]]), get_unit_terrain(units[live_index[i]])):
                    colateral_damage *= float(a['-mod'])
            units_strengths[live_index[i]] -= colateral_damage
            if not ally and 1 >= units_strengths[live_index[i]] > 0:
                units_strengths[live_index[i]] = 0
                print("Enemy inced to prevent 1 strength")
            print("Enemy unit" if not ally else "Friendly unit suffered", collateral_unit_current_strength - units_strengths[live_index[i]], "collateral damage")
            if units_strengths[live_index[i]] <= 0:
                units_strengths[live_index[i]] = 0  # dead
                print("Enemy unit" if not ally else "Friendly unit", live_index[i], "down by collateral damage")
                if ally:
                    handle_quest_progress(meta, progress_battle_damage_count("battleKill", 1, {},
                                                                             units[live_index[i]]))
                    doBattleRewards("kill", collateral_unit_current_strength, collateral_unit_current_strength, 0)


def get_adjacent_factor(unit_1, unit_2, count):
    print(type(unit_1))
    print(type(unit_2))
    if unit_1 == unit_2 or count == 1:
        return 0
    elif count == 2:
        return 4
    elif count == 3:
        return [[0,4,3],[4,0,3],[3,4,0]][unit_1][unit_2]
    elif count == 4:
        return [[0,4,0,0],[4,0,3,0],[0,4,0,3],[0,0,4,0]][unit_1][unit_2]
    elif count == 5:
        return [[0,4,3,0,0],[4,0,3,2,0],[4,3,0,2,1],[0,4,3,0,2],[0,0,4,3,0]][unit_1][unit_2]


def consumable_target_matches(consumable_target, target):
    # consumable_target/target are (side, index) pairs, index None meaning "all".
    # active_consumables round-trips through the Flask session via msgpack, which has
    # no tuple type -- tuples silently become lists across a session save/reload, so a
    # plain `consumable_target == target` tuple-identity check can spuriously fail for
    # data that survived a request boundary. Compare elements instead.
    return consumable_target[0] == target[0] and (consumable_target[1] == target[1] or consumable_target[1] is None)


def is_stunned(target, active_consumables):
    for consumable, consumable_target, tries in active_consumables:
        if consumable_target_matches(consumable_target, target) and consumable["consumable"].get("-disable") == "stun":
            return True
    return False

def is_affected_by_consumable(target, used_consumable, active_consumables):
    for consumable, consumable_target, tries in active_consumables:
        if consumable_target_matches(consumable_target, target) and consumable == used_consumable:
            return True
    return False

def get_consumable_damage(target, active_consumables):
    return get_consumable_int(target, active_consumables, "-damage")


def get_consumable_shield(target, active_consumables):
    return get_consumable_int(target, active_consumables, "-shield")


def get_consumable_accuracy(target, active_consumables):
    return get_consumable_int(target, active_consumables, "-attack")


def get_consumable_evasion(target, active_consumables):
    return get_consumable_int(target, active_consumables, "-defend")


def get_consumable_int(target, active_consumables, field):
    damage = 0
    for consumable, consumable_target, tries in active_consumables:
        if consumable_target_matches(consumable_target, target):
            damage += int(consumable["consumable"].get(field, "0"))
    return damage


# state_UseSecondaryAbility  item has secondaryAbility => consumable TAssignConsumable

# TODO ai rolls FindBestDefendingUnit  required roll
# FindBestDefendingUnitAgainstAttackers  optional roll
# all alive attackers select defender with best value and select attacker for that value if more attackers with same value (and not m_shouldFocusFire) then conditionally roll between len of those attackers
# when m_shouldFocusFire(and a defender was found) then it's found and returns
# FindBestDefendingUnitAgainstBestAttacker
# best valued alive defender: required roll
# FindBestDefendingUnit required roll combatAISwitchPercent 0.2
# consumables used?
def ai_best_attack(player_units, player_units_strengths, baddies, baddies_strengths, active_consumables):
    first_random = roll_random_float()

    players_tuple = zip(player_units, player_units_strengths, range(len(player_units)))
    best_units = [ai_best_unit(baddies, baddies_strengths, player_unit, first_random, active_consumables, "enemy") + (i,) for player_unit, strength, i in players_tuple if strength > 0]
    max_grade = max([grade for baddie_index, grade, player_index in best_units])
    best_pairings = [(baddie_index, grade, player_index) for baddie_index, grade, player_index in best_units if grade == max_grade and grade >= 0]
    if best_pairings:
        best_pairing = best_pairings[js_round(roll_random_between(0, len(best_pairings) - 1)) if len(best_pairings) > 1 else 0]  #optional roll
        best_pairing = (best_pairings[0][0],) + best_pairing[1:]  # bugged pairings
        print("best AI pairing method 1 (baddie, grade, friendly)", repr(best_pairing))
    else:
        best_pairing = None, 0, None

    baddies_tuple = zip(baddies, baddies_strengths, range(len(baddies)))
    best_units_2 = [ai_best_unit(player_units, player_units_strengths,  baddie, first_random, active_consumables, "ally") + (i,) for baddie, strength, i in baddies_tuple if strength > 0]
    max_grade_2 = max([grade for player_index, grade, baddie_index  in best_units_2])
    best_players = [player_index for player_index, grade, baddie_index in best_units_2 if grade == max_grade_2]
    if best_players:
        best_player = best_players[0]
        second_random = roll_random_float()
        best_pairing_2 = ai_best_unit(baddies, baddies_strengths, player_units[best_player], second_random, active_consumables, "enemy") + (best_player,)
        print("best AI pairing method 2 (baddie, grade, friendly)", repr(best_pairing_2))
    else:
        best_pairing_2 = None, 0, None

    #the poorer the better? if all units are poor against the best defender then select that one?
    ratio = best_pairing_2[1]/ max_grade if max_grade > 0 else 0
    third_random = roll_random_float()
    opposite_day =  third_random < 0.2
    if (ratio < 0.5) ^ opposite_day:  # basically only if either method 1 or 2 is poor
        print("Using basic method 1", "opposite day", opposite_day)
        used_pairing = best_pairing
    else:
        print("Using method 2", "opposite day", opposite_day)
        used_pairing = best_pairing_2

    return used_pairing


def ai_best_unit(first_units, first_units_strengths, second_unit, random, active_consumables, target_group):
    first_units_tuple = list(zip(first_units, first_units_strengths, range(len(first_units))))
    best_grade = max([get_hit_chance(first_unit, second_unit) for first_unit, strength, i in first_units_tuple if strength > 0 and not is_stunned((target_group, i), active_consumables)] + [-1])
    best_units = [i for first_unit, strength, i in first_units_tuple if strength > 0 and not is_stunned((target_group, i), active_consumables) and get_hit_chance(first_unit, second_unit) == best_grade]
    # print("AI best unit" ,repr((first_units, first_units_strengths, second_unit, random)),best_grade, repr(best_units))
    if best_units:
        random_roll = js_round(random * (len(best_units) - 1))
        print(best_units[random_roll])
        return best_units[random_roll], best_grade
    else:
        return None, -1


def get_unit_type(unit):
    return unit["unit"].get("-type", ",").split(',')[0]


def get_unit_terrain(unit):
    return unit["unit"].get("-type", ",").split(',')[1]


def get_unit_secondary(unit):
    return unit["unit"].get("-secondary")


def get_unit_max_strength(unit, ally, params=None):
    strength = int(unit["unit"].get("-strength", "0"))
    _, island, map_item = get_current_island(params)
    if has_battle_context() and session["battle"][3].replaying:
        island = session["battle"][3].island
    if not ally and island != None and "strength" in map_item["island"][island]:
        strengths = simple_list(map_item["island"][island]["strength"])
        strength = apply_map_mod_strength(unit, strength, strengths)
        # print("Mod strenghts",repr(strengths))
    elif ally:
        strength = handle_strength_upgrades(strength, unit)
    return strength


# def get_current_island(params):
#     if params and 'map' in params and params['map'] and params['map'][0] == 'C':
#         if 'campaign' in session and params['map'] in session['campaign']:
#             map_item = lookup_item_by_code(params["map"])
#             return session['campaign'][params['map']]["island"], map_item
#     return None, None

def get_current_island(params):
    # Campaign 01
    if params and 'map' in params and params['map'] and params['map'][0] == 'C':
        map_item = lookup_item_by_code(params["map"])
        return get_active_island_by_map(params['map'], params.get('index')) + (map_item,)
    # Campaign 02
    if params and 'map' in params and params['map'] and params['map'][0] == 'D':
        map_item = lookup_item_by_code(params["map"])
        return get_active_island_by_map(params['map'], params.get('index')) + (map_item,)
    return None, None, None


def get_active_island_by_map(map_name, index=-1):
    campaign = session['user_object']['userInfo']['world']['campaign']
    if map_name not in campaign['active'].keys():
        campaign['active'][map_name] = {"status": 0, "fleets": []}

    status = campaign['active'][map_name]["status"]
    island_id = (status & 4293918720) >> 20
    return map_name, island_id if index is None or index < 0 else index

def set_active_island_by_map(map_name, island_id):
    campaign = session['user_object']['userInfo']['world']['campaign']
    if map_name not in campaign['active'].keys():
        campaign['active'][map_name] = {"status": island_id << 20, "fleets": []}
    else:
        status = campaign['active'][map_name]["status"]
        status = (status & 1048575) | (island_id << 20)
        campaign['active'][map_name]["status"] = status


#
# def get_current_island_from_session():
#     campaign = session['user_object']['userInfo']['world']['campaign']
#     if 'current' in campaign:
#         return get_active_island_by_map()
#     return None, None


def apply_map_mod_strength(unit, strength, strengths):
    for e in strengths:
        if e["-code"] == unit["-code"]:
            strength *= float(e["-mult"])
            print("Mod strength", e["-code"], unit["-name"], "has strength", strength, "instead of", int(unit["unit"].get("-strength", "0")))
    return strength


def get_unit_weak(unit):
    return int(unit["unit"].get("-weak", "0"))

# unused?
# def getAbsolute(baddie_strength):
#     base_damage = 25  # TODO tier difference & increments
#
#     # if player_turn:
#     damage = base_damage * (3 * friendly_max_strength + baddie_strength) / (
#                 3 * baddie_strength + friendly_max_strength)
#     damage = damage / 100 * baddie_max_strength
#     # else:
#     #     damage = base_damage * (3 * baddie_max_strength + friendly_strength) / (
#     #                 3 * friendly_strength + baddie_max_strength)
#     #     damage = damage / 100 * friendly_max_strength
#
#     damage = math.floor(damage * 10 ** 3) / 10 ** 3



#TODO: fix kill has more coins?
def doBattleRewards(hit_type, max_strength, damage, friendly_max_strength):
    #mod strength?
    coin_amount = math.ceil(max_strength * damage * 0.01)  # * unit mult * ammo experiment
    rare_amount = math.ceil(max_strength * damage * 0.0001)  # * unit mult * ammo experiment
    rare_count = 0
    xp = 1
    energy = 0
    # TODO: energyRewardModVariant
    # TODO combat losses

    rare_type = int(friendly_max_strength % 5)

    if hit_type == "glancinghit":
        coin_amount = 0
    elif hit_type == "criticalkill":
        coin_amount *= 3
        rare_count = 3
        xp = 3
        energy = 1 if roll_reward_random_float() <= 0.8 else 0
        energy += 1 if roll_reward_random_float() <= 0.2 else 0

    elif hit_type == "criticalhit":
        rare_count = 1
        energy = 1 if roll_reward_random_float() <= 0.25 else 0

    rare_amount *= rare_count

    mastery_scalar = get_mastery_scalar()
    coin_amount *= mastery_scalar
    xp *= mastery_scalar
    rare_amount *= mastery_scalar
    #oil ?

    if mastery_scalar != 1:
        energy = 0

    world = session['user_object']["userInfo"]["world"]
    resources = world['resources']
    resources['coins'] += coin_amount

    player = session['user_object']["userInfo"]["player"]
    player['xp'] += xp

    print("Combat rewards", hit_type ,  "coins:", coin_amount, "(" + str(resources['coins']) + ")")
    if rare_amount:
        resource_order = world['resourceOrder']
        resources[resource_order[rare_type]] += rare_amount
        print("Combat rewards", hit_type ,  "rare" + str(rare_type) + ":", rare_amount, "(" + str(resources[resource_order[rare_type]]) + ")")
        #Todo quest added

    print("Combat rewards", hit_type ,  "xp:", xp, "(" + str(player['xp']) + ")")

    if energy:
        player['energy'] += energy
        resources['energy'] += energy # needed?
        print("Combat rewards", hit_type ,  "energy:", energy, "(" + str(player['energy']) + ")")


def defenseshield_activate(friendlies, active_consumables, selected_consumable):
    for i in range(len(friendlies)):
        active_consumables.append((selected_consumable, ('ally',i), 9999999))
        print('ally: ' , i)


def defenseshield_upgrade_activate(friendlies, active_consumables):
    for i in range(len(friendlies)):
        if handle_shield_upgrades(friendlies, i):
            selected_consumable = lookup_item_by_code('N75')
            active_consumables.append((selected_consumable, ('ally',i), 9999999))
            print('ally shielded: ' , i)



def consume_shield(hit_target, active_consumables):
    active_consumables[:] = [(consumable, target, tries) for consumable, target, tries
                             in active_consumables if consumable.get("consumable",{}).get("-givesAbility") != "shield" or not consumable_target_matches(target, hit_target)]



def is_shielded(target, active_consumables):
    for consumable, consumable_target, tries in active_consumables:
        if consumable_target_matches(consumable_target, target) and consumable.get("consumable",{}).get("-givesAbility") == "shield":
            return True
    return False


def format_player_fleet(code):
    return code + ",,,,"


def has_battle_context():
    return has_battle() and len(session["battle"]) > 3 and session["battle"][3] is not None \
           and isinstance(session["battle"][3], BattleContext)


def has_battle():
    return "battle" in session and session["battle"] is not None


class BattleContext(msgspec.Struct, tag=True):
    map_name: str | None = None
    island: int | None = None
    replaying: bool = False
    kind: str | None = None  # "campaign" or "survival": battles that can be paused and resumed
    player_fleet: str | None = None
    enemy_fleet: str | None = None

    def __str__(self):
        return f"BattleContext(map_name={self.map_name}, island={self.island}, replaying={self.replaying}, " \
               f"kind={self.kind}, player_fleet={self.player_fleet}, enemy_fleet={self.enemy_fleet})"

    __repr__ = __str__


# Pausing and resuming campaign and survival battles.
# The client pauses with only a genericString "ExitBattle" and resumes from its own fleets without telling the server, and a
# page load wipes session["battle"] and session["fleets"] (user_response). So an unfinished campaign/survival battle is
# stashed in session["paused_battles"] (keyed by its player fleet), its units stay held (greyed out on the island, taken out
# of the inventory) in session["fleet_holds"] until the battle ends, a page load hands its fleets back to the client, and
# the stash is swapped back in when a battle request names one of its fleets.

MAP_IN_PROGRESS = 1 << 0  # StrategicMap flags, low byte of campaign.active[map].status
MAP_IN_REPLAY = 1 << 1
MAP_PAUSED = 1 << 2
MAP_ISLAND_BITS = 0xFFF00000
FLEET_STATUS_CAMPAIGN = 1 << 1  # Fleet.as status bits
FLEET_STATUS_DEPLOYED = 1 << 3
FLEET_STATUS_IN_COMBAT = 1 << 5
FLEET_STATUS_IS_ATTACKING = 1 << 6
FLEET_STATUS_SURVIVAL_PLAYER = 1 << 11
FLEET_UNIT_IN_WORLD = 0  # Fleet.as unit sources ("store")
FLEET_UNIT_IN_INVENTORY = 1
FLEET_UNIT_IN_DEPOT = 2  # stays in the depot's "items" during the battle, like in the client
WORLD_UNIT_IN_FLEET = 1  # world object data.unit (WorldUnitManager.UNIT_IN_FLEET): greyed out on the island
PAUSED_FLEET_NUMBER = 9000  # a page load restarts the client's fleet numbering at 0, paused fleets move out of its way
SURVIVAL_SET = "set3"


def current_battle_context():
    return session["battle"][3] if has_battle_context() else None


def fleet_number(name):
    try:
        return int(name[5:name.index('_')]) if name and name.startswith("fleet") else None
    except ValueError:
        return None


def is_mega_controller(code):
    item = lookup_item_by_code(code)
    return item is not None and "controller" in item.get("unit", {}).get("-type", "").split(',')


def campaign_enemy_codes(enemy_fleet):
    return [baddy[1:] for sub_fleet in simple_list(enemy_fleet) for baddy, count in sub_fleet.items()
            for i in range(int(count))] if enemy_fleet else []


def alive_unit_indexes(codes, strengths):
    """Units the client still has in its fleet: dead units leave the fleet (mega unit controllers stay). Units keep their
    id, so the server's lists keep their order and dead units stay in them at strength 0."""
    if strengths is None:
        return list(range(len(codes)))
    return [i for i, code in enumerate(codes) if i < len(strengths) and (strengths[i] > 0 or is_mega_controller(code))]


def format_strength(strength):
    return str(int(strength)) if float(strength).is_integer() else str(strength)


def client_unit_strings(codes, strengths, side, active_consumables, indexes):
    # code,strength,shields,id,efficiency (Unit.as); the id keeps the server's unit index valid after a page load
    return ["%s,%s,%d,%d," % (codes[i], format_strength(strengths[i]) if strengths is not None else "",
                              is_shielded((side, i), active_consumables or []), i) for i in indexes]


def client_fleet_consumables(side, active_consumables, indexes):
    consumables = [{"code": consumable["-code"], "duration": tries,
                    "originalDuration": int(consumable["consumable"].get("-duration", "0")), "id": target[1]}
                   for consumable, target, tries in active_consumables or []
                   if target and target[0] == side and target[1] in indexes and "-code" in consumable
                   and consumable.get("consumable", {}).get("-givesAbility") != "shield"]  # shields: in the unit string
    return consumables or None


def research_upgrades(codes, indexes):
    return {codes[i]: ",".join(unit_research(codes[i])) for i in indexes if unit_research(codes[i])} or None


def unit_sources(player_fleet, codes, indexes):
    """Where the client took each unit from: what hold_fleet_units recorded, else the client's own order (inventory
    first, then the island, then the depots; Fleet.modifyUnitInventory)."""
    holds = session.get("fleet_holds", {}).get(player_fleet)
    if holds:
        return [holds["store"].get(str(i), FLEET_UNIT_IN_WORLD) for i in indexes]
    codes = [save_unit_code(code) for code in codes]
    inventory = dict(session['user_object']["userInfo"]["player"]["inventory"]["items"])
    in_depots = free_depot_units()
    on_island = {code: len(free_world_units(code)) for code in {codes[i] for i in indexes} if in_depots.get(code)}
    sources = []
    for i in indexes:
        code = codes[i]
        if inventory.get(code, 0) > 0:
            inventory[code] -= 1
            sources.append(FLEET_UNIT_IN_INVENTORY)
        elif in_depots.get(code, 0) > 0 and not on_island[code]:
            in_depots[code] -= 1
            sources.append(FLEET_UNIT_IN_DEPOT)
        else:
            if on_island.get(code):
                on_island[code] -= 1
            sources.append(FLEET_UNIT_IN_WORLD)
    return sources


def free_world_units(code):
    item = lookup_item_by_code(code)
    return [o for o in session['user_object']["userInfo"]["world"]["objects"] if item and
            o.get("itemName") == item["-name"] and not (o.get("data") or {}).get("unit")]


def free_depot_units():
    """The units in the depots that no paused battle holds: {code: count}."""
    units = depot_units()
    for holds in session.get("fleet_holds", {}).values():
        for code in holds.get("depot", []):
            units[code] = units.get(code, 0) - 1
    return units


def hold_fleet_units(player_fleet, codes, strengths):
    """Takes the fleet's live units out of the inventory or marks them busy on the island, like the client did when it
    deployed the fleet, so a page load shows them greyed out instead of free. release_fleet_units undoes it."""
    release_fleet_units(player_fleet)
    codes = [save_unit_code(code) for code in codes]
    inventory = session['user_object']["userInfo"]["player"]["inventory"]["items"]
    objects = session['user_object']["userInfo"]["world"]["objects"]
    holds = {"inventory": [], "objects": [], "depot": [], "store": {}}
    sources = session.get("fleet_info", {}).get(player_fleet, {}).get("sources")
    for i in alive_unit_indexes(codes, strengths):
        if sources is not None and i < len(sources) and sources[i] == FLEET_UNIT_IN_DEPOT:
            holds["store"][str(i)] = FLEET_UNIT_IN_DEPOT
            holds["depot"].append(codes[i])
            continue
        from_world = sources is not None and i < len(sources) and sources[i] == FLEET_UNIT_IN_WORLD
        if not from_world and inventory.get(codes[i], 0) > 0:
            inventory[codes[i]] -= 1
            holds["inventory"].append(codes[i])
            holds["store"][str(i)] = FLEET_UNIT_IN_INVENTORY
            continue
        holds["store"][str(i)] = FLEET_UNIT_IN_WORLD
        item = lookup_item_by_code(codes[i])
        world_unit = next((o for o in objects if item and o.get("itemName") == item["-name"] and
                           not (o.get("data") or {}).get("unit")), None)
        if world_unit is not None:
            world_unit["data"] = dict(world_unit.get("data") or {}, unit=WORLD_UNIT_IN_FLEET)
            holds["objects"].append(world_unit["id"])
    session.setdefault("fleet_holds", {})[player_fleet] = holds


def release_fleet_units(player_fleet):
    holds = session.get("fleet_holds", {}).pop(player_fleet, None)
    if not holds:
        return
    inventory = session['user_object']["userInfo"]["player"]["inventory"]["items"]
    for code in holds["inventory"]:
        inventory[code] = inventory.get(code, 0) + 1
    held = set(holds["objects"])
    for world_object in session['user_object']["userInfo"]["world"]["objects"]:
        if world_object.get("id") in held and isinstance(world_object.get("data"), dict):
            world_object["data"].pop("unit", None)
            if not world_object["data"]:
                del world_object["data"]  # island objects have no "data" unless they hold something


# Units killed in battle. The client deletes them when they die (Battle.killUnit: the unit leaves its fleet and isn't
# given back to the inventory when the battle ends; WorldUnitManager.onUnitKilled destroys the unit on the island) but
# tells the server nothing, so the server removes them from the save as they die. Otherwise a page load brings them back.

FLEET_STATUS_QUEST = 1 << 0
FLEET_STATUS_FREE = 1 << 7
FLEET_STATUS_NOT_PLAYER_UNITS = FLEET_STATUS_QUEST | FLEET_STATUS_CAMPAIGN | FLEET_STATUS_FREE  # Fleet.modifyInventory


def fleet_uses_player_units(fleet_name):
    """Whether the fleet's units are the player's own (taken from the inventory or the island), not a quest's units."""
    info = session.get("fleet_info", {}).get(fleet_name) if fleet_name else None
    if not info or info.get("status") is None:
        return False
    if info.get("uid") is not None and str(info["uid"]) != str(get_zid()):
        return False
    return not int(info["status"]) & FLEET_STATUS_NOT_PLAYER_UNITS


def record_fleet_sources(fleet_name, units):
    """Where the client took each unit from when it deployed the fleet (Fleet.modifyUnitInventory: the inventory first,
    then the island), worked out while the save still has all of them."""
    codes = [u.split(',')[0] for u in units]
    session.setdefault("fleet_info", {}).setdefault(fleet_name, {})["sources"] = unit_sources(None, codes, range(len(codes)))


def fleet_unit_source(fleet_name, codes, index):
    info = session.setdefault("fleet_info", {}).setdefault(fleet_name, {})
    if not info.get("sources") or len(info["sources"]) != len(codes):
        record_fleet_sources(fleet_name, codes)
    return info["sources"][index]


def take_world_unit(code, object_ids=None):
    """Removes one of the unit's objects from the island: one of object_ids (held for the battle) if given, else the
    first one no other battle holds, as the client picks it (WorldUnitManager.holdUnit/destroyUnit)."""
    item = lookup_item_by_code(code)
    objects = session['user_object']["userInfo"]["world"]["objects"]
    for i, world_object in enumerate(objects):
        if item is not None and world_object.get("itemName") == item["-name"] and \
                (world_object.get("id") in object_ids if object_ids is not None
                 else not (world_object.get("data") or {}).get("unit")):
            return objects.pop(i)
    return None


def remove_killed_player_units(strengths_before, strengths_after):
    """After a battle turn: the player's units that died this turn leave the save (init_battle set g.friendly_fleet).
    The head of a Titan stays in the client's fleet when it dies, and so it is given back when the battle ends, unless the
    whole fleet died (Battle.killUnit, Fleet.modifyInventory)."""
    fleet_name = g.get("friendly_fleet")
    killed = [i for i, (before, after) in enumerate(zip(strengths_before, strengths_after)) if before > 0 >= after]
    if not killed or not fleet_uses_player_units(fleet_name) or fleet_name not in session["fleets"]:
        return
    codes = [u.split(',')[0] for u in session["fleets"][fleet_name]]
    heads = [i for i, code in enumerate(codes) if is_mega_controller(code)]
    killed = [i for i in killed if i not in heads] + (heads if not any(s > 0 for s in strengths_after) else [])
    inventory = session['user_object']["userInfo"]["player"]["inventory"]["items"]
    holds = session.get("fleet_holds", {}).get(fleet_name)
    for i in killed:
        code = save_unit_code(codes[i])
        lost = {"index": i, "code": code, "inventory": False, "object": None, "depot": None}
        if holds and str(i) in holds["store"]:  # held since the battle was paused: the hold is used up
            source = holds["store"].pop(str(i))
            if source == FLEET_UNIT_IN_DEPOT:
                holds["depot"].remove(code)
                lost["depot"] = (take_depot_unit(code) or {}).get("id")
            elif source == FLEET_UNIT_IN_INVENTORY:
                if code in holds["inventory"]:
                    holds["inventory"].remove(code)
                    lost["inventory"] = True
            else:
                lost["object"] = take_world_unit(code, set(holds["objects"]))
                if lost["object"] is not None:
                    holds["objects"].remove(lost["object"]["id"])
        elif fleet_unit_source(fleet_name, codes, i) == FLEET_UNIT_IN_INVENTORY and inventory.get(code, 0) > 0:
            inventory[code] -= 1
            lost["inventory"] = True
        elif fleet_unit_source(fleet_name, codes, i) == FLEET_UNIT_IN_DEPOT:
            lost["depot"] = (take_depot_unit(code) or {}).get("id")
        else:
            lost["object"] = take_world_unit(code)
        print("Player unit", i, code, "killed: removed from the",
              "depot" if lost["depot"] is not None else "inventory" if lost["inventory"] else "island" if lost["object"] is not None else "save (not found)")
        session.setdefault("lost_units", {}).setdefault(fleet_name, []).append(lost)


def restore_lost_units(fleet_name):
    """Survival's paid continue brings the units that died in the lost wave back."""
    inventory = session['user_object']["userInfo"]["player"]["inventory"]["items"]
    objects = session['user_object']["userInfo"]["world"]["objects"]
    for lost in session.get("lost_units", {}).pop(fleet_name, []):
        if lost["inventory"]:
            inventory[lost["code"]] = inventory.get(lost["code"], 0) + 1
        elif lost.get("depot") is not None:
            if depot_by_id(lost["depot"]) is not None:
                add_depot_unit(depot_by_id(lost["depot"]), lost["code"])
        elif lost["object"] is not None and not any(o.get("id") == lost["object"]["id"] for o in objects):
            world_unit = dict(lost["object"])
            data = {k: v for k, v in (world_unit.pop("data", None) or {}).items() if k != "unit"}
            if data:
                world_unit["data"] = data
            objects.append(world_unit)
        print("Survival continue: unit", lost["index"], lost["code"], "restored")


def set_campaign_map_flags(context, paused):
    if not context.map_name:
        return
    campaign = session['user_object']['userInfo']['world']['campaign']
    if context.map_name not in campaign['active']:
        campaign['active'][context.map_name] = {"status": 0, "fleets": []}
    active = campaign['active'][context.map_name]
    if paused:
        flags = MAP_IN_PROGRESS | MAP_PAUSED
        if context.replaying and context.island is not None:
            flags |= MAP_IN_REPLAY | (context.island << 8)
        active["status"] = (active["status"] & MAP_ISLAND_BITS) | flags
        active["fleets"] = [context.player_fleet, context.enemy_fleet]
    else:
        active["status"] = active["status"] & MAP_ISLAND_BITS
        active["fleets"] = []


def pause_current_battle():
    """Stashes the live campaign/survival battle (pause button, another battle starting, or a page load)."""
    context = current_battle_context()
    if context is None or context.kind not in ("campaign", "survival"):
        return None
    if not context.player_fleet or not session["fleets"].get(context.player_fleet):
        return None  # no units picked yet (e.g. a page load on the pre-battle screen): nothing to keep
    friendly_strengths, baddie_strengths, active_consumables = session["battle"][:3]
    player_units = list(session["fleets"].get(context.player_fleet) or [])
    record = {
        "battle": [friendly_strengths, baddie_strengths, list(active_consumables or []) if active_consumables is not None else None, context],
        "player_units": player_units,
        "enemy_fleet": session["fleets"].get(context.enemy_fleet),
        "allies": session["fleets"].get("ally_" + context.player_fleet),
        "info": session.get("fleet_info", {}).get(context.player_fleet, {}),
    }
    session.setdefault("paused_battles", {})[context.player_fleet] = record
    session["battle"] = None
    hold_fleet_units(context.player_fleet, [u.split(',')[0] for u in player_units], friendly_strengths)
    if context.kind == "campaign":
        set_campaign_map_flags(context, paused=True)
    print("Paused", context.kind, "battle", context.player_fleet, "vs", context.enemy_fleet, friendly_strengths, baddie_strengths)
    return record


def resume_paused_battle(player_fleet):
    record = session.get("paused_battles", {}).pop(player_fleet, None)
    if record is None:
        return None
    pause_current_battle()
    friendly_strengths, baddie_strengths, active_consumables, context = record["battle"]
    session["battle"] = (friendly_strengths, baddie_strengths, active_consumables, context)
    session["fleets"][context.player_fleet] = record["player_units"]
    if record["enemy_fleet"] is not None:
        session["fleets"][context.enemy_fleet] = record["enemy_fleet"]
    if record["allies"] is not None:
        session["fleets"]["ally_" + context.player_fleet] = record["allies"]
    if record["info"]:
        session.setdefault("fleet_info", {})[context.player_fleet] = record["info"]
    print("Resumed", context.kind, "battle", context.player_fleet, "vs", context.enemy_fleet, friendly_strengths, baddie_strengths)
    return record


def activate_battle_for(params):
    """Before a battle request: if it names a fleet of a paused battle, that battle continues (the client resumes without
    asking the server)."""
    names = [params.get(k) for k in ("fleet", "target", "name") if isinstance(params.get(k), str)]
    context = current_battle_context()
    if context is not None and any(n in (context.player_fleet, context.enemy_fleet) for n in names if n != "FleetName"):
        return
    # "FleetName" (a power-up on the enemy) only points at survival while the registered FleetName fleet is its wave
    survival_enemy = context is None and (session["fleets"].get("FleetName") or {}).get("status") == 4096
    for player_fleet, record in list(session.get("paused_battles", {}).items()):
        paused_context = record["battle"][3]
        if any(n in (paused_context.player_fleet, paused_context.enemy_fleet) for n in names if n != "FleetName") or \
                (survival_enemy and paused_context.kind == "survival" and "FleetName" in names):
            resume_paused_battle(player_fleet)
            return


def finish_battle(context, continuable=False):
    """The battle is over (won, lost, retreated, cancelled): its units are free again. A continuable battle (a lost
    survival wave) keeps its fleet info and killed units for continueGame (restore_lost_units)."""
    if context is None:
        return
    if context.player_fleet:
        release_fleet_units(context.player_fleet)
        session.get("paused_battles", {}).pop(context.player_fleet, None)
        if not continuable:
            session.get("fleet_info", {}).pop(context.player_fleet, None)
            session.get("lost_units", {}).pop(context.player_fleet, None)
    if context.kind == "campaign":
        set_campaign_map_flags(context, paused=False)


def remember_fleet_info(name, fleet):
    info = session.setdefault("fleet_info", {}).setdefault(name, {})
    for key in ("type", "status", "uid"):
        if fleet.get(key) is not None:
            info[key] = fleet[key]


def client_player_fleet(name, units, strengths, active_consumables, status, battle_target=None, allies=None,
                        used_allies=(), fleet_type=None):
    codes = [u.split(',')[0] for u in units]
    indexes = alive_unit_indexes(codes, strengths)
    return {
        "type": fleet_type or (lookup_item_by_code(codes[0])["-subtype"] if codes else "army"),
        "uid": str(get_zid()),
        "name": name,
        "status": status,
        "target": "",
        "consumables": client_fleet_consumables("ally", active_consumables, indexes),
        "inventory": [],
        "playerLevel": session['user_object']["userInfo"]["player"]["level"],
        "specialBits": None,
        "lost": None,
        "lastUnitLost": None,
        "lastIndexLost": None,
        "allies": [{"uid": uid, "s": 1 if uid in used_allies else 0} for uid in allies] if allies else None,
        "battleTarget": battle_target,
        "battleTimestamp": None,
        "ransomRandom": None,
        "ransomResource": None,
        "ransomAmount": None,
        "units": client_unit_strings(codes, strengths, "ally", active_consumables, indexes),
        "store": unit_sources(name, codes, indexes),
        "fleets": [],
        "upgrades": research_upgrades(codes, indexes),
        "hp": None,
        "invader": False
    }


def client_campaign_fleets(record):
    """The paused battle's two fleets as the client keeps them in world.fleets (Fleet.as constructor), shaped like the
    fleets the client makes itself for a campaign battle (StrategicIslandDataComponent.startIslandCampaign)."""
    friendly_strengths, baddie_strengths, active_consumables, context = record["battle"]
    info = record.get("info") or {}
    player = client_player_fleet(context.player_fleet, record["player_units"], friendly_strengths, active_consumables,
                                 info.get("status", FLEET_STATUS_DEPLOYED | FLEET_STATUS_IN_COMBAT | FLEET_STATUS_IS_ATTACKING),
                                 allies=record.get("allies"), used_allies=info.get("used_allies", []),
                                 fleet_type=info.get("type"))
    player.update(inventory=None)  # keeps "upgrades": the client's damage needs the research upgrades
    codes = campaign_enemy_codes(record["enemy_fleet"])
    indexes = alive_unit_indexes(codes, baddie_strengths)
    enemy = client_player_fleet(context.enemy_fleet, [], None, None, FLEET_STATUS_CAMPAIGN)
    enemy.update(type=lookup_item_by_code(codes[0])["-subtype"] if codes else player["type"], inventory=None, upgrades=None,
                 consumables=client_fleet_consumables("enemy", active_consumables, indexes),
                 units=client_unit_strings(codes, baddie_strengths, "enemy", active_consumables, indexes),
                 store=[FLEET_UNIT_IN_WORLD] * len(indexes))
    return [player, enemy]


def rename_paused_fleets():
    """A page load restarts the client's fleet numbering, so paused fleets get numbers it won't reach (kept over later
    page loads; a campaign battle's enemy fleet is the next number, like on the client)."""
    paused = session.get("paused_battles", {})
    holds = session.setdefault("fleet_holds", {})
    old_holds = {name: holds.pop(name) for name in list(paused) if name in holds}
    lost_units = session.setdefault("lost_units", {})
    old_lost = {name: lost_units.pop(name) for name in list(paused) if name in lost_units}
    used = set()
    for name in paused:
        number = fleet_number(name)
        if number is not None and number >= PAUSED_FLEET_NUMBER:
            used.update((number, number + 1))
    next_number = PAUSED_FLEET_NUMBER
    survival = session.get("survival")
    renamed = {}
    for player_fleet, record in sorted(paused.items()):
        context = record["battle"][3]
        number = fleet_number(player_fleet)
        if number is None or number < PAUSED_FLEET_NUMBER:
            while next_number in used or next_number + 1 in used:
                next_number += 2
            number = next_number
            used.update((number, number + 1))
        new_player = "fleet%d_%s" % (number, get_zid())
        context.player_fleet = new_player
        if context.kind == "campaign":
            context.enemy_fleet = "fleet%d_%s" % (number + 1, get_zid())
            set_campaign_map_flags(context, paused=True)
        if player_fleet in old_holds:
            holds[new_player] = old_holds[player_fleet]
        if player_fleet in old_lost:
            lost_units[new_player] = old_lost[player_fleet]
        if survival and survival.get("player_fleet") == player_fleet:
            survival["player_fleet"] = new_player
        renamed[new_player] = record
    session["paused_battles"] = renamed


def prepare_paused_battles_for_page_load(user):
    """user_response: keeps unfinished battles over the page load and gives the client back their fleets."""
    survival = session.get("survival")
    if survival and survival.get("wave_won") and survival.get("player_fleet") in session.get("fleets", {}) and not has_battle():
        start_survival_wave(survival, *next_survival_wave(survival))  # page load between two waves: continue with the next
    pause_current_battle()
    for record in list(session.get("paused_battles", {}).values()):
        if not record.get("player_units"):  # stashed without units by an older version: the client can't load it
            finish_battle(record["battle"][3])
    rename_paused_fleets()
    paused = session.get("paused_battles", {})
    paused_maps = {record["battle"][3].map_name for record in paused.values() if record["battle"][3].kind == "campaign"}
    for map_name, active in user['userInfo']['world']['campaign']['active'].items():
        if map_name not in paused_maps and active["status"] & ~MAP_ISLAND_BITS:
            set_campaign_map_flags(BattleContext(map_name=map_name), paused=False)  # flags of a battle that is gone
    for player_fleet in list(session.get("fleet_holds", {})):
        if player_fleet not in paused:
            release_fleet_units(player_fleet)  # units of a battle that is gone
    session["fleet_info"] = {name: record.get("info") or {} for name, record in paused.items()}
    # units killed before the page load stay dead (a lost survival wave that is continued brings back its own)
    session["lost_units"] = {name: lost for name, lost in session.get("lost_units", {}).items() if name in paused}
    # The client marks an ally "in battle" (time 0) when it's picked for a battle (PlayerAllies.addAlly). A resumed battle
    # skips that, and without alliesUsed its ally list stays null: winning the battle then throws in startAllyTimer and
    # the client hangs before the victory popup.
    allies = [uid for record in paused.values() for uid in (record.get("allies") or [])]
    user['userInfo']['player']['alliesUsed'] = [{"uid": uid, "time": 0} for uid in dict.fromkeys(allies)] or None
    user['userInfo']['world']['fleets'] = [fleet for record in paused.values() if record["battle"][3].kind == "campaign"
                                           for fleet in client_campaign_fleets(record)]


def survival_enemy_fleet(wave_index, units=None):
    wave = lookup_wave(SURVIVAL_SET, wave_index)
    return {
        "type": wave["-unitType"],
        "uid": 1,
        "name": "FleetName",
        "status": 4096,  # survival enemy
        "target": "",
        "consumables": [],
        "inventory": [],
        "playerLevel": wave_index,
        "specialBits": None,
        "lost": None,
        "lastUnitLost": None,
        "lastIndexLost": None,
        "allies": None,
        "battleTarget": None,
        "battleTimestamp": None,
        "ransomRandom": None,
        "ransomResource": None,
        "ransomAmount": None,
        "units": units if units is not None else encode_unit_strings(decode_unit_count_list(wave['fleet'])),
        "store": [0],
        "fleets": [],
        "upgrades": None,
        "hp": None,
        "invader": True
    }


def survival_last_wave():
    [wave_set] = [e for e in game_settings['settings']['survivalModeSets']['set'] if e.get('-name') == SURVIVAL_SET]
    return max(int(w['-index']) for w in wave_set['wave'])


def survival_context(player_fleet):
    return BattleContext(kind="survival", player_fleet=player_fleet, enemy_fleet="FleetName")


def survival_response(state, survival, enemy_fleet=None, player_fleet=None):
    storage = {"curSet": survival["set"], "curWave": survival["wave"], "curLoop": 0,
               "curPlayerFleet": player_fleet if state == 3 else None,
               "curEnemyFleet": enemy_fleet if state == 3 else None, "lastPlayedTime": 0,
               "rewardRefreshCount": 0, "rewards": {}, "rewardChanged": False}
    data = {"state": state, "storage": storage}
    if enemy_fleet is not None:
        data["enemyWaveFleet"] = enemy_fleet
    if player_fleet is not None:
        data["playerFleet"] = player_fleet
    return {"errorType": 0, "userId": 1, "metadata": {"newPVE": 0}, "data": data}


def survival_player_fleet(survival, strengths, active_consumables):
    name = survival["player_fleet"]
    info = session.get("fleet_info", {}).get(name, {})
    return client_player_fleet(name, session["fleets"][name], strengths, active_consumables,
                               info.get("status", FLEET_STATUS_SURVIVAL_PLAYER), fleet_type=info.get("type"))


def next_survival_wave(survival):
    """After a won wave: the player's units as the last wave left them (and ally effects like shields)."""
    last_battle = session.get("last_battle")
    friendly_strengths = list(last_battle[0]) if last_battle and last_battle[0] is not None else None
    ally_consumables = [c for c in (last_battle[2] or []) if c[1] and c[1][0] == "ally"] if last_battle else []
    survival["wave"] += 1
    print("Survival: next wave", survival["wave"])
    return friendly_strengths, ally_consumables


def start_survival_wave(survival, friendly_strengths, active_consumables):
    """Next wave (or the lost wave again): the player fleet as it is now, a fresh enemy wave (LOAD_SURVIVAL_IN_PROGRESS)."""
    survival.update(wave_won=False, lost=False, wave_start=friendly_strengths)
    session.get("lost_units", {}).pop(survival["player_fleet"], None)  # units killed in earlier waves stay dead
    enemy_fleet = survival_enemy_fleet(survival["wave"])
    register_fleetname_fleet(enemy_fleet)
    pause_current_battle()
    session["battle"] = (friendly_strengths, None, active_consumables if friendly_strengths is not None else None,
                         survival_context(survival["player_fleet"]))
    player_fleet = survival_player_fleet(survival, friendly_strengths, active_consumables)
    return survival_response(3, survival, enemy_fleet, player_fleet)


def load_survival_mode(param):
    survival = session.get("survival")
    in_progress = bool(survival and survival.get("player_fleet") and survival["player_fleet"] in session["fleets"] or
                       survival and survival.get("player_fleet") in session.get("paused_battles", {}))

    if "playerFleet" in param:  # units picked for the first wave
        if survival is None:
            survival = session["survival"] = {"set": SURVIVAL_SET, "wave": 1}
        name = param["playerFleetName"]
        pause_current_battle()
        session["fleets"][name] = param["playerFleet"]["units"]
        remember_fleet_info(name, param["playerFleet"])
        record_fleet_sources(name, param["playerFleet"]["units"])
        session.get("lost_units", {}).pop(name, None)
        survival.update(player_fleet=name, lost=False, wave_won=False, wave_start=None)
        session["battle"] = (None, None, None, survival_context(name))
        return survival_response(1, survival)

    if param.get("continueGame") and survival and survival.get("player_fleet") in session["fleets"]:
        print("Survival: lost wave", survival["wave"], "continued")  # units as they were when the wave started
        restore_lost_units(survival["player_fleet"])
        return start_survival_wave(survival, survival.get("wave_start"), [])

    if param.get("set") is None and survival and survival.get("wave_won") and survival.get("player_fleet") in session["fleets"]:
        return start_survival_wave(survival, *next_survival_wave(survival))

    # the Survival Mode screen: continue the paused game, or start a new one
    pause_current_battle()
    if in_progress and not survival.get("lost"):
        record = resume_paused_battle(survival["player_fleet"])
        if record is not None:
            friendly_strengths, baddie_strengths, active_consumables, context = session["battle"]
            enemy_fleet = record["enemy_fleet"] or survival_enemy_fleet(survival["wave"])
            register_fleetname_fleet(enemy_fleet)
            codes = [u.split(',')[0] for u in enemy_fleet["units"]]
            indexes = alive_unit_indexes(codes, baddie_strengths)
            client_enemy_fleet = dict(enemy_fleet,
                                      units=client_unit_strings(codes, baddie_strengths, "enemy", active_consumables, indexes),
                                      consumables=client_fleet_consumables("enemy", active_consumables, indexes))
            print("Survival: paused wave", survival["wave"], "continued")
            return survival_response(3, survival, client_enemy_fleet,
                                     survival_player_fleet(survival, friendly_strengths, active_consumables))

    if survival and survival.get("player_fleet"):
        finish_battle(survival_context(survival["player_fleet"]))
        session.get("lost_units", {}).pop(survival["player_fleet"], None)
    survival = session["survival"] = {"set": SURVIVAL_SET, "wave": 1, "player_fleet": None}
    enemy_fleet = survival_enemy_fleet(1)
    register_fleetname_fleet(enemy_fleet)
    session["last_battle"] = None
    return survival_response(2, survival, enemy_fleet)
