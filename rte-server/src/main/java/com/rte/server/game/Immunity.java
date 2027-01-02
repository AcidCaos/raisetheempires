package com.rte.server.game;

import com.rte.server.py.*;

/**
 * Port of immunity.py. Immunity from invasions, started at the World Embassy (item IMM, "PVPImmunityBldg"). Client:
 * PVPManager. user_object["pvp"]["immunity"] is [] without immunity, {"expTS": ..., "hIDs": [...]} with it, or
 * {"cdExp": ...} during the cooldown after attacking somebody. "hIDs" are the contributors: the player, and "-1" for
 * each bought slot. The first one lasts until expTS and every further one adds its time after that.
 */
public final class Immunity {
    private Immunity() {}

    public static final int CONTRIBUTORS = 7;  // PVPManager.NUM_IMMUNITY_CONTRIBUTORS
    public static final String BOUGHT_CONTRIBUTOR = "-1";  // Player.FAKE_PLAYER_ID
    public static final long STATUS_OCCUPIED = 2L;
    public static final long VISIT_MODE_ATTACK = 2L;
    public static final long ERR_CANT_INVADE_IMMUNITY_ON = 106L;  // ChallengeModeManager

    static double now() { return Clock.toTimestamp(Clock.now()); }

    private static String setting(String name) {
        return Py.str(Py.get(Py.get(Py.get(GameSettings.gameSettings, "settings"), "gamesettings"), name));
    }

    private static long duration(Object userObject, String name) {
        Object variant = Py.get(userObject, "immunityTimeVariant", null);
        return Py.asLong(StateMachine.parseDuration(setting(name).split(",", -1)[(int) (Py.truthy(variant) ? Py.asLong(variant) : 0)]));
    }

    private static long extraDuration(Object userObject) { return duration(userObject, "-PVPImmunityNeighborDurationBonuses"); }

    private static PyDict pvp(Object userObject) { return (PyDict) Py.get(userObject, "pvp"); }

    /** user_object["pvp"].get("immunity") or {} */
    private static PyDict immunity(Object userObject) {
        Object i = Py.get(pvp(userObject), "immunity", null);
        return Py.truthy(i) && i instanceof PyDict ? (PyDict) i : new PyDict();
    }

    private static PyList contributors(PyDict immunity) {
        Object ids = immunity.get("hIDs");
        return ids instanceof PyList ? (PyList) ids : new PyList();
    }

    // py: immunity.py immunity_end
    /** When the immunity ends, with the time of all contributors; 0 without immunity. */
    public static long immunityEnd(Object userObject) {
        PyDict immunity = immunity(userObject);
        if (!Py.truthy(immunity.get("expTS"))) return 0;
        long end = Py.asLong(immunity.get("expTS")) + Math.max(contributors(immunity).size() - 1, 0) * extraDuration(userObject);
        return end > now() ? end : 0;
    }

    // py: immunity.py update_immunity
    /** Uses up the contributors whose time is over, and removes an immunity or a cooldown that has ended. */
    public static void updateImmunity(Object userObject) {
        PyDict immunity = immunity(userObject);
        if (immunityEnd(userObject) != 0) {
            while (Py.asLong(immunity.get("expTS")) <= now()) {
                PyList ids = contributors(immunity);
                immunity.put("hIDs", new PyList(ids.subList(Math.min(1, ids.size()), ids.size())));
                immunity.put("expTS", Py.asLong(immunity.get("expTS")) + extraDuration(userObject));
            }
        } else if (Py.le(Py.get(immunity, "cdExp", 0L), now())) {
            pvp(userObject).put("immunity", new PyList());
        }
    }

    // py: immunity.py start_immunity
    public static boolean startImmunity(Object userObject) {
        updateImmunity(userObject);
        if (Py.truthy(pvp(userObject).get("immunity"))) {
            System.out.println("WARNING: already immune, or in the cooldown. Ignoring.");
            return false;
        }
        Object uid = Py.get(Py.get(Py.get(userObject, "userInfo"), "player"), "uid");
        pvp(userObject).put("immunity", Py.dict("expTS", (long) now() + duration(userObject, "-PVPImmunityBaseDurations"),
                "hIDs", Py.list(Py.str(uid))));
        return true;
    }

    // py: immunity.py extend_immunity
    /** Buys one more contributor. */
    public static boolean extendImmunity(Object userObject) {
        updateImmunity(userObject);
        PyDict player = (PyDict) Py.get(Py.get(userObject, "userInfo"), "player");
        long price = Py.asLong(setting("-PVPImmunityNeighborSlotPurchaseCost"));
        if (immunityEnd(userObject) == 0 || contributors(immunity(userObject)).size() >= CONTRIBUTORS
                || Py.lt(player.get("cash"), price)) {
            System.out.println("WARNING: immunity can't be extended. Ignoring.");
            return false;
        }
        player.put("cash", Py.sub(player.get("cash"), price));
        contributors(immunity(userObject)).add(BOUGHT_CONTRIBUTOR);
        return true;
    }

    // py: immunity.py cancel_immunity
    /** Attacking somebody ends the own immunity. Returns when a new one can be started, or null without immunity. */
    public static Long cancelImmunity(Object userObject) {
        if (immunityEnd(userObject) == 0) return null;
        long cooldown = (long) now() + Py.asLong(setting("-PVPImmunityCooldownTimeout"));
        pvp(userObject).put("immunity", Py.dict("cdExp", cooldown));
        return cooldown;
    }
}
