package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.py.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

import static com.rte.server.game.SettingsUtil.*;

/**
 * Port of game_settings.py.
 *
 * <p>Globals ({@link #gameSettings}, {@link #initialIsland}, {@link #allies}, ...) are loaded by
 * {@link #init()}, which runs from the class's static initialiser, i.e. lazily on first use of this class.
 * {@code Ctx.gameDir} must therefore be set before the class is first touched. Tests may call
 * {@code init()} again after changing {@code Ctx.gameDir} (it also rebuilds all lookup indices).
 * Data files are resolved through {@link ModFiles} (enabled plain-file mods override the base file).
 *
 * <p>Python scans {@code items} on every lookup; here lookups use hash indices built once. Semantics are kept:
 * lookup_item_by_name/code require exactly one match (ValueError otherwise, e.g. for the duplicated names in the
 * data), the list-returning lookups return fresh lists in the original order.
 * All print() debug output of the Python module is dropped.
 */
public final class GameSettings {
    private GameSettings() {}

    /** py global: game_settings_path */
    public static Object gameSettingsPath;
    /** py global: initial_island_path */
    public static Object initialIslandPath;
    /** py global: cached_urls */
    public static Object cachedUrls = new PyList();
    /** py global: game_settings */
    public static Object gameSettings;
    /** py global: initial_island */
    public static Object initialIsland;
    /** py global: allies (str(uid) -> island dict) */
    public static Object allies;

    /** (Re)load all globals from Ctx.gameDir. */
    public static synchronized void init() {
        gameSettingsPath = new File(Ctx.gameDir, "gamesettings-converted.json").getPath();
        initialIslandPath = new File(Ctx.gameDir, "allies/initial-island.json").getPath();
        cachedUrls = new PyList();
        urlPngs = null;
        indices.clear();
        gameSettings = readJson(ModFiles.resolve("gamesettings-converted.json"));
        initialIsland = readJson(ModFiles.resolve("allies/initial-island.json"));
        PyDict al = new PyDict();
        File dir = new File(Ctx.gameDir, "allies");
        walk(dir, al);
        allies = al;
    }

    static Object readJson(String path) {
        try {
            return Json.parse(Files.readAllBytes(new File(path).toPath()));
        } catch (java.io.IOException e) {
            throw new PyException("FileNotFoundError", path);
        }
    }

    // os.walk(top-down) of allies/ ; files whose name contains 'island.json' and != initial-island.json
    private static void walk(File dir, PyDict out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        Arrays.sort(fs, Comparator.comparing(File::getName));
        List<File> dirs = new ArrayList<>();
        for (File f : fs) {
            if (f.isDirectory()) { dirs.add(f); continue; }
            String n = f.getName();
            if (n.contains("island.json") && !n.equals("initial-island.json")) {
                Object e = readJson(f.getPath());
                Object info = Py.get(e, "info");
                Object uid = Py.truthy(info) ? Py.get(info, "uid") : Py.get(Py.get(e, "friend"), "uid");
                out.put(Py.str(uid), e);
            }
        }
        for (File d : dirs) walk(d, out);
    }

    // py: game_settings.py:28 read_games_settings
    public static Object readGamesSettings() { return readJson(new File(Ctx.gameDir, "gamesettings-converted.json").getPath()); }
    // py: game_settings.py:33 read_initial_island
    public static Object readInitialIsland() { return readJson(new File(Ctx.gameDir, "allies/initial-island.json").getPath()); }

    // ------------------------------------------------------------------ indices
    /** Hash index of list-of-dicts by one field. Only used when every value of that field is a String. */
    private static final class Idx {
        final Object list;
        final String field;
        final HashMap<String, PyList> map = new HashMap<>();
        boolean ok = true;
        Idx(Object list, String field) {
            this.list = list;
            this.field = field;
            if (!(list instanceof List)) { ok = false; return; }
            for (Object e : (List<?>) list) {
                Object v = e instanceof Map && ((Map<?, ?>) e).containsKey(field) ? ((Map<?, ?>) e).get(field) : NONE;
                if (!(v instanceof String)) { ok = false; map.clear(); return; }
                map.computeIfAbsent((String) v, k -> new PyList()).add(e);
            }
        }
        private static final Object NONE = new Object();
        /** [e for e in list if e[field] == key] */
        PyList matches(Object key) {
            if (ok) {
                if (!(key instanceof String)) return new PyList();
                PyList r = map.get(key);
                return r == null ? new PyList() : r;
            }
            PyList r = new PyList();
            for (Object e : iter(list)) if (Py.eq(Py.get(e, field), key)) r.add(e);
            return r;
        }
        /** [x] = [e for e in list if e[field] == key] */
        Object unique(Object key) {
            PyList m = matches(key);
            if (m.size() != 1) throw unpackError(m.size());
            return m.get(0);
        }
    }

