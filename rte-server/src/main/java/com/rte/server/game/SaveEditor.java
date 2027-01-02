package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The save editor of empires-server.py (routes /save-editor GET/POST, /gazillionaire, /patch/..., /unlock_quest,
 * /complete_quest, /remove_quest) without the HTML: the app's own save-editor screen calls these through the JSON
 * endpoints in HttpServer (/rte/save-editor/...). Every change makes a backup first, like the Python routes.
 */
public final class SaveEditor {
    private SaveEditor() {}

    private static PyDict sess() { return Ctx.session(); }

    private static final String[] SAVE_KEYS = {"user_object", "profilePic", "quests", "battle", "last_battle", "fleets",
            "population", "saved", "save_version", "original_save_version"};

    private static final DateTimeFormatter BACKUP_TIME = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH);

    private static void markSaved(String what) {
        sess().put("saved", Py.str(Py.get(sess(), "saved", "")) + what);
    }

    private static void requireSave() {
        if (!sess().containsKey("user_object")) throw new NoSave();
    }

    /** "Nope! You don't have a game session yet" (HTTP 403 in the Python routes). */
    public static final class NoSave extends RuntimeException {
        public NoSave() { super("You don't have a game session yet"); }
    }

    // py: empires-server.py format_backup_message
    public static String formatBackupMessage(Object backup) {
        return time(Py.get(backup, "saved_on", 0L)) + " - " + time(Py.get(backup, "replaced_on", 0L)) + " @"
                + Py.str(Py.get(backup, "save_version", "UNKNOWN VERSION")) + " " + Py.str(Py.get(backup, "message", ""));
    }

    private static String time(Object timestamp) {
        long millis = (long) (Py.asDouble(timestamp) * 1000);
        return BACKUP_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    // py: empires-server.py save_editor (GET /save-editor)
    /** Everything the save-editor screen shows: the save game, uid, backups, whether the save is valid and the quests. */
    public static PyDict editorData() {
        PyDict s = sess();
        PyList backups = new PyList();
        Object b = s;
        while (b instanceof Map && ((Map<?, ?>) b).containsKey("backup")) {
            b = ((Map<?, ?>) b).get("backup");
            backups.add(formatBackupMessage(b));
        }
        PyDict savegame = new PyDict();
        for (String k : SAVE_KEYS) savegame.put(k, s.get(k));

        List<Object> incomplete = new ArrayList<>(), complete = new ArrayList<>();
        Object quests = Py.get(s, "quests", new PyList());
        if (quests instanceof List) {
            for (Object e : (List<?>) quests) {
                if (Py.eq(Py.get(e, "complete"), Boolean.FALSE)) incomplete.add(Py.get(e, "name"));
                else if (Py.truthy(Py.get(e, "complete"))) complete.add(Py.get(e, "name"));
            }
        }
        // sorted by name, like the template's dictsort
        TreeMap<String, Object> notStarted = new TreeMap<>(), current = new TreeMap<>(), done = new TreeMap<>();
        Object titles = QuestSettings.questTitles;
        if (titles instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) titles).entrySet()) {
                String q = Py.str(e.getKey());
                if (incomplete.contains(e.getKey())) current.put(q, e.getValue());
                else if (complete.contains(e.getKey())) done.put(q, e.getValue());
                else notStarted.put(q, e.getValue());
            }
        }
        Object uid = s.containsKey("user_object") ? GameSettings.getZid() : null;
        return Py.dict("savegame", savegame, "uid", uid, "backups", backups,
                "valid", Py.truthy(SaveEngine.validateSave(s, Boolean.FALSE)),
                "quest_names", new PyDict(notStarted), "incomplete_quest_names", new PyDict(current),
                "complete_quest_names", new PyDict(done));
    }

    // py: empires-server.py save_savegame (POST /save-editor with "savegame")
    /** Replaces the save with an edited one (the raw editor). */
    public static void saveSavegame(Object saveGame, String message) {
        SaveEngine.createBackup("before " + (message == null ? "" : message));
        apply(saveGame);
        markSaved("edit");
    }

    // py: empires-server.py save_savegame (POST /save-editor with "restore<i>")
    /** Restores backup i (0 = the newest). */
    public static void restoreBackup(int index) {
        Object saveGame = Py.get(sess(), "backup");
        for (int i = 0; i < index; i++) saveGame = Py.get(saveGame, "backup");
        saveGame = Py.deepCopy(saveGame);
        SaveEngine.createBackup("Revert to backup \"" + formatBackupMessage(saveGame) + "\"");
        apply(saveGame);
        markSaved("edit");
    }

    private static void apply(Object saveGame) {
        PyDict s = sess();
        s.put("user_object", Py.get(saveGame, "user_object"));
        if (s.containsKey("profilePic") && Py.contains(saveGame, "profilePic")) s.put("profilePic", Py.get(saveGame, "profilePic"));
        // Python raises KeyError (HTTP 500) when one is missing; the editor keeps going instead
        s.put("quests", Py.get(saveGame, "quests", new PyList()));
        s.put("battle", Py.get(saveGame, "battle", null));
        s.put("fleets", Py.get(saveGame, "fleets", new PyDict()));
        s.put("population", Py.get(saveGame, "population", null));
        s.put("save_version", Py.get(saveGame, "save_version", null));
    }

    // py: empires-server.py more_money (/gazillionaire)
    public static void addEmpirePoints(long amount) {
        requireSave();
        SaveEngine.createBackup("gazillionaire cheat");
        PyDict player = (PyDict) Py.get(Py.get(Py.get(sess(), "user_object"), "userInfo"), "player");
        // the game stores EP as a 32-bit int
        player.put("cash", Math.min(Py.asLong(Py.add(Py.get(player, "cash", 0L), amount)), Server.MAX_GAME_INT));
        markSaved("gazillionaire");
    }

    // py: empires-server.py patch_user (/patch/<path>/int/<value>, /patch/<path>/string/<value>, ...)
    /** Sets session[path...] = value (path like "user_object/userInfo/world/resources/coins"). */
    public static void patch(String path, Object value) {
        requireSave();
        String[] parts = path.split("/");
        if (parts[0].equals("saved") || parts[0].equals("original_save_version")) return;
        SaveEngine.createBackup("patch");
        Object d = sess();
        for (int i = 0; i < parts.length - 1; i++) d = Py.get(d, parts[i]);
        Py.setItem(d, parts[parts.length - 1], value);
        markSaved("patch");
    }

    // py: empires-server.py unlock_quest
    public static void unlockQuest(String name) {
        requireSave();
        SaveEngine.createBackup("Unlocked quest " + name);
        PyList newQuests = new PyList();
        PyDict meta = new PyDict();
        QuestEngine.newQuestWithSequels(name, newQuests, meta, Boolean.TRUE);
        QuestEngine.mergeQuestProgress(newQuests, Py.get(sess(), "quests"), "session quest");
        markSaved("unlock");
    }

    // py: empires-server.py complete_quest
    public static void completeQuest(String name) {
        requireSave();
        SaveEngine.createBackup("Complete quest " + name);
        QuestEngine.handleQuestProgress(new PyDict(), QuestEngine.progressQuest(name));
        markSaved("complete");
    }

    // py: empires-server.py remove_quest
    public static void removeQuest(String name) {
        requireSave();
        SaveEngine.createBackup("Remove quest " + name);
        PyList kept = new PyList();
        for (Object e : (List<?>) Py.get(sess(), "quests")) if (!Py.eq(Py.get(e, "name"), name)) kept.add(e);
        sess().put("quests", kept);
        markSaved("remove");
    }
}
