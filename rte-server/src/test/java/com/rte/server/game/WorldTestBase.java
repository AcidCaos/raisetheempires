package com.rte.server.game;

import com.rte.server.py.*;

/** The "world" fixture of test/world_objects_test.py: a new player with an empty island and 1000 coins. */
abstract class WorldTestBase extends GameTestBase {
    static final String ARMY = "Warehouse Army 01", NAVY = "Warehouse Navy 01", AIR = "Warehouse Air 01";

    void setupWorld() {
        session.put("profilePic", "assets/game/GeneralAssetGroup_UI.swf/TheVille_50.png");
        session.put("user_object", Server.initUser());
        session.put("quests", new PyList());
        world().put("objects", new PyList());
        resources().put("coins", 1000L);
    }

    PyDict resources() { return (PyDict) world().get("resources"); }

    PyDict items() { return (PyDict) get(player(), "inventory", "items"); }

    PyList objects() { return (PyList) world().get("objects"); }

    PyDict object(long id, String itemName, String position, String state) {
        PyDict o = Py.dict("id", id, "itemName", itemName, "position", position, "referenceItem", null, "state", state);
        objects().add(o);
        return o;
    }

    PyDict action(String step, long id, String itemName, String position, Object... params) {
        return (PyDict) Server.performWorldResponse(Py.list(step,
                Py.dict("id", id, "itemName", itemName, "position", position), Py.list(params)));
    }

    PyList ids() {
        PyList out = new PyList();
        for (Object o : objects()) out.add(Py.get(o, "id"));
        return out;
    }

    PyDict quests() {
        PyDict out = new PyDict();
        for (Object q : (PyList) session.get("quests")) out.put(Py.get(q, "name"), Py.get(q, "complete"));
        return out;
    }

    static PyDict openQuest(Object name) {
        return Py.dict("name", name, "complete", false, "expired", false, "progress", Py.list(0L), "completedTasks", 0L);
    }
}