    private static final Map<String, Object> indices = new HashMap<>();

    @SuppressWarnings("unchecked")
    private static synchronized <T> T cachedOf(String name, java.util.function.Supplier<T> mk) {
        Object o = indices.get(name);
        if (o == null) { o = mk.get(); indices.put(name, o); }
        return (T) o;
    }

    private static Object settings() { return Py.get(gameSettings, "settings"); }
    private static Object itemList() { return Py.get(Py.get(settings(), "items"), "item"); }

    private static Idx itemsByName() { return cachedOf("item:-name", () -> new Idx(itemList(), "-name")); }
    private static Idx itemsByCode() { return cachedOf("item:-code", () -> new Idx(itemList(), "-code")); }
    private static Idx itemsByType() { return cachedOf("item:-type", () -> new Idx(itemList(), "-type")); }

    // ------------------------------------------------------------------ lookups
    // py: game_settings.py:61 lookup_item_by_name
    public static Object lookupItemByName(Object itemName) { return itemsByName().unique(itemName); }

    // py: game_settings.py:70 lookup_item_by_code
    public static Object lookupItemByCode(Object code) { return itemsByCode().unique(code); }

    // py: game_settings.py:79 lookup_reference_item
    public static Object lookupReferenceItem(Object curObject) {
        if (Py.truthy(curObject) && Py.contains(curObject, "referenceItem") && Py.truthy(Py.get(curObject, "referenceItem")))
            return lookupItemByCode(splitAt(Py.get(curObject, "referenceItem"), ':', 0));
        return null;
    }

    // py: game_settings.py:83 lookup_items_with_workers_yield
    public static Object lookupItemsWithWorkersYield() { return new PyList(workersYieldItems()); }

    private static PyList workersYieldItems() {
        return cachedOf("workersYield", () -> {
            PyList r = new PyList();
            for (Object e : iter(itemList()))
                if (Py.contains(e, "yield") && Py.contains(Py.get(e, "yield"), "-workers")) r.add(e);
            return r;
        });
    }

    // py: game_settings.py:88 lookup_items_by_type
    public static Object lookupItemsByType(Object type) { return new PyList(itemsByType().matches(type)); }

    // py: game_settings.py:93 lookup_items_by_type_and_subtype
    public static Object lookupItemsByTypeAndSubtype(Object type, Object subtype) {
        PyList r = new PyList();
        for (Object e : itemsByType().matches(type))
            if (Py.eq(Py.get(e, "-subtype", null), subtype)) r.add(e);
        return r;
    }

    // py: game_settings.py:98 lookup_items_by_unit_class
    public static Object lookupItemsByUnitClass(Object unitClass) {
        Map<Object, PyList> m = cachedOf("unitClass", () -> {
            Map<Object, PyList> mm = new HashMap<>();
            for (Object e : iter(itemList())) {
                Object v = Py.get(e, "-unitClass", null);
                if (v != null && !(v instanceof String)) return null;   // exotic data: fall back to scan
                mm.computeIfAbsent(v, k -> new PyList()).add(e);
            }
            return mm;
        });
        if (m == null) {
            PyList r = new PyList();
            for (Object e : iter(itemList())) if (Py.eq(Py.get(e, "-unitClass", null), unitClass)) r.add(e);
            return r;
        }
        if (unitClass != null && !(unitClass instanceof String)) return new PyList();
        PyList r = m.get(unitClass);
        return r == null ? new PyList() : new PyList(r);
    }

    // py: game_settings.py:103 lookup_yield
    public static Object lookupYield() {
        Map<Object, Long> yields = cachedOf("yields", () -> {
            Map<Object, Long> y = new HashMap<>();
            for (Object e : workersYieldItems()) y.put(Py.get(e, "-name"), Py.asLong(Py.get(Py.get(e, "yield"), "-workers")));
            return y;
        });
        long sum = 0;
        for (Object e : iter(Py.get(Py.get(Py.get(Py.get(Ctx.session(), "user_object"), "userInfo"), "world"), "objects"))) {
            Object n = Py.get(e, "itemName");
            Long y = yields.get(n);
            if (y != null) sum += y;
        }
        return sum;
    }

    // py: game_settings.py:108 lookup_visitor_reward
    public static Object lookupVisitorReward(Object rewardName) {
        Idx ix = cachedOf("visitorRewards", () -> new Idx(Py.get(Py.get(settings(), "visitorRewards"), "reward"), "-name"));
        return ix.unique(rewardName);
    }

