package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.io.File;
import java.util.*;

import static com.rte.server.game.SettingsUtil.*;

/**
 * Port of quest_settings.py. Globals are loaded by {@link #init()} from the static initialiser (lazily on first
 * use of the class; {@code Ctx.gameDir} must be set by then). Call {@code init()} again to reload.
 * All print() output of the Python module is dropped.
 */
public final class QuestSettings {
    private QuestSettings() {}

    /** py global: quest_settings_path */
    public static Object questSettingsPath;
    /** py global: quest_settings */
    public static Object questSettings;
    /** py global: sequels  (quest name -> list of sequel quest names) */
    public static Object sequels;
    /** py global: prequels (quest name -> list of prequel quest names; debut quests map to []) */
    public static Object prequels;
    /** py global: debut_quests */
    public static Object debutQuests;
    /** py global: language_strings (dict, shared instance with LanguageSettings) */
    public static Object languageStrings;
    /** py global: quest_titles */
    public static Object questTitles;

    // py: quest_settings.py:8 read_quest_settings
    public static Object readQuestSettings() {
        return GameSettings.readJson(new File(Ctx.gameDir, "questsettings-converted.json").getPath());
    }

    // py: quest_settings.py:13 simple_list
    public static Object simpleList(Object rawList) { return SettingsUtil.simpleList(rawList); }

    /** (Re)load everything from Ctx.gameDir. */
    @SuppressWarnings("unchecked")
    public static synchronized void init() {
        questSettingsPath = new File(Ctx.gameDir, "questsettings-converted.json").getPath();
        questSettings = GameSettings.readJson(ModFiles.resolve("questsettings-converted.json"));
        Object quests = Py.get(Py.get(questSettings, "quests"), "quest");

        PyDict seq = new PyDict();
        for (Object q : iter(quests)) {
            PyList names = new PyList();
            for (Object s : iter(SettingsUtil.simpleList(Py.get(q, "sequels"))))
                for (Object t : iter(SettingsUtil.simpleList(Py.get(s, "sequel"))))
                    names.add(Py.get(t, "_name"));
            seq.put(Py.get(q, "_name"), names);
        }
        sequels = seq;

        PyDict pre = new PyDict();
        for (Map.Entry<Object, Object> e : seq.entrySet()) {
            Object k = e.getKey();
            for (Object v : (List<Object>) e.getValue()) {
                PyList l = new PyList();
                Object old = pre.get(v);
                if (old != null) l.addAll((List<Object>) old);
                l.add(k);
                pre.put(v, l);
            }
        }
        PyDict debut = new PyDict();
        for (Object g : seq.keySet()) if (!pre.containsKey(g)) debut.put(g, new PyList());
        debutQuests = debut;
        pre.putAll(debut);
        prequels = pre;

        PyDict ls = (PyDict) LanguageSettings.languageStrings();
        languageStrings = ls;
        PyDict titles = new PyDict();
        for (Object q : iter(quests)) {
            String title = splitLast(Py.get(q, "_title"));
            titles.put(Py.get(q, "_name"), Py.get(ls, title, "No title"));
        }
        questTitles = titles;
    }

    // s.split(":")[-1]
    private static String splitLast(Object o) {
        if (!(o instanceof String)) throw new PyException("AttributeError", "'" + Py.typeName(o) + "' object has no attribute 'split'");
        String s = (String) o;
        return s.substring(s.lastIndexOf(':') + 1);
    }

    static {
        init();
    }
}
