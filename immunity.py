"""Immunity from invasions, started at the World Embassy (item IMM, "PVPImmunityBldg"). Client: PVPManager.

user_object["pvp"]["immunity"] is [] without immunity, {"expTS": ..., "hIDs": [...]} with it, or {"cdExp": ...} during the
cooldown after attacking somebody. "hIDs" are the contributors: the player, and "-1" for each bought slot. The first one
lasts until expTS and every further one adds its time after that.
"""
from datetime import datetime

from game_settings import game_settings
from state_machine import parse_duration

CONTRIBUTORS = 7  # PVPManager.NUM_IMMUNITY_CONTRIBUTORS
BOUGHT_CONTRIBUTOR = "-1"  # Player.FAKE_PLAYER_ID
STATUS_OCCUPIED = 2
VISIT_MODE_ATTACK = 2
ERR_CANT_INVADE_IMMUNITY_ON = 106  # ChallengeModeManager


def now():
    return datetime.now().timestamp()


def setting(name):
    return game_settings['settings']['gamesettings'][name]


def duration(user_object, name):
    durations = setting(name).split(",")
    return int(parse_duration(durations[int(user_object.get("immunityTimeVariant") or 0)]))


def extra_duration(user_object):
    return duration(user_object, "-PVPImmunityNeighborDurationBonuses")


def immunity_end(user_object):
    """When the immunity ends, with the time of all contributors; 0 without immunity."""
    immunity = user_object["pvp"].get("immunity") or {}
    if not immunity.get("expTS"):
        return 0
    end = immunity["expTS"] + max(len(immunity.get("hIDs") or []) - 1, 0) * extra_duration(user_object)
    return end if end > now() else 0


def update_immunity(user_object):
    """Uses up the contributors whose time is over, and removes an immunity or a cooldown that has ended."""
    immunity = user_object["pvp"].get("immunity") or {}
    if immunity_end(user_object):
        while immunity["expTS"] <= now():
            immunity["hIDs"] = immunity["hIDs"][1:]
            immunity["expTS"] += extra_duration(user_object)
    elif immunity.get("cdExp", 0) <= now():
        user_object["pvp"]["immunity"] = []


def start_immunity(user_object):
    update_immunity(user_object)
    if user_object["pvp"]["immunity"]:
        print("WARNING: already immune, or in the cooldown. Ignoring.")
        return False
    user_object["pvp"]["immunity"] = {"expTS": int(now()) + duration(user_object, "-PVPImmunityBaseDurations"),
                                      "hIDs": [str(user_object["userInfo"]["player"]["uid"])]}
    return True


def extend_immunity(user_object):
    """Buys one more contributor."""
    update_immunity(user_object)
    player, price = user_object["userInfo"]["player"], int(setting("-PVPImmunityNeighborSlotPurchaseCost"))
    if not immunity_end(user_object) or len(user_object["pvp"]["immunity"]["hIDs"]) >= CONTRIBUTORS or player["cash"] < price:
        print("WARNING: immunity can't be extended. Ignoring.")
        return False
    player["cash"] -= price
    user_object["pvp"]["immunity"]["hIDs"].append(BOUGHT_CONTRIBUTOR)
    return True


def cancel_immunity(user_object):
    """Attacking somebody ends the own immunity. Returns when a new one can be started, or None without immunity."""
    if not immunity_end(user_object):
        return None
    user_object["pvp"]["immunity"] = {"cdExp": int(now()) + int(setting("-PVPImmunityCooldownTimeout"))}
    return user_object["pvp"]["immunity"]["cdExp"]