    // py: game_settings.py:112 randomReward  (returns tuple (item, count, type))
    public static Object randomReward(Object itemName) {
        Object casino = settings();
        Object givenItem = itemName;
        PyList itemList = new PyList(), weightList = new PyList(), ammount = new PyList(), rewardstypes = new PyList();
        Object rewards = Py.get(Py.get(casino, "casino"), "rewards");
        for (Object building : iter(rewards)) Py.get(building, "-item");
        PyList rewardList = new PyList();
        for (Object e : iter(rewards)) if (Py.eq(Py.get(e, "-item"), givenItem)) rewardList.add(e);
        Object rl = Py.get(Py.getItem(rewardList, 0), "reward");
        long n = Py.len(rl);
        for (long item = 0; item < n; item++) {
            Object r = Py.get(rl, item);
            if (!Py.eq(Py.get(r, "-type", null), "item") && Py.get(r, "-item", null) == null)
                itemList.add(Py.get(r, "-type", null));
            if (Py.get(r, "-item", null) != null && Py.eq(Py.get(r, "-type", null), "item"))
                itemList.add(Py.get(r, "-item", null));
            weightList.add(Py.get(r, "-weight", null));
            ammount.add(Py.get(r, "-count", null));
            rewardstypes.add(Py.get(r, "-type", null));
        }
        PyList w = new PyList(), am = new PyList();
        for (Object o : weightList) w.add(Py.asLong(o));
        for (Object o : ammount) am.add(Py.asLong(o));
        String finelitem = Py.str(PyRandom.global().choices(itemList, (List<Number>) (List<?>) w, 1).get(0));
        int idx = -1;
        for (int i = 0; i < itemList.size(); i++) if (Py.eq(itemList.get(i), finelitem)) { idx = i; break; }
        if (idx < 0) throw PyException.valueError(Py.repr(finelitem) + " is not in list");
        return Py.tuple(finelitem, am.get(idx), rewardstypes.get(idx));
    }

    // py: game_settings.py:151 lookup_state_machine
    public static Object lookupStateMachine(Object stateMachineName, Object customValues) {
        return lookupStateMachine(stateMachineName, customValues, null);
    }

    // py: game_settings.py:151 lookup_state_machine
    public static Object lookupStateMachine(Object stateMachineName, Object customValues, Object customReferenceValues) {
        if (customReferenceValues == null) customReferenceValues = new PyList();
        Object stateMachine = Py.deepCopy(lookupRawStateMachine(stateMachineName));
        PyDict replacements = new PyDict();
        for (Object e : iter(customValues)) replacements.put(Py.get(e, "-name"), Py.get(e, "-value"));
        PyDict referenceReplacements = new PyDict();
        for (Object e : iter(simpleList(customReferenceValues))) referenceReplacements.put(Py.get(e, "-name"), Py.get(e, "-value"));
        if (!referenceReplacements.isEmpty()) {
            PyDict merged = new PyDict(replacements);
            merged.putAll(referenceReplacements);
            replacements = merged;
        }
        replDict(stateMachine, replacements);
        return stateMachine;
    }

    // py: game_settings.py:167 lookup_raw_state_machine
    public static Object lookupRawStateMachine(Object stateMachineName) {
        Idx ix = cachedOf("stateMachines", () -> new Idx(Py.get(Py.get(settings(), "stateMachines"), "stateMachine"), "-name"));
        return ix.unique(stateMachineName);
    }

    // py: game_settings.py:175 lookup_crew_template
    public static Object lookupCrewTemplate(Object buildingName) {
        Object item = lookupItemByName(buildingName);
        Object crewTemplateName = Py.get(item, "-crewTemplate");
        Idx ix = cachedOf("crewTemplates", () -> new Idx(Py.get(Py.get(settings(), "crewTemplates"), "crewTemplate"), "-crew"));
        return Py.getItem(ix.matches(crewTemplateName), 0);
    }

