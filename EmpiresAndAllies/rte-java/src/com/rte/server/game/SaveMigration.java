package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.util.List;
import java.util.Map;

import static com.rte.server.game.SettingsUtil.*;

/** Port of save_migration.py. */
public final class SaveMigration {
    private SaveMigration() {}

    private static Object ses(String k) { return Py.get(Ctx.session(), k); }
    private static boolean startsWith(Object v, String p) { return v instanceof String && ((String) v).startsWith(p); }
    private static void exp(String name, long v) {
        Py.setItem(Py.get(ses("user_object"), "experiments"), name, v);
    }

    // py: save_migration.py:8 migrate
    public static Object migrate(Object meta, Object version, Object targetVersion) {
        PyDict session = Ctx.session();
        if (Py.eq(version, "0.02a") && !Py.eq(version, targetVersion)) {
            for (Object q : iter(ses("quests"))) {
                if (!Py.truthy(Py.get(q, "complete"))) Py.setItem(q, "completedTasks", 0L);
            }
            QuestEngine.handleQuestProgress(meta, (PyFn) a -> zeroYield(a[3]));

            Object player = Py.get(Py.get(ses("user_object"), "userInfo"), "player");
            PyList data = new PyList();
            for (int i = 0; i < 23; i++) data.add(0L);
            Py.setItem(Py.get(player, "expansions"), "data", data);
            GameSettings.unlockExpansion(156L);
            GameSettings.unlockExpansion(157L);
            GameSettings.unlockExpansion(181L);
            GameSettings.unlockExpansion(182L);
            GameSettings.unlockExpansion(206L);
            GameSettings.unlockExpansion(207L);

            version = "0.03a";
            session.put("save_version", version);
        }
        if (Py.eq(version, "0.03a") && !Py.eq(version, targetVersion)) {
            SaveEngine.createBackup("Update to 0.04a");
            version = "0.04a";
            session.put("save_version", version);
        }
        if (Py.eq(version, "0.04a") && !Py.eq(version, targetVersion)) {
            SaveEngine.createBackup("Update to 0.05a");
            version = "0.05a";
            session.put("save_version", version);
        }
        if (Py.truthy(version) && startsWith(version, "0.05a") && !Py.eq(version, targetVersion)) {   // 0.06
            SaveEngine.createBackup("Update to 0.06a");
            version = "0.06a";
            govtFixer();
            exp("empire_decorations_master", 2);
            exp("empire_doober_pickup", 3);
            exp("empires_consumable_2", 3);
            exp("empire_research_shield_upgrade", 2);
            exp("empires_support_units", 5);
            exp("empire_buildable_zrig_master", 3);
            session.put("save_version", version);
        }
        if (Py.truthy(version) && startsWith(version, "0.06a") && !Py.eq(version, targetVersion)) {   // 0.07
            SaveEngine.createBackup("Update to 0.07a");
            version = "0.07a";
            session.put("save_version", version);
        }
        if (Py.truthy(version) && ((startsWith(version, "0.07a") && !Py.eq(version, targetVersion))
                || Py.truthy(is008aPreview(version)))) {   // 0.08 (also preview 0.08a with same version number)
            SaveEngine.createBackup("Update to 0.08a full");
            version = targetVersion;   // py: remove before release
            crewFixer();
            exp("empire_request2_master", 2);
            exp("empire_mfs_uili", 4);
            exp("empire_survivalmode3_master", 3);
            exp("empire_survivalMode_master", 2);
            exp("empire_survivalmode_enhancements", 2);
            exp("empire_mech_fight_master", 3);
            exp("empire_mech_fight_gate_flat", 5);
            exp("empire_mech_lab_master", 3);
            exp("empire_titanresearch_master", 2);
            exp("empire_tier_8", 4);
            exp("empire_campv2_enabled", 2);
            exp("empire_campaign_mastery", 2);
            session.put("save_version", version);
        }
        // py: if version and version.startswith("0.08a") and version != target_version: pass  (upcoming)
        return null;
    }

    // py: save_migration.py:73 is_0_08a_preview
    public static Object is008aPreview(Object version) {
        return Py.eq(version, "0.08a") && !Py.contains(Py.get(ses("user_object"), "experiments"), "empire_mech_lab_master");
    }

    // py: save_migration.py:77 zero_yield
    public static Object zeroYield(Object extra) {
        Py.setItem(extra, "yield", 0L);
        return Boolean.TRUE;
    }

    private static final String[] GOVT_NAMES = {"Parliament", "Executive Mansion", "Federal Courthouse", "Treasury",
            "Maritime Academy", "National Archives", "Prison", "State Media", "Opera House", "Mint",
            "Intelligence HQ", "Space Agency", "Satellite_Tracking_Center", "Engineering_Office"};
    private static final long[] GOVT_STAFF = {3, 4, 4, 5, 6, 7, 8, 10, 11, 12, 11, 12, 12, 12};

    // py: save_migration.py:82 govt_fixer
    public static Object govtFixer() {
        Object objects = Py.get(Py.get(Py.get(ses("user_object"), "userInfo"), "world"), "objects");
        for (Object decoration : iter(objects)) {
            if (Py.contains(decoration, "crewInfo")) continue;
            Object name = Py.get(decoration, "itemName");
            int idx = -1;
            for (int i = 0; i < GOVT_NAMES.length; i++) if (GOVT_NAMES[i].equals(name)) { idx = i; break; }
            if (idx < 0) continue;
            if (Py.asLong(Py.get(decoration, "state", null)) >= 8) {
                for (long n = 0; n < GOVT_STAFF[idx]; n++) {
                    PyList cur = new PyList((List<?>) Py.get(decoration, "crewInfo", new PyList()));
                    cur.add(-1L);
                    Py.setItem(decoration, "crewInfo", cur);
                }
            }
        }
        return null;
    }

    // py: save_migration.py:106 crew_fixer
    public static Object crewFixer() {
        Object objects = Py.get(Py.get(Py.get(ses("user_object"), "userInfo"), "world"), "objects");
        for (Object decoration : iter(objects)) {
            if (Py.contains(decoration, "crewInfo")) {
                PyList nw = new PyList();
                for (Object x : iter(Py.get(decoration, "crewInfo", new PyList()))) nw.add(Py.str(x));
                Py.setItem(decoration, "crewInfo", nw);
            }
        }
        return null;
    }
}