    // py: game_settings.py:180 repl_dict
    @SuppressWarnings("unchecked")
    public static Object replDict(Object d, Object replacements) {
        if (!(d instanceof Map)) throw new PyException("AttributeError", "'" + Py.typeName(d) + "' object has no attribute 'items'");
        Map<Object, Object> dm = (Map<Object, Object>) d;
        Map<Object, Object> rep = (Map<Object, Object>) replacements;
        for (Map.Entry<Object, Object> en : dm.entrySet()) {
            Object k = en.getKey(), v = en.getValue();
            if (v instanceof Map) {
                replDict(v, replacements);
            } else if (v instanceof List) {
                for (Object e : (List<Object>) v) replDict(e, replacements);
            } else {
                if (!(v instanceof String))
                    throw PyException.typeError("argument of type '" + Py.typeName(v) + "' is not iterable");
                String sv = (String) v;
                if (sv.contains("$")) {
                    String cur = sv;
                    for (Map.Entry<Object, Object> r : rep.entrySet())
                        cur = cur.replace((String) r.getKey(), (String) r.getValue());
                    en.setValue(cur);
                    if (sv.contains(":")) {
                        int c = cur.indexOf(':');
                        String parts1 = c < 0 ? null : cur.substring(c + 1);
                        // d[k].split(':', 1)[1 if "$" in d[k] else 0]
                        if (cur.contains("$")) {
                            if (parts1 == null) throw PyException.indexError("list index out of range");
                            en.setValue(parts1);
                        } else {
                            en.setValue(c < 0 ? cur : cur.substring(0, c));
                        }
                    }
                }
            }
        }
        return null;
    }

    // py: game_settings.py:198 lookup_wave
    public static Object lookupWave(Object setName, Object waveIndex) {
        PyList sets = new PyList();
        for (Object e : iter(Py.get(Py.get(settings(), "survivalModeSets"), "set")))
            if (Py.eq(Py.get(e, "-name", null), setName)) sets.add(e);
        if (sets.size() != 1) throw unpackError(sets.size());
        Object waveSet = sets.get(0);
        String wi = Py.str(waveIndex);
        PyList waves = new PyList();
        for (Object e : iter(Py.get(waveSet, "wave")))
            if (Py.eq(Py.get(e, "-index", null), wi)) waves.add(e);
        if (waves.size() != 1) throw unpackError(waves.size());
        return waves.get(0);
    }

    // py: game_settings.py:204 replenish_energy
    public static Object replenishEnergy() {
        Object player = Py.get(Py.get(Ctx.session(), "user_object"), "userInfo");
        player = Py.get(player, "player");
        Object currentEnergyMax = max(Py.get(player, "energy"), Py.get(player, "energyMax"));
        double now = Clock.toTimestamp(Clock.now());
        Object energyReplenished = Py.floordiv(Py.sub(now, Py.get(player, "lastEnergyCheck")), 300L);
        Py.setItem(player, "energy", min(Py.add(Py.get(player, "energy"), energyReplenished), currentEnergyMax));
        Py.setItem(player, "lastEnergyCheck",
                Py.sub(now, Py.mod(Py.add(Py.sub(now, Py.get(player, "lastEnergyCheck")), 1L), 300L)));
        return null;
    }

    private static Object expansionsData() {
        return Py.get(Py.get(Py.get(Py.get(Py.get(Ctx.session(), "user_object"), "userInfo"), "player"), "expansions"), "data");
    }

    // py: game_settings.py:216 unlock_expansion
    public static Object unlockExpansion(Object index) {
        Object expansions = expansionsData();
        long idx = Py.asLong(index);
        long i = idx >> 5;
        long e = idx - (i << 5);
        Py.setItem(expansions, i, Py.asLong(Py.getItem(expansions, i)) | (1L << e));
        return null;
    }

    // py: game_settings.py:225 relock_expansion
    public static Object relockExpansion(Object index) {
        Object expansions = expansionsData();
        long idx = Py.asLong(index);
        long i = idx >> 5;
        long e = idx - (i << 5);
        Py.setItem(expansions, i, Py.asLong(Py.getItem(expansions, i)) & ~(1L << e));
        return null;
    }

    private static PyList urlPngs;

    // py: game_settings.py:233 random_image
    // NOTE: Python picks from list(set(...)), whose order depends on string hash randomisation; here the
    // distinct urls are kept in first-occurrence order.
    public static Object randomImage() {
        if (urlPngs == null) {
            LinkedHashSet<Object> s = new LinkedHashSet<>();
            for (Object u : iter(fetchUrls())) {
                if (!(u instanceof String)) throw new PyException("AttributeError", "'" + Py.typeName(u) + "' object has no attribute 'endswith'");
                if (((String) u).endsWith(".png")) s.add(u);
            }
            urlPngs = new PyList(s);
        }
        return PyRandom.global().choice(urlPngs);
    }

    // py: game_settings.py:236 fetch_urls
    public static Object fetchUrls() {
        if (!Py.truthy(cachedUrls)) cachedUrls = fetchUrlDict(gameSettings);
        return cachedUrls;
    }

    // py: game_settings.py:242 fetch_url_dict
    public static Object fetchUrlDict(Object d) {
        PyList urls = new PyList();
        Map<?, ?> m = (Map<?, ?>) d;
        for (Map.Entry<?, ?> e : m.entrySet()) if ("-url".equals(e.getKey())) urls.add(e.getValue());
        for (Map.Entry<?, ?> e : m.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map) urls.addAll((List<?>) fetchUrlDict(v));
            else if (v instanceof List) urls.addAll((List<?>) fetchUrlList(v));
        }
        return urls;
    }

    // py: game_settings.py:252 fetch_url_list
    public static Object fetchUrlList(Object l) {
        PyList urls = new PyList();
        for (Object v : (List<?>) l) {
            if (v instanceof Map) urls.addAll((List<?>) fetchUrlDict(v));
            else if (v instanceof List) urls.addAll((List<?>) fetchUrlList(v));
        }
        return urls;
    }

    // py: game_settings.py:263 simple_list
    // py: game_settings.py sell_price
    /** Coins for selling an object, as the client works it out (GameItem.sellPrice). */
    public static long sellPrice(Object item) {
        Object cost = Py.get(item, "cost", null);
        if (!Py.truthy(cost)) return 0;
        Object s = Py.get(settings(), "gamesettings");
        long coins = (long) Py.asDouble(Py.get(cost, "-coins", 0L)), cash = (long) Py.asDouble(Py.get(cost, "-cash", 0L));
        if (coins > 0) return (long) Math.floor(coins * Py.asDouble(Py.get(s, "-sellBackRatio")));
        return cash > 0 ? (long) Math.floor(cash * Py.asDouble(Py.get(s, "-cashCoinsBackRatio"))) : 0;
    }

    public static Object simpleList(Object rawList) { return SettingsUtil.simpleList(rawList); }

    private static final long[] CRC_TABLE = new long[256];
    static {
        for (int i = 0; i < 256; i++) {
            long crc = i;
            for (int k = 0; k < 8; k++) crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xD800000000000000L : crc >>> 1;
            CRC_TABLE[i] = crc;
        }
    }

    /** libscrc.iso: CRC-64/ISO (init and xorout all ones, reflected, poly 0xD800000000000000). Unsigned result in a long. */
    static long crc64Iso(byte[] data) {
        long crc = -1L;
        for (byte b : data) crc = CRC_TABLE[(int) ((crc ^ b) & 0xff)] ^ (crc >>> 8);
        return crc ^ -1L;
    }

    // py: game_settings.py:267 get_zid
    public static Object getZid() {
        return Long.divideUnsigned(crc64Iso(Ctx.sid().getBytes(StandardCharsets.UTF_8)), 2048L);
    }

    // py: game_settings.py:271 get_sessions_friends
    public static Object getSessionsFriends(Object saves) {
        PyList response = new PyList();
        if (Py.truthy(saves)) {
            for (Object save : iter(saves)) {
                if (!Py.truthy(SaveEngine.validateSave(save))) continue;
                Object player = Py.get(Py.get(Py.get(save, "user_object"), "userInfo"), "player");
                if (!(Py.ge(Py.get(player, "level"), -6L))) continue;
                Object worldName = Py.get(Py.get(Py.get(save, "user_object"), "userInfo"), "worldName");
                Object pp = Py.contains(save, "profilePic") && Py.get(save, "profilePic") != null ? Py.get(save, "profilePic") : "blank.png";
                String portrait = "img/avatars/" + Py.str(pp);
                PyDict item = new PyDict();
                item.put("zid", Py.get(player, "uid"));
                item.put("uid", Py.get(player, "uid"));
                item.put("first_name", worldName);
                item.put("name", worldName);
                item.put("sex", "F");
                item.put("portrait", portrait);
                item.put("pic", "");
                item.put("pic_square", "");
                response.add(item);
            }
            for (Object item : response) {
                Py.setItem(item, "pic", Py.get(item, "portrait"));
                Py.setItem(item, "pic_square", Py.get(item, "portrait"));
            }
        }
        return response;
    }

    // py: game_settings.py:291 get_sessions_id
    public static Object getSessionsId(Object saves) {
        PyList response = new PyList();
        if (Py.truthy(saves)) {
            for (Object save : iter(saves)) {
                if (!Py.truthy(SaveEngine.validateSave(save))) continue;
                Object player = Py.get(Py.get(Py.get(save, "user_object"), "userInfo"), "player");
                if (Py.ge(Py.get(player, "level"), -6L)) response.add(Py.get(player, "uid"));
            }
        }
        return response;
    }

    // must stay last: all static fields above have to be initialised before init() runs
    static {
        init();
    }
}
