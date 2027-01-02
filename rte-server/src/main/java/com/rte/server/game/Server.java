package com.rte.server.game;

import com.rte.server.Ctx;
import com.rte.server.amf.AmfBody;
import com.rte.server.amf.AmfDecoder;
import com.rte.server.amf.AmfEncoder;
import com.rte.server.amf.AmfMessage;
import com.rte.server.py.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Port of empires-server.py. Gateway path (post_gateway + *_response handlers + session codec hooks) is ported;
 * Flask routes that only serve pages/files stay TodoPort (the HTTP layer handles them).
 * Module globals are initialised in the static block below.
 */
public final class Server {
    private Server() {}

    /** py global: version */
    public static Object version = "0.08a.2027_01_02";
    /** py global: release_date */
    public static Object releaseDate = "Saturday, 2 January 2027";
    /** py global: COMPRESS_MIMETYPES */
    public static Object COMPRESSMIMETYPES = Py.list("text/html", "text/css", "text/xml", "application/json", "application/javascript", "application/x-amf");
    /** py global: COMPRESS_LEVEL */
    public static Object COMPRESSLEVEL = 6L;
    /** py global: COMPRESS_MIN_SIZE */
    public static Object COMPRESSMINSIZE = 500L;
    /** py global: rand_seed_w (starting seeds) */
    public static Object randSeedW = 5445L;
    /** py global: rand_seed_z */
    public static Object randSeedZ = 844L;
    /** py global: compress */
    public static Object compress;
    /** py global: sess */
    public static Object sess;
    /** py global: ASSET_PATH_PREFIXES */
    public static Object ASSETPATHPREFIXES = Py.tuple("/img/", "/js/", "/css/", "/nullassets/", "/assets/", "/127.0.0.1", "/gameSettings.xml",
            "/changelog.txt", "/favicon.ico", "/files/empire-s.assets.zgncdn.com/assets/109338/ZGame");
    /** py class AssetSkippingSessionInterface(SessionInterface): HTTP layer */
    /** py global: start */
    public static Object start;
    /** py global: app_base_path */
    public static Object appBasePath;
    /** py global: app */
    public static Object app;
    /** py global: MIN_ADMIN_ID */
    public static Object MINADMINID = -1L;
    /** py global: STEELE_ID */
    public static Object STEELEID = -1L;
    /** py global: MAX_ADMIN_ID */
    public static Object MAXADMINID = 123L;
    /** py global: _original_init */
    public static Object _originalInit;


    // ------------------------------------------------------------------ helpers (no Python counterpart)

    /** Test hook: py: sleep(0.05) in user_response (client timing bugfix). */
    public static volatile long userResponseDelayMs = 50;

    private static Object norm(Object v) { return v instanceof Integer ? (Object) ((Integer) v).longValue() : v; }

    /** dict literal helper; Integer literals are widened to Long. */
    private static PyDict dict(Object... kv) {
        PyDict d = new PyDict();
        for (int i = 0; i < kv.length; i += 2) d.put(kv[i], norm(kv[i + 1]));
        return d;
    }

    private static PyList list(Object... items) {
        PyList l = new PyList();
        for (Object o : items) l.add(norm(o));
        return l;
    }

    private static PyDict S() { return Ctx.session(); }

    /** c[k1][k2]... (KeyError / IndexError like Python). */
    private static Object g(Object c, Object... keys) {
        Object o = c;
        for (Object k : keys) o = Py.get(o, norm(k));
        return o;
    }

    private static PyDict gd(Object c, Object... keys) { return (PyDict) g(c, keys); }

    private static PyList gl(Object c, Object... keys) { return (PyList) g(c, keys); }

    private static PyDict player() { return gd(S(), "user_object", "userInfo", "player"); }

    private static PyDict world() { return gd(S(), "user_object", "userInfo", "world"); }

    private static PyDict inventoryItems() { return gd(S(), "user_object", "userInfo", "player", "inventory", "items"); }

    private static PyDict meta0() { return dict("newPVE", 0L); }

    private static PyDict resp(Object meta, Object data) {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", data);
    }

    private static boolean in(Object x, Object... options) {
        for (Object o : options) if (Py.eq(x, o)) return true;
        return false;
    }

    private static boolean isStr(Object x, String s) { return s.equals(x); }

    private static Double nowTimestamp() {
        java.time.LocalDateTime t = Clock.now();
        long sec = t.atZone(java.time.ZoneId.systemDefault()).toEpochSecond();
        return sec + (t.getNano() / 1000) / 1e6;
    }

    @SuppressWarnings("unchecked")
    private static void del(Object container, Object key) {
        if (container instanceof Map) {
            Map<Object, Object> m = (Map<Object, Object>) container;
            if (!m.containsKey(key)) throw PyException.keyError(key);
            m.remove(key);
            return;
        }
        throw PyException.typeError("'" + Py.typeName(container) + "' object doesn't support item deletion");
    }

    /** py: [x] = list */
    private static Object unpack1(List<?> l) {
        if (l.size() == 1) return l.get(0);
        throw PyException.valueError(l.isEmpty() ? "not enough values to unpack (expected 1, got 0)"
                : "too many values to unpack (expected 1)");
    }

    private static List<?> allSaves() { return (List<?>) SaveEngine.getSaves(); }

    /** [save for save in get_saves() if str(save['user_object']["userInfo"]["player"]["uid"]) == str(uid)] */
    private static PyList savesByUid(Object uid) {
        PyList out = new PyList();
        String u = Py.str(uid);
        for (Object save : allSaves()) {
            if (Py.str(g(save, "user_object", "userInfo", "player", "uid")).equals(u)) out.add(save);
        }
        return out;
    }

    private static Collection<?> alliesValues() { return ((Map<?, ?>) GameSettings.allies).values(); }

    private static Object splitPart(Object s, String sep, int idx) {
        if (!(s instanceof String)) throw new PyException("AttributeError", "'" + Py.typeName(s) + "' object has no attribute 'split'");
        String[] parts = ((String) s).split(java.util.regex.Pattern.quote(sep), -1);
        return Py.getItem(PyList.of((Object[]) parts), idx);
    }

    private static String[] splitAll(Object s, String sep) {
        if (!(s instanceof String)) throw new PyException("AttributeError", "'" + Py.typeName(s) + "' object has no attribute 'split'");
        return ((String) s).split(java.util.regex.Pattern.quote(sep), -1);
    }

    private static PyList incompleteQuests() {
        PyList out = new PyList();
        for (Object e : (List<?>) Py.get(S(), "quests")) if (Py.eq(Py.get(e, "complete"), Boolean.FALSE)) out.add(e);
        return out;
    }

    // ------------------------------------------------------------------ allies / sessions

    // py: empires-server.py:209 get_allies_friend
    public static Object getAlliesFriend(Object saves) {
        PyList out = new PyList();
        for (Object ally : alliesValues()) {
            if (Py.contains(ally, "friend") && Py.truthy(Py.get(ally, "friend")) && Py.truthy(Py.get(ally, "neighbor")))
                out.add(Py.get(ally, "friend"));
        }
        return Py.add(out, GameSettings.getSessionsFriends(saves));
    }

    // py: empires-server.py:214 get_suggested_friends
    public static Object getSuggestedFriends() {
        PyList out = new PyList();
        for (Object ally : alliesValues()) {
            if (Py.contains(ally, "friend") && Py.truthy(Py.get(ally, "friend")) && !Py.truthy(Py.get(ally, "neighbor")))
                out.add(Py.get(ally, "friend"));
        }
        return out;
    }

    // py: empires-server.py:219 get_allies_id
    public static Object getAlliesId(Object saves) {
        PyList out = new PyList();
        for (Object ally : alliesValues()) {
            if (Py.contains(ally, "appFriendId") && Py.get(ally, "appFriendId") != null) out.add(Py.get(ally, "appFriendId"));
        }
        return Py.add(out, GameSettings.getSessionsId(saves));
    }

    // py: empires-server.py:224 get_allies_info
    public static Object getAlliesInfo() {
        PyList out = new PyList();
        for (Object ally : alliesValues()) {
            if (Py.truthy(Py.get(ally, "info")) && Py.truthy(Py.get(ally, "neighbor", null))) out.add(Py.get(ally, "info"));
        }
        return Py.add(out, getSessionsInfo(SaveEngine.getSaves()));
    }

    private static String profilePic(Object save) {
        Object pp = Py.contains(save, "profilePic") ? Py.get(save, "profilePic") : null;
        return (String) Py.add("img/avatars/", pp != null ? pp : "blank.png");
    }

    // py: empires-server.py:273 get_sessions_dropdown_info
    public static Object getSessionsDropdownInfo(Object saves) {
        PyList response = new PyList();
        if (Py.truthy(saves)) {
            for (Object save : (List<?>) saves) {
                if (!Py.truthy(SaveEngine.validateSave(save))) continue;
                response.add(dict(
                        "session_id", Py.get(save, "session_id"),
                        "uid", g(save, "user_object", "userInfo", "player", "uid"),
                        "world_name", g(save, "user_object", "userInfo", "worldName"),
                        "level", g(save, "user_object", "userInfo", "player", "level"),
                        "xp", g(save, "user_object", "userInfo", "player", "xp"),
                        "profilePic", profilePic(save)));
            }
        }
        return response;
    }

    // py: empires-server.py:287 get_sessions_info
    public static Object getSessionsInfo(Object saves) {
        PyList response = new PyList();
        if (Py.truthy(saves)) {
            for (Object save : (List<?>) saves) {
                if (!(Py.truthy(SaveEngine.validateSave(save))
                        && Py.ge(g(save, "user_object", "userInfo", "player", "level"), -6L))) continue;
                Object uo = Py.get(save, "user_object");
                PyDict pl = gd(uo, "userInfo", "player");
                Map<?, ?> invaders = (Map<?, ?>) g(uo, "pvp", "invaders");
                long occ = 0;
                for (Object k : invaders.keySet()) if (!Py.eq(k, "pve")) occ++;
                Object pvpInfo = null;
                String me = "u" + Py.str(GameSettings.getZid());
                for (Map.Entry<?, ?> e : invaders.entrySet()) {
                    if (Py.eq(e.getKey(), me)) { pvpInfo = e.getValue(); break; }
                }
                response.add(dict(
                        "uid", Py.get(pl, "uid"),
                        "resource", Py.get(pl, "playerResourceType"),
                        "coins", g(uo, "userInfo", "world", "resources", "coins"),
                        "xp", Py.get(pl, "xp"),
                        "level", Py.get(pl, "level"),
                        "socialXpGood", Py.get(pl, "socialXpGood"),
                        "socialLevelGood", Py.get(pl, "socialLevelGood"),
                        "socialXpBad", Py.get(pl, "socialXpBad"),
                        "socialLevelBad", Py.get(pl, "socialLevelBad"),
                        "profilePic", profilePic(save),
                        "dominanceRank", 1L,
                        "pvpNumOccupiers", occ,
                        "pvpNumOccupiersNotDefended", occ,
                        "pvpInfo", pvpInfo,
                        "pvpImmunityTimestamp", immunityEndOrNull(uo),   // the client only looks whether it is set
                        "PVPIsImmune", Immunity.immunityEnd(uo) != 0,
                        "tending", dict("actions", 3L)));
            }
        }
        return response;
    }

    private static Object immunityEndOrNull(Object userObject) {
        long end = Immunity.immunityEnd(userObject);
        return end != 0 ? (Object) end : null;
    }

    // ------------------------------------------------------------------ gateway

    /** The answer to each player's last batch, by session id: {batch key, answers}. When the client didn't get an answer
     *  (e.g. the connection dropped) it sends the same batch again, which must not be carried out a second time. */
    private static final Map<String, Object[]> LAST_ANSWERS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Ctx.g() key: seconds the HTTP layer waits before it sends the answer (after the save is unlocked). */
    public static final String ANSWER_DELAY = "answer_delay";

    // py: empires-server.py batch_key
    private static PyList batchKey(Object calls) {
        PyList key = new PyList();
        for (Object call : (List<?>) calls)
            key.add(list(Py.get(call, "sequence", null), Py.get(call, "stamp", null), Py.get(call, "functionName")));
        return key;
    }

    private static boolean hasCall(Object calls, String functionName) {
        for (Object call : (List<?>) calls) if (isStr(Py.get(call, "functionName"), functionName)) return true;
        return false;
    }

    // py: empires-server.py resent_batch_answer
    /** The saved answer if this batch is a resend (retry count > 0) of one that was already carried out, else null. */
    private static Object resentBatchAnswer(List<Object> body) {
        if (body.size() < 3 || !Py.truthy(body.get(2)) || Ctx.sid() == null) return null;
        Object[] last = LAST_ANSWERS.get(Ctx.sid());
        return last != null && Py.eq(last[0], batchKey(body.get(1))) ? last[1] : null;
    }

    // py: empires-server.py remember_batch_answer
    private static void rememberBatchAnswer(List<Object> body, Object answer) {
        if (Ctx.sid() == null) return;
        if (hasCall(body.get(1), "UserService.initUser"))
            LAST_ANSWERS.remove(Ctx.sid());   // loading the save twice does no harm, and the answer is the whole save
        else
            LAST_ANSWERS.put(Ctx.sid(), new Object[]{batchKey(body.get(1)), answer});
    }

    // py: empires-server.py encode_gateway_answer
    private static byte[] encodeGatewayAnswer(String endpoint, Object answer) {
        PyDict emsg = dict("serverTime", nowTimestamp(), "errorType", 0L, "data", answer);
        AmfMessage ev = new AmfMessage(0);
        ev.bodies.add(new AmfBody(endpoint + "/onResult", "null", emsg));
        return AmfEncoder.encode(ev);
    }

    // py: empires-server.py:810 _ruffle_fix_arrays
    @SuppressWarnings("unchecked")
    public static Object _ruffleFixArrays(Object o) {
        if (o instanceof Map) {
            Map<Object, Object> m = (Map<Object, Object>) o;
            for (Object k : new ArrayList<>(m.keySet())) m.put(k, _ruffleFixArrays(m.get(k)));
            if (!m.isEmpty()) {
                boolean allInt = true;
                for (Object k : m.keySet()) if (!(k instanceof Long || k instanceof Integer)) { allInt = false; break; }
                if (allInt) {
                    int n = m.size();
                    boolean seq = true;
                    for (int i = 0; i < n; i++) if (!m.containsKey((long) i)) { seq = false; break; }
                    if (seq) {
                        PyList l = new PyList();
                        for (int i = 0; i < n; i++) l.add(m.get((long) i));
                        return l;
                    }
                }
            }
            return o;
        }
        if (o instanceof List) {
            List<Object> l = (List<Object>) o;
            for (int i = 0; i < l.size(); i++) l.set(i, _ruffleFixArrays(l.get(i)));
            return o;
        }
        return o;
    }

    // py: empires-server.py:832 post_gateway   (Flask/Response wrapper removed: see postGateway(byte[]))
    public static Object postGateway() { throw new TodoPort("empires-server.py:post_gateway (use postGateway(byte[]))"); }

    /**
     * py: empires-server.py:832 post_gateway. Caller must have set {@link Ctx} (session + sid) and, for
     * reproducible output, Clock / PyRandom. May throw PyException (Python would answer HTTP 500).
     * Returns the AMF response body (mimetype application/x-amf).
     */
    public static byte[] postGateway(byte[] requestBody) {
        AmfMessage respMsg = AmfDecoder.decode(requestBody);
        PyList resps = new PyList();
        AmfBody body0 = respMsg.bodies.get(0);
        String endpoint = body0.response;   // pyamf envelope key ("/1")
        List<Object> bodyArgs = castList(body0.data);
        bodyArgs.set(1, _ruffleFixArrays(Py.get(bodyArgs, 1L)));
        Object resentAnswer = resentBatchAnswer(bodyArgs);
        if (resentAnswer != null) {
            System.out.println("Batch was already carried out, sending the same answer again");
            return encodeGatewayAnswer(endpoint, resentAnswer);
        }
        for (Object reqq : (List<?>) bodyArgs.get(1)) {
            Object fn = Py.get(reqq, "functionName");
            if (isStr(fn, "UserService.initUser")) {
                try {
                    resps.add(userResponse());
                } catch (SaveEngine.InvalidSaveException error) {
                    // py: print('Handling InvalidSaveException error:') -- nothing appended
                }
            } else if (isStr(fn, "WorldService.performAction")) {
                Object params = Py.get(reqq, "params");
                PyDict wr = (PyDict) performWorldResponse(params);
                resps.add(wr);
                // py: report_world_log(...) is socket.io logging only; its arguments are still evaluated
                Object p0 = Py.get(params, 0L);
                Object p1 = Py.get(params, 1L);
                Py.add(Py.add(Py.add(Py.add(p0, " id "), Py.str(Py.get(p1, "id"))), "@"), Py.get(p1, "position"));
                Py.get(wr, "data");
                Py.get(Py.get(wr, "metadata"), "QuestComponent", null);
                Py.get(Py.get(wr, "metadata"), "newPVE", null);
                Py.get(reqq, "sequence");
            } else {
                resps.add(dispatch(fn instanceof String ? (String) fn : "", reqq, endpoint));
            }
            if (!isStr(fn, "UserService.tutorialProgress") && !isStr(fn, "WorldService.performAction")) {
                // py: report_other_log(...) is logging only (reads req.sequence)
                Py.get(reqq, "sequence");
            }
        }

        if (Py.contains(S(), "user_object")) {
            keepSaveValuesInRange();
        }

        byte[] answer = encodeGatewayAnswer(endpoint, resps);
        rememberBatchAnswer(bodyArgs, resps);
        if (hasCall(bodyArgs.get(1), "MiniGameService.dropBomb"))
            Ctx.g().put(ANSWER_DELAY, Py.asDouble(Py.get(S(), "bomber_bomb_done_at", 0.0)) - nowTimestamp());
        return answer;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> castList(Object o) { return (List<Object>) o; }

    /** The if/elif chain of post_gateway for everything but initUser and performAction. */
    private static Object dispatch(String fn, Object reqq, String endpoint) {
        switch (fn) {
            case "DataServicesService.getRequestFriends": return friendResponse();
            case "PVPService.getUsersInvaderChallenges": return invaderResponse();
            case "ZlingshotService.presence": return zlingshotResponse();
            case "DataServicesService.getRecentPlayers": return recentResponse();
            case "DataServicesService.getFriendsInfo": return friendInfoResponse();
            case "UserService.tutorialProgress":
                return tutorialResponse(p(reqq, 0), Py.get(reqq, "sequence"), endpoint);
            case "DataServicesService.getSuggestedNeighbors": return neighborSuggestionResponse();
            case "UserService.setSeenFlag": return seenFlagResponse(p(reqq, 0));
            case "PVPService.createRandomFleetChallenge": return randomFleetChallengeResponse(p(reqq, 0));
            case "WorldService.spawnFleet": return BattleEngine.spawnFleet(p(reqq, 0));
            case "PVPService.loadChallenge": return loadChallengeResponse(p(reqq, 0));
            case "WorldService.resolveBattle":
                try {
                    return BattleEngine.battleCompleteResponse(p(reqq, 0));
                } catch (BattleEngine.StaleBattleReference error) {
                    return dummyResponse();   // py: Ignoring stale resolveBattle request
                }
            case "WorldService.genericString": return genericStringResponse(p(reqq, 0));
            case "UserService.streakBonus": return streakBonusResponse(p(reqq, 0));
            case "UserService.setWorldName": return worldNameResponse(p(reqq, 0));
            case "WorldService.updateRoads": return buyRoadResponse(p(reqq, 0));
            case "UserService.streamPublish": return streamPublishResponse(Py.get(reqq, "params"));
            case "WorldService.stopMayhemEvent": return stopMayhemResponse();
            case "UserService.saveOptions": return saveOptionsResponse(p(reqq, 0));
            case "WorldService.fullScreen": return fullScreenResponse();
            case "WorldService.viewZoom": return viewZoomResponse(Py.get(p(reqq, 0), "zoom", null));
            case "WorldService.loadWorld": return loadWorldResponse(Py.get(reqq, "params"));
            case "VisitorService.help": return tendAllyResponse(Py.get(reqq, "params"));
            case "WorldService.beginNextCampaign": return BattleEngine.nextCampaignResponse(p(reqq, 0));
            case "WorldService.addFleet": return addFleetResponse(p(reqq, 0));
            case "WorldService.assignConsumable":
                try {
                    return BattleEngine.assignConsumableResponse(p(reqq, 0));
                } catch (BattleEngine.StaleBattleReference error) {
                    return dummyResponse();   // py: Ignoring stale assignConsumable request
                }
            case "PVPService.acceptFriendRepel": return acceptFriendRepelResponse(p(reqq, 0));
            case "RequestService.partRequest": return partRequestResponse(Py.get(reqq, "params"));
            case "UserService.buyExpansion": return buyExpansionResponse(p(reqq, 0));
            case "UserService.buyItem": return buyItemResponse(p(reqq, 0));
            case "UserService.buyItems": return buyItemsResponse(p(reqq, 0));
            case "UserService.useItem": return useItemResponse(p(reqq, 0));
            case "UserService.purchaseContractUnlock": return purchaseContactUnlock(p(reqq, 0));
            case "UserService.purchaseEnergyRefill": return purchaseEnergyRefillResponse(p(reqq, 0));
            case "UserService.purchaseManaRefill": return purchaseManaRefillResponse();
            case "UserService.buyQuestTask": return buyQuestTaskResponse(p(reqq, 0));
            case "PVPService.cancelUnstartedChallenge": return cancelUnstartedChallengeResponse();
            case "WorldService.exitBattle": return exitBattleResponse(Py.truthy(Py.get(reqq, "params")) ? p(reqq, 0) : new PyDict());
            case "PVPService.getNeighborVisitChallenges": return neighborInvaderResponse(p(reqq, 0));
            case "PVPService.loadEnemyFleetForChallenge": return randomEnemyFleetChallengeResponse(p(reqq, 0));
            case "SurvivalModeService.loadSurvivalMode": return loadSurvivalModeResponse(p(reqq, 0));
            case "PVPService.occupationPlace": return occupationPlaceResponse(Py.get(reqq, "params"));
            case "PVPService.pillage": return pillageResponse(Py.get(reqq, "params"));
            case "PVPService.rejectFriendRepel": return rejectFriendRepelResponse(p(reqq, 0));
            case "RequestService.crewRequest": return crewRequestResponse(Py.get(reqq, "params"));
            case "PVPService.retrieveNeighborRepelChallenge": return neighborRepelChallengeResponse(Py.get(reqq, "params"));
            case "WorldService.moveRoad": return updateRoadsResponse(p(reqq, 0));
            case "WorldService.sellRoad": return sellRoadResponse(p(reqq, 0));
            case "UserService.setTitanName": return titanNameResponse(p(reqq, 0));
            case "PVPService.immunityStart": return immunityStartResponse();
            case "PVPService.immunityExtend": return immunityExtendResponse();
            case "WorldService.select": return selectResponse(p(reqq, 0));
            case "VisitorService.accept": return acceptTendAllyResponse(Py.get(reqq, "params"));
            case "VisitorService.decline": return declineTendAllyResponse(Py.get(reqq, "params"));
            case "MiniGameService.loadGame": return miniGameLoadResponse();
            case "MiniGameService.dropBomb": return miniGameDropBombResponse();
            case "MiniGameService.stop":
                return miniGameStopResponse(Py.truthy(Py.get(reqq, "params")) ? p(reqq, 0) : null);
            case "MiniGameService.buyMiniGameFuel": return miniGameBuyFuelResponse();
            default: return dummyResponse();   // every listed dummy branch and the final else
        }
    }

    /** reqq.params[i] */
    private static Object p(Object reqq, int i) { return Py.get(Py.get(reqq, "params"), (long) i); }

    // ------------------------------------------------------------------ user / init

    // py: empires-server.py:1281 init_user
    public static Object initUser() {
        // py: unit = "U01,,,," (unused)
        PyDict resources = dict(
            "energy", 25L,
            "coins", 5000L,
            "oil", 25L,
            "wood", 150L,
            "aluminum", 1000L,
            "copper", 0L,
            "gold", 0L,
            "iron", 0L,
            "uranium", 0L);
        PyDict user = dict(
            "userInfo", dict(
                "player", dict(
                    "uid", GameSettings.getZid(),
                    "lastTrackingTimestamp", 0L,
                    "viralSurfacing", dict(
                        "seen", list(),
                        "counts", dict()),
                    "crewNeighbors", list(),
                    "dm_band", null,
                    "dm_endTS", null,
                    "tutorialProgress", "",
                    "xp_multiplier", 1L,
                    "cp_static", 1L,
                    "lightningDeals", dict(),
                    "friendFlashSessionInfo", dict(),
                    "m_friendFlashEPBank", 1000L,
                    "playerResourceType", 3L,
                    "meetsCriteriaLowWalletOnly", Boolean.FALSE,
                    "newInstallExperiments", null,
                    "staticWorkers", 20L,
                    "staticWorkersCap", 100L,
                    "expansions", dict(
                        "data", list(0L, 0L, 0L, 0L, 805306368L, 6291456L, 49152L, 0L, 0L, 0L, 0L)),
                    "questTrees", dict(),
                    "questTreeUnlocks", dict(),
                    "questTreeData", dict(),
                    "starredQuests", list(),
                    "seenQuests", list(),
                    "megaseriesList", dict(),
                    "questGatesComplete", Boolean.FALSE,
                    "warpSeconds", 0L,
                    "worldGamesOver", 0L,
                    "lastLoginTimestamp", 0L,
                    "RUXStatus", Boolean.FALSE,
                    "RUXQuest", Boolean.FALSE,
                    "RUXDay", 0L,
                    "RUXInitShow", Boolean.FALSE,
                    "RUXDelta", 0L,
                    "MFSRewardPoints", 0L,
                    "MFSRewardClaimed", Boolean.FALSE,
                    "MFSRewardLap", 0L,
                    "mana", dict(
                        "value", 100L),
                    "cash", 15L,
                    "level", 1L,
                    "xp", 0L,
                    "numCashTransactions", 100L,
                    "cashPurchasedTotal", 1000L,
                    "transactionLog", list(),
                    "combatSpecialBits", null,
                    "promos", null,
                    "autopromo", null,
                    "motdMerchHistory", null,
                    "motdMerchUnlockHistory", null,
                    "lufCodes", null,
                    "lufEndDate", 0L,
                    "lufZRTData", null,
                    "lufCodesLevelUnlocked", null,
                    "miniGamePlayedTS", 0L,
                    "bomberFuel", 1000L,
                    "bombTierReached", 0L,
                    "miniGameRewardTier", 0L,
                    "miniGameRewards", list(),
                    "miniGameTotalFuel", 1500L,
                    "mgrsData", "",
                    "seenFlags", dict(),
                    "motdsViewed", list(),
                    "motdsAccepted", list(),
                    "m_mayhemEvents", null,
                    "bountyCenter", dict(
                        "lastActivated", 0L,
                        "bountyBonds", 0L),
                    "energizerRefill", 1000L,
                    "energiserEventFinished", Boolean.FALSE,
                    "energiserAnimationInitTime", 0L,
                    "energyDeduct", 0L,
                    "energizerMax", 1000L,
                    "energy", 25L,
                    "energyMax", 25L,
                    "unlimitedEnergyTS", 0L,
                    "unlimitedEnergyIndex", 0L,
                    "lastEnergyCheck", nowTimestamp(),
                    "ammo", 1234L,
                    "ammoMax", 2000L,
                    "options", dict(
                        "musicDisabled", Boolean.FALSE,
                        "sfxDisabled", Boolean.FALSE),
                    "socialLevelGood", 100L,
                    "socialXpGood", 10000L,
                    "socialLevelBad", 0L,
                    "socialXpBad", 0L,
                    "scrap", null,
                    "enableIdlePopup", Boolean.FALSE,
                    "enableInterPage", Boolean.FALSE,
                    "enableOnetimePopup", Boolean.FALSE,
                    "alliesUsed", null,
                    "storageData", dict(),
                    "inventory", dict(
                        "items", dict(
                            "B01", 20L)),
                    "neighborVisits", dict(),
                    "unlockedUnits", list(),
                    "unlockedItems", list(),
                    "unlockedContracts", list(),
                    "tags", dict(),
                    "consumableUsedByCode", null,
                    "treasureVaultOpenTS", 0L,
                    "watchToEarn", dict(
                        "dailyWatchCount", 0L,
                        "dailyWatchStartTime", 0L),
                    "userGroups", null,
                    "flashFeedTokens", null,
                    "lastSurvialModeToaster", 0L,
                    "clanStatus", null,
                    "allianceStorage", null,
                    "acceptedAllianceQuests", null,
                    "isCIP", Boolean.FALSE,
                    "acceptedGDP", Boolean.TRUE,
                    "acceptedTOS", Boolean.TRUE,
                    "fightMeter", dict(
                        "lastActivated", 0L,
                        "lastInitWeek", 0L,
                        "weekInitTarget", 0L),
                    "fightsPerDay", 1L,
                    "activeVirals", dict(),
                    "sequentialLogins", 1L,
                    "mechDailyRewardOffset", 0L,
                    "world", dict(
                        "deathMatch", null)),
                "worldName", "Rising Empire",
                "titanName", "Titan",
                "isCIP", Boolean.FALSE,
                "dominanceDefaultFleets", list(),
                "bookmarkReward", 0L,
                "iconCodes", null,
                "world", dict(
                    "fleets", list(),
                    "enemies", list(),
                    "globalFleetId", 0L,
                    "battleStatus", dict(),
                    "research", dict(),
                    "research2", dict(
                        "buildingTypesUpgraded", null,
                        "treesUnlocked", null),
                    "resourceOrder", list("aluminum", "copper", "gold", "iron", "uranium"),
                    "globalObjectId", 10000L,
                    "sizeX", 200L,
                    "sizeY", 200L,
                    "ownerId", 0L,
                    "randSeedW", randSeedW,
                    "randSeedZ", randSeedZ,
                    "unitDropData", dict(
                        "unclaimedUnits", list()),
                    "islands", 1L,
                    "roadData", Py.get(GameSettings.initialIsland, "roads"),
                    "objects", Py.get(GameSettings.initialIsland, "objects"),
                    "rewardRandSeedW", 484584L,
                    "rewardRandSeedZ", 7549L,
                    "ransomRandSeedW", 456647L,
                    "ransomRandSeedZ", 4546L,
                    "scrapRandSeedW", 5646L,
                    "scrapRandSeedZ", 3567L,
                    "resources", resources,
                    "campaign", dict(
                        "current", "camp001",
                        "active", dict(),
                        "mastery", dict()))),
            "neighbors", getAlliesInfo(),
            "unlockedResource", dict(
                "aluminum", 3L,
                "copper", 4L,
                "gold", 5L,
                "iron", 6L),
            "showBookmark", Boolean.TRUE,
            "firstDay", Boolean.TRUE,
            "survivalMode", null,
            "prisonerInfo", list(),
            "pvp", dict(
                "invaders", dict(
                    "pve", dict(
                        "quest", Boolean.TRUE)),
                "gpInv", null,
                "nAssists", null,
                "immunity", list(),
                "notifications", null,
                "pcCapturedNotify", null,
                "pcEscapedNotify", null),
            "autoFilledCrewBuildings", null,
            "numCrewNeighborsDirty", 0L,
            "ineligibleGiftRecipients", list(),
            "priceTestSettings", dict(),
            "buyBackSettings", dict(),
            "DEATHMATCH_FRAG_LIMITS", null,
            "DEATHMATCH_CACHE_TTL", null,
            "DEATHMATCH_OPP_COOLDOWN", null,
            "DEATHMATCH_STANDARD_REWARDS", null,
            "DEATHMATCH_GRAND_REWARDS", null,
            "DEATHMATCH_START_TIME", null,
            "DEATHMATCH_DURATION", null,
            "clansInfo", null,
            "immunityTimeVariant", 0L,
            "experiments", dict(
                "empire_combataicancritical", 2L,
                "empire_combat_damage", BattleEngine.COMBAT_DAMAGE_VARIANT,
                "empire_decorations_master", 2L,
                "empire_doober_pickup", 3L,
                "empires_consumable_2", 3L,
                "empire_research_shield_upgrade", 2L,
                "empires_support_units", 5L,
                "empire_buildable_zrig_master", 3L,
                "empire_request2_master", 2L,
                "empire_mfs_uili", 4L,
                "empire_survivalmode3_master", 3L,
                "empire_survivalMode_master", 2L,
                "empire_survivalmode_enhancements", 2L,
                "empire_mech_fight_master", 3L,
                "empire_mech_fight_gate_flat", 5L,
                "empire_mech_lab_master", 3L,
                "empire_titanresearch_master", 2L,
                "empire_tier_8", 4L,
                "empire_campv2_enabled", 2L,
                "empire_campaign_mastery", 2L,
                "empire_campaign_2_5", 3L,         // Molten Terror part II (islands D016-D031)
                "empire_depot_army_master", 3L,
                "empire_depot_navy_master", 3L,
                "empire_depot_air_master", 3L,
                "empire_bombingrun_master", 1L),   // Bombing Run mini-game (HUD button from level 8)
            "completedQuests", list(),
            "decorationsInfo", null,
            "treasureVaultHighlights", null,
            "crewSlotCostExperiment", 0L,
            "combatAllyGatingVarient", 0L,
            "cashOnLevelUpVarient", 0L,
            "immunityViralVarient", 0L,
            "autopublishFeedVarient", 0L,
            "autopublishFeedMessageVarient", 0L,
            "publishFeedPermissionVarient", 0L,
            "autopublishAllFeedVarient", 0L,
            "researchPartsVariantArmy", 0L,
            "researchPartsVariantNavy", 0L,
            "researchPartsVariantAir", 0L,
            "noIntroCineVariant", 2L,
            "energyRewardVariant_v2", 0L,
            "energyRewardVariant_v3", 0L,
            "allyTimeoutVariant", 0L,
            "speedUpViralVarient", 0L,
            "pricetestEarlyUnitUnlockVariant", 0L,
            "starterBundleVariant", 0L,
            "meetsCriteriaStarterPack", Boolean.FALSE,
            "energyRewardModVariant", 0L,
            "enhancedProgressBarVariant", 0L,
            "epSpendConfirmation", 0L,
            "leaderboardsVariant", 0L,
            "survivalModeMaster", 0L,
            "survivalModeContinueCost", 0L,
            "survivalModeCardAccess", 0L,
            "INTERSTITIAL_GIFTING_REWARDS", "",
            "FREE_GIFT_PARTS_BUILDING_DATA", "",
            "snid", 0L,
            "snuid", 0L,
            "visitorHelpRequests", dict(),
            "LE_DISCOUNT_SALE", 0L,
            "LOW_EP_POPUP", null,
            "COMBAT_NO_ENERGY", 0L,
            "COMBAT_DOUBLE_XP", 2L,
            "COMBAT_HALF_RANSOM", 1L,
            "overlaySurveyURL", null,
            "friendBarVarient", 0L,
            "requestTracker", dict(
                "giftRequestSent", dict(),
                "helpRequestSent", dict(),
                "crewRequestSent", dict(),
                "neighborRequestSent", dict(),
                "repelInvasionRequestSent", dict(),
                "allianceInviteRequestSent", dict()),
            "activeRequests", dict(
                "request_speedup", null,
                "request_buildingpart_send", null,
                "request_crew", null,
                "request_gift_request", null,
                "request_gift_send", null,
                "request_neighbor", null,
                "request_repel_invasion", null,
                "request_alliance_invite", null),
            "activeGiftRequests", list(),
            "activeHelpRequests", list(),
            "allPendingNeighbors", list(),
            "playerAsn", 1L,
            "questInitAsn", 1L,
            "partsGatherInitAsn", 1L,
            "blackmarketItems", null,
            "worldEvents", null,
            "FLASHFEED_EXPIRE_TIME", 0L,
            "FB_REQ_PERMS", "gdpr");

        return user;
    }

    // py: empires-server.py:1574 user_response
    public static Object userResponse() {
        PyDict session = S();
        PyList newQuests = new PyList();
        PyDict user;
        PyDict meta;
        if (Py.contains(session, "user_object")) {
            if (!Py.truthy(SaveEngine.validateSave(session))) throw new SaveEngine.InvalidSaveException(null);
            user = (PyDict) Py.get(session, "user_object");
            gd(user, "userInfo", "player").put("uid", GameSettings.getZid());
            // The client numbers new objects itself from here on: never hand out an id that is already taken
            PyDict world = gd(user, "userInfo", "world");
            Object maxId = Py.get(world, "globalObjectId", 0L);
            for (Object e : gl(world, "objects")) if (Py.gt(Py.asLong(Py.get(e, "id")), maxId)) maxId = Py.asLong(Py.get(e, "id"));
            world.put("globalObjectId", maxId);
            StateMachine.storeMissingTitanLabLevels();
            Py.get(session, "quests");   // py: qc = session['quests']
            user.put("neighbors", getAlliesInfo());
            meta = dict("newPVE", 0L, "QuestComponent", incompleteQuests());
        } else {
            user = (PyDict) Py.deepCopy(initUser());
            session.put("user_object", user);
            session.put("quests", new PyList());
            session.put("save_version", version);
            session.put("original_save_version", version);
            session.put("saved_on", nowTimestamp());
            meta = dict("newPVE", 0L, "QuestComponent", incompleteQuests());
            QuestEngine.newQuestWithSequels("Q0516", newQuests, meta);
        }

        GameSettings.replenishEnergy();
        keepSaveValuesInRange(); // also repairs saves that already went negative

        BattlePause.preparePausedBattlesForPageLoad(user); // paused battles (and their fleets) survive the page load
        session.put("battle", null);
        session.put("fleets", new PyDict());
        session.put("population", GameSettings.lookupYield());

        if (!Py.contains(session, "market")) session.put("market", new PyDict());
        g(session, "user_object", "experiments");
        gd(session, "user_object", "experiments").put("empire_combataicancritical", 2L);
        gd(session, "user_object", "experiments").put("empire_combat_damage", BattleEngine.COMBAT_DAMAGE_VARIANT); // tier-based damage
        // Molten Terror part II: island groups D016-D031 carry experiment="empire_campaign_2_5" and stay locked
        // ("This island will be available soon!") below variant 3 (ExperimentsManager.EXPERIMENT_CAMPAIGN_2_5_ENABLED_VARIANT)
        gd(session, "user_object", "experiments").put("empire_campaign_2_5", 3L);
        // Tier 8/9 units (Venom, ...): 52 items carry <requiredExperiment name="empire_tier_8" variants="3,4"/>; the
        // inventory hides them below variant 3 (ExperimentsManager.validateItem). Only new saves got it, so set it here
        gd(session, "user_object", "experiments").put("empire_tier_8", 4L);
        // Bombing Run mini-game: PromoMenuItemContainer shows its HUD button when this is exactly 1 (and level >= 8)
        gd(session, "user_object", "experiments").put("empire_bombingrun_master", 1L);
        Immunity.updateImmunity(Py.get(session, "user_object"));
        gd(session, "user_object", "experiments").putAll(Depots.depotExperiments()); // army, naval and air depots
        bomberPlayer(); // older saves get the mini-game fields and the prize-code key before initUser is sent
        session.remove("bomber_double_clicks");
        GameSettings.unlockExpansion(156L);
        GameSettings.unlockExpansion(157L);
        GameSettings.unlockExpansion(181L);
        GameSettings.unlockExpansion(182L);
        GameSettings.unlockExpansion(206L);
        GameSettings.unlockExpansion(207L);

        PyDict itemInventory = inventoryItems();
        if (Py.lt(Py.get(itemInventory, "B01", 0L), 20L)) itemInventory.put("B01", 20L);
        if (Py.lt(Py.get(itemInventory, "B05", 0L), 25L)) itemInventory.put("B05", 25L);
        if (Py.lt(Py.get(itemInventory, "B18", 0L), 25L)) itemInventory.put("B18", 25L);
        if (Py.lt(Py.get(itemInventory, "B04", 0L), 25L)) itemInventory.put("B04", 25L);
        if (Py.lt(Py.get(itemInventory, "B23", 0L), 25L)) itemInventory.put("B23", 25L);
        if (Py.lt(Py.get(itemInventory, "B17", 0L), 25L)) itemInventory.put("B17", 25L);

        Object mechLabInventoryReq = Py.get(player(), "xp");
        // Level 21 (1881 xp): Titan Lab in inventory, only once per session
        if (Py.gt(mechLabInventoryReq, 1880L)) {
            boolean any = false;
            for (Object i : gl(session, "user_object", "userInfo", "world", "objects")) {
                if (Py.eq(Py.get(i, "itemName"), "MechLab")) { any = true; break; }
            }
            if (!any) {
                if (Py.lt(Py.get(itemInventory, "TL01", 0L), 1L)) itemInventory.put("TL01", 1L);
            }
        }

        QuestEngine.handleQuestProgress(meta, QuestEngine.progressInventoryCount());
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressNeighborCount());
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressUpgradesCount());

        QuestEngine.activateUnlockedQuests(newQuests, meta);

        for (Object neighbor : (List<?>) Py.get(user, "neighbors")) {
            if (in(Py.get(neighbor, "uid"), MINADMINID, MAXADMINID)) {
                Py.setItem(neighbor, "level", Py.add(g(user, "userInfo", "player", "level"), 5L));
            }
        }

        if (!Py.eq(Py.get(session, "save_version", null), version) || Py.truthy(SaveMigration.is008aPreview(version))) {
            SaveMigration.migrate(meta, Py.get(session, "save_version", null), version);
        }

        if (userResponseDelayMs > 0) {
            try { Thread.sleep(userResponseDelayMs); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
        }

        QuestEngine.mergeQuestProgress(newQuests, Py.get(meta, "QuestComponent"), "output quest");
        QuestEngine.mergeQuestProgress(newQuests, Py.get(session, "quests"), "session quest");
        PyList reported = new PyList();
        for (Object q : gl(meta, "QuestComponent")) if (!isCompletedHiddenQuest(q)) reported.add(q);
        meta.put("QuestComponent", reported);
        PyList completed = new PyList();
        for (Object e : (List<?>) Py.get(session, "quests")) {
            if (Py.eq(Py.get(e, "complete"), Boolean.TRUE)) completed.add(Py.get(e, "name"));
        }
        user.put("completedQuests", completed);
        return dict("errorType", 0L, "userId", GameSettings.getZid(), "metadata", meta, "data", user);
    }

    // py: empires-server.py:1708 friend_response
    public static Object friendResponse() {
        String[] friendTypes = {"recommendedFriends", "zyngaFriends", "empireFriends", "sevenDayFriends", "fourteenDayFriends",
                "thirtyDayFriends", "payerFriends", "allFriends", "zyngaFriendsByEngagement", "empireFriendsByEngagement"};
        PyDict friend = new PyDict();
        for (String friendType : friendTypes) {
            PyList data = new PyList();
            for (Object ally : alliesValues()) {
                if (Py.truthy(Py.get(ally, "friend", null)) && Py.truthy(Py.get(ally, friendType, null))) data.add(Py.get(ally, "friend"));
            }
            friend.put(friendType, dict("data", data));
        }
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", friend);
    }

    // py: empires-server.py:1742 invader_response
    public static Object invaderResponse() {
        PyList data = new PyList();
        for (Object k : new ArrayList<>(gd(S(), "user_object", "pvp", "invaders").keySet())) {
            if (!Py.eq(k, "pve")) data.add(invaderEntry(Py.slice(k, 1L, null)));
        }
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", data);
    }

    // py: empires-server.py:1748 neighbor_invader_response
    public static Object neighborInvaderResponse(Object uid) {
        PyList saves = savesByUid(uid);
        PyList data = new PyList();
        if (!saves.isEmpty()) {
            for (Object k : gd(saves.get(0), "user_object", "pvp", "invaders").keySet()) {
                if (!Py.eq(k, "pve")) data.add(invaderEntry(Py.slice(k, 1L, null)));
            }
        }
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", data);
    }

    // py: empires-server.py:1761 neighbor_repel_challenge_response
    public static Object neighborRepelChallengeResponse(Object params) {
        Object save = unpack1(savesByUid(Py.get(params, 0L)));
        Object data = null;
        String want = "u" + Py.str(Py.get(params, 1L));
        for (Map.Entry<?, ?> e : gd(save, "user_object", "pvp", "invaders").entrySet()) {
            if (Py.eq(e.getKey(), want)) {
                data = invaderEntry(Py.add(Py.add(Py.slice(e.getKey(), 1L, null), "_"), Py.str(Py.get(params, 0L))));
                break;
            }
        }
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", data);
    }

    // py: empires-server.py:1770 accept_friend_repel_response
    public static Object acceptFriendRepelResponse(Object invaderUid) {
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
        del(gd(S(), "user_object", "pvp", "invaders"), Py.add("u", invaderUid));
        return r;
    }

    // py: empires-server.py:1778 reject_friend_repel_response
    public static Object rejectFriendRepelResponse(Object invaderUid) {
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
        del(gd(S(), "user_object", "pvp", "invaders", "u" + Py.str(invaderUid)), "dID");
        return r;
    }

    // py: empires-server.py:1786 cancel_unstarted_challenge_response
    public static Object cancelUnstartedChallengeResponse() {
        BattleEngine.cancelUnstartedInvasions();
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:1794 invader_entry
    public static Object invaderEntry(Object id) {
        return dict("state", 0L, "status", 0L, "pFID", "", "eFID", Py.add("fleet1_", id), "eID", id,
                "isAI", Boolean.FALSE, "isPVE", Boolean.FALSE, "isAssist", Boolean.FALSE);
    }

    // py: empires-server.py:1807 zlingshot_response
    public static Object zlingshotResponse() {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyDict());
    }

    // py: empires-server.py:1813 recent_response
    public static Object recentResponse() {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:1819 friend_info_response
    public static Object friendInfoResponse() {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", dict("nonAppFriends", new PyList()));
    }

    // py: empires-server.py:1826 tutorial_response
    public static Object tutorialResponse(Object step, Object sequence, Object endpoint) {
        PyDict meta = meta0();
        if (Py.eq(step, "tut_step_inviteFriendsEndPauseTutorial")) {
            QuestEngine.handleQuestProgress(meta, QuestEngine.progressNeighborCount());
        }
        QuestEngine.mergeQuestProgress(Py.contains(meta, "QuestComponent") ? Py.get(meta, "QuestComponent") : new PyList(),
                Py.get(S(), "quests"), "session quest");
        gd(S(), "user_object", "userInfo", "player").put("tutorialProgress", step);
        // py: report_tutorial_step(...) -> socket.io logging; describe_step() raises ValueError for unknown steps
        describeStep(step);
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    /** py: logger.describe_step: [descr] = [e for e in game_settings[...]['step'] if e['-id'] == step] */
    private static void describeStep(Object step) {
        Object gs = GameSettings.gameSettings;
        if (!(gs instanceof Map)) return;
        PyList found = new PyList();
        for (Object e : (List<?>) g(gs, "settings", "tutorial", "step")) {
            if (Py.eq(Py.get(e, "-id"), step)) found.add(e);
        }
        unpack1(found);
    }

    // ------------------------------------------------------------------ world actions

    private static PyDict filterCosts(Object costs, boolean notCash) {
        if (!(costs instanceof Map)) throw new PyException("AttributeError", "'" + Py.typeName(costs) + "' object has no attribute 'items'");
        PyDict out = new PyDict();
        for (Map.Entry<?, ?> e : ((Map<?, ?>) costs).entrySet()) {
            boolean isCash = "-cash".equals(e.getKey());
            if (notCash ? !isCash : isCash) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    // py: empires-server.py:1896 perform_world_response
    public static Object performWorldResponse(Object params) {
        Object step = Py.get(params, 0L);
        Object p1 = Py.get(params, 1L);
        Object suppliedId = Py.get(p1, "id");
        Object position = Py.get(p1, "position");
        Object itemName = Py.get(p1, "itemName");

        Object p2 = Py.get(params, 2L);
        boolean has2 = Py.len(p2) > 0;
        Object first = has2 ? Py.get(p2, 0L) : null;
        Object referenceItem = has2 ? Py.get(first, "referenceItem", null) : null;
        Object fromInventory = has2 ? Py.get(first, "isGift", null) : null;
        Object elapsed = has2 ? Py.get(first, "elapsed", null) : null;
        Object cancel = has2 ? Py.get(first, "cancel", null) : null;
        Object req2 = first;
        Object indexRef = first;

        Object id = suppliedId;
        PyDict world = world();
        if (Py.eq(step, "place")) {
            world.put("globalObjectId", Py.add(Py.get(world, "globalObjectId"), 1L));
            id = Py.get(world, "globalObjectId");
            gl(world, "objects").add(dict(
                    "id", id,
                    "itemName", itemName,
                    "position", position,
                    "referenceItem", referenceItem,
                    "state", 0L));
        }

        PyDict meta = meta0();
        if (Py.eq(step, "placeFromWarehouse")) {
            id = placeUnitFromDepot(itemName, position, req2 == null ? null : Py.get(req2, "warehouseIdNum", null), meta);
        }
        if (in(step, "setState", "clear", "move", "speedUp", "add", "list", "remove", "staffPosition")) {
            boolean anyObj = false;
            for (Object e : gl(world, "objects")) {
                if (Py.eq(Py.get(e, "id"), id)) { anyObj = true; break; }
            }
            if (!anyObj) {
                // py: client can refer to an object that is already gone; don't crash the request
                return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", dict("id", id));
            }
        }
        if (in(step, "place", "setState")) {
            StateMachine.clickNextState(Boolean.TRUE, id, meta, step, referenceItem, Boolean.FALSE, Boolean.FALSE, null,
                    Boolean.FALSE, null, cancel);
        }

        if (Py.eq(step, "setState")) {
            if (Py.get(SaveEngine.lookupObject(id), "referenceItem") == null && referenceItem != null) {
                Object refItem = GameSettings.lookupItemByCode(splitPart(referenceItem, ":", 0));
                if (Py.eq(itemName, "Mastery Factory 01") && Py.asLong(Py.get(refItem, "masteryTokenCost", "0")) > 0) {
                    PyDict inv = inventoryItems();
                    inv.put("VTK", Py.sub(Py.get(inv, "VTK"), Py.asLong(Py.get(refItem, "masteryTokenCost"))));
                } else {
                    Object costs = Py.get(refItem, "cost", new PyDict());   // depot upgrades have no cost, only parts
                    StateMachine.doCosts(filterCosts(costs, true));
                }
            }
            Object object = SaveEngine.lookupObject(id);
            Py.setItem(object, "referenceItem", Depots.isDepot(object) ? null : referenceItem);
        }

        if (Py.eq(step, "clear")) {
            gl(world, "objects").remove(SaveEngine.lookupObject(id));
        }

        if (Py.eq(step, "move")) {
            Py.setItem(SaveEngine.lookupObject(id), "position", position);
        }

        if (Py.eq(step, "place")) {
            if (!Py.truthy(fromInventory)) {
                Object costs = Py.get(GameSettings.lookupItemByName(itemName), "cost", null);
                if (Py.contains(GameSettings.lookupItemByName(itemName), "-unitClass")) {
                    StateMachine.doCosts(filterCosts(costs, false));
                } else {
                    StateMachine.doCosts(costs);
                }
            } else {
                Object item = GameSettings.lookupItemByName(itemName);
                PyDict itemInventory = inventoryItems();
                Object code = Py.get(item, "-code");
                if (Py.contains(itemInventory, code)) {
                    itemInventory.put(code, Py.sub(Py.get(itemInventory, code), 1L));
                    if (Py.le(Py.get(itemInventory, code), 0L)) del(itemInventory, code);
                }
            }
        }

        if (Py.eq(step, "speedUp")) {
            StateMachine.clickNextState(Boolean.FALSE, id, meta, step, referenceItem, Boolean.TRUE, Boolean.FALSE, null,
                    Boolean.FALSE, null, Boolean.TRUE);
        }

        if (Py.eq(step, "add") && Depots.isDepot(SaveEngine.lookupObject(id))) {
            if (Depots.storeUnit(SaveEngine.lookupObject(id), req2, StateMachine::doCosts))
                QuestEngine.handleQuestProgress(meta, QuestEngine.progressStoredUnits(GameSettings.lookupItemByName(itemName)));
        } else if (Py.eq(step, "add")) {
            Object market = SaveEngine.lookupObject(id);
            refundMarketOrder(market);
            placeMarketOrder(market, req2, meta);
        }

        PyDict result = dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", dict("id", id));
        if (Py.eq(step, "list")) {
            Object market = SaveEngine.lookupObject(id);
            result.put("data", list(market));
        }

        if (Py.eq(step, "remove")) {
            Object market = SaveEngine.lookupObject(id);
            result.put("data", list("success"));
            refundMarketOrder(market);
        }

        if (Py.eq(step, "sell")) {
            sellObject(id, position, itemName);
        }

        if (Py.eq(step, "staffPosition")) {
            Object crewTemplate = GameSettings.lookupCrewTemplate(itemName);
            long numSlots = Py.len(Py.get(crewTemplate, "position"));
            Object decoration = SaveEngine.lookupObject(id);
            Py.get(indexRef, "index");   // py: position_index = index_ref['index'] (unused, may raise)
            Object currentCrew = Py.get(decoration, "crewInfo", list());
            Object newCrew = Py.add(currentCrew, list("-1"));
            Py.setItem(decoration, "crewInfo", Py.slice(newCrew, null, numSlots));
        }

        if (Py.eq(step, "decoCrewBuyOnce")) {
            Object crewTemplate = GameSettings.lookupCrewTemplate(itemName);
            long numSlots = Py.len(Py.get(crewTemplate, "position"));
            Object decoration = SaveEngine.lookupObject(id);
            Py.setItem(decoration, "crewInfo", Py.mul(list("-1"), numSlots));
        }

        if (Py.eq(step, "randomRewards")) {
            Object itemInfo = GameSettings.randomReward(Py.get(GameSettings.lookupItemByName(itemName), "-code", 0L));
            Object itemCode = Py.get(itemInfo, 0L);
            Object itemAmount = Py.get(itemInfo, 1L);
            Object itemType = Py.get(itemInfo, 2L);
            PyDict data = (PyDict) result.get("data");
            PyDict inner = new PyDict();
            data.put("data", inner);
            inner.put("type", itemType);
            inner.put("item", itemCode);
            inner.put("count", itemAmount);
            if (Py.eq(itemType, "item")) {
                PyDict inv = inventoryItems();
                if (!Py.contains(inv, itemCode)) inv.put(itemCode, itemAmount);
                else inv.put(itemCode, Py.add(Py.get(inv, itemCode), itemAmount));
            } else if (Py.eq(itemType, "cash")) {
                PyDict pl = player();
                pl.put("cash", Py.add(Py.get(pl, "cash"), itemAmount));
            } else {
                PyDict res = gd(world, "resources");
                res.put("coins", Py.add(Py.get(res, "coins"), itemAmount));
            }
        }
        return result;
    }

    // py: empires-server.py place_unit_from_depot
    /** Takes a unit out of a depot and puts it on the island. The client numbered it like any newly placed object. */
    private static Object placeUnitFromDepot(Object itemName, Object position, Object depotId, Object meta) {
        PyDict world = world();
        world.put("globalObjectId", Py.add(Py.get(world, "globalObjectId"), 1L));
        Object id = Py.get(world, "globalObjectId");
        Object depot = Depots.depotById(depotId);
        if (depot == null || Depots.takeDepotUnit(Py.get(GameSettings.lookupItemByName(itemName), "-code"), depot) == null) {
            System.out.println("WARNING: " + itemName + " is not in depot " + depotId);
            return id;
        }
        gl(world, "objects").add(dict("id", id, "itemName", itemName, "position", position, "referenceItem", null, "state", 0L));
        StateMachine.clickNextState(Boolean.TRUE, id, meta, "placeFromWarehouse", null, Boolean.FALSE, Boolean.FALSE, null,
                Boolean.FALSE, null, null);
        return id;
    }

    // py: empires-server.py sell_object
    /** Removes the sold object from the island and pays for it. Several objects can share a position: cleared trees and
     *  rocks stay in the save (invisible, state 3), so the position alone could remove one of those instead. */
    private static void sellObject(Object id, Object position, Object itemName) {
        PyList objects = gl(world(), "objects");
        int byId = -1, byPosition = -1;
        for (int i = 0; i < objects.size(); i++) {
            Object e = objects.get(i);
            if (!Py.eq(Py.get(e, "itemName"), itemName)) continue;
            if (byId < 0 && Py.eq(Py.get(e, "id"), id)) byId = i;
            if (byPosition < 0 && Py.eq(Py.get(e, "position"), position)) byPosition = i;
        }
        int sold = byId >= 0 ? byId : byPosition;
        if (sold < 0) {
            System.out.println("WARNING: Object " + id + " " + itemName + " at " + position + " not found for sell. Ignoring.");
            return;
        }
        objects.remove(sold);
        addCoins(GameSettings.sellPrice(GameSettings.lookupItemByName(itemName)));
    }

    private static void addCoins(long coins) {
        PyDict resources = gd(world(), "resources");
        resources.put("coins", Py.add(Py.get(resources, "coins"), coins));
    }

    private static final String[] STANDARD_RESOURCES = {"coins", "oil", "wood", "aluminum", "copper", "gold", "iron", "uranium"};

    private static String standardResource(Object idx) {
        return (String) Py.getItem(PyList.of((Object[]) STANDARD_RESOURCES), Py.asLong(idx));
    }

    // py: empires-server.py:2063 refund_market_order
    public static Object refundMarketOrder(Object market) {
        PyDict resources = gd(world(), "resources");
        if (Py.eq(Py.get(market, "type", null), "resource")) {
            String r = standardResource(Py.get(market, "item"));
            resources.put(r, Py.add(Py.get(resources, r), Py.get(market, "units")));
        }
        Py.setItem(market, "type", null);
        Py.setItem(market, "item", null);
        Py.setItem(market, "units", null);
        return null;
    }

    // py: empires-server.py:2078 place_market_order
    public static Object placeMarketOrder(Object market, Object order, Object meta) {
        PyDict resources = gd(world(), "resources");
        if (Py.eq(Py.get(order, "type"), "resource")) {
            String r = standardResource(Py.get(order, "item"));
            resources.put(r, Py.sub(Py.get(resources, r), Py.get(order, "units")));
            QuestEngine.handleQuestProgress(meta, QuestEngine.progressMarketAddedCount(Py.get(order, "units")));
        }
        Py.setItem(market, "type", Py.get(order, "type"));
        Py.setItem(market, "item", Py.get(order, "item"));
        Py.setItem(market, "units", Py.get(order, "units"));
        return null;
    }

    // py: empires-server.py:2094 neighbor_suggestion_response
    public static Object neighborSuggestionResponse() {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", getSuggestedFriends());
    }

    // py: empires-server.py:2100 seen_flag_response
    public static Object seenFlagResponse(Object flag) {
        PyDict seenFlags = gd(S(), "user_object", "userInfo", "player", "seenFlags");
        seenFlags.put(flag, Py.add(Py.get(seenFlags, flag, 0L), 1L));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    private static PyDict fleetDict(Object type, Object uid, Object units, boolean invader, boolean withInvadedUid, Object invadedUid) {
        PyDict f = new PyDict();
        f.put("type", type);
        f.put("uid", uid);
        if (withInvadedUid) f.put("invaded_uid", invadedUid);
        f.put("name", "FleetName");
        f.put("status", 0L);
        f.put("target", "");
        f.put("consumables", new PyList());
        f.put("inventory", new PyList());
        f.put("playerLevel", 1L);
        f.put("specialBits", null);
        f.put("lost", null);
        f.put("lastUnitLost", null);
        f.put("lastIndexLost", null);
        f.put("allies", null);
        f.put("battleTarget", null);
        f.put("battleTimestamp", null);
        f.put("ransomRandom", null);
        f.put("ransomResource", null);
        f.put("ransomAmount", null);
        f.put("units", units);
        f.put("store", list(0L));
        f.put("fleets", new PyList());
        f.put("upgrades", null);
        f.put("hp", null);
        f.put("invader", invader);
        return f;
    }

    // py: empires-server.py:2110 random_fleet_challenge_response
    public static Object randomFleetChallengeResponse(Object hostUid) {
        Object save = unpack1(savesByUid(hostUid));
        Object defenderFleet = g(save, "user_object", "pvp", "invaders", "u" + Py.str(GameSettings.getZid()), "defender_fleet");
        Object subtype = Py.get(GameSettings.lookupItemByCode(splitPart(Py.get(defenderFleet, 0L), ",", 0)), "-subtype");
        PyDict fleet = fleetDict(subtype, hostUid, defenderFleet, false, false, null);
        BattleEngine.registerFleetnameFleet(fleet);
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(),
                "data", dict("state", 0L, "challengerFleet", fleet, "challengeInfo", dict("status", 0L, "state", 1L), "maxUnits", 5L));
    }

    // py: empires-server.py:2187 random_enemy_fleet_challenge_response
    public static Object randomEnemyFleetChallengeResponse(Object enemyFleetId) {
        PyList placeholderFleet = list(BattleEngine.formatPlayerFleet("PT24"), BattleEngine.formatPlayerFleet("PT23"),
                BattleEngine.formatPlayerFleet("PT02"), BattleEngine.formatPlayerFleet("PT22"), BattleEngine.formatPlayerFleet("PT12"));
        PyList parts = PyList.of((Object[]) splitAll(enemyFleetId, "_"));
        Object attackerFleet;
        if (parts.size() <= 2) {
            attackerFleet = Py.get(Py.get(gd(S(), "user_object", "pvp", "invaders"), Py.add("u", Py.getItem(parts, 1L))),
                    "attacker_fleet", placeholderFleet);
        } else {
            Object save = unpack1(savesByUid(Py.getItem(parts, 2L)));
            attackerFleet = Py.get(Py.get(g(save, "user_object", "pvp", "invaders"), Py.add("u", Py.getItem(parts, 1L))),
                    "attacker_fleet", placeholderFleet);
        }
        Object subtype = Py.get(GameSettings.lookupItemByCode(splitPart(Py.get(attackerFleet, 0L), ",", 0)), "-subtype");
        PyDict fleet = fleetDict(subtype, Py.getItem(parts, 1L), attackerFleet, true, true,
                parts.size() > 2 ? Py.getItem(parts, 2L) : null);
        BattleEngine.registerFleetnameFleet(fleet);
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(),
                "data", dict("state", 0L, "challengerFleet", fleet, "challengeInfo", dict("status", 0L, "state", 1L), "maxUnits", 5L));
    }

    // py: empires-server.py:2271 load_challenge_response
    public static Object loadChallengeResponse(Object param) {
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", dict("eFID", "pve", "state", 1L));
        Object fleetName = g(param, "challengeeFleet", "name");
        Py.setItem(Py.get(S(), "fleets"), fleetName, g(param, "challengeeFleet", "units"));
        for (String key : new String[]{"fleet_info", "lost_units"}) {
            Object byFleet = S().get(key);
            if (byFleet instanceof PyDict) ((PyDict) byFleet).remove(fleetName);
        }
        BattlePause.rememberFleetInfo(fleetName, Py.get(param, "challengeeFleet"));   // its dead units leave the save
        return r;
    }

    // py: empires-server.py:2281 occupation_place_response
    public static Object occupationPlaceResponse(Object params) {
        BattleEngine.cancelUnstartedInvasions();

        Object save = unpack1(savesByUid(Py.get(params, 0L)));
        if (Immunity.immunityEnd(Py.get(save, "user_object")) != 0) {
            System.out.println("Can't invade " + Py.get(params, 0L) + " - immune");
            return resp(meta0(), Immunity.ERR_CANT_INVADE_IMMUNITY_ON);
        }
        Object occupiedObjects = SaveEngine.lookupObjectsSaveByPosition(save, Py.get(params, 1L), Py.get(params, 2L), 5L);
        PyList occupiedItems = new PyList();
        for (Object e : (List<?>) occupiedObjects) occupiedItems.add(GameSettings.lookupItemByName(Py.get(e, "itemName")));
        PyList defenseUnits = new PyList();
        for (Object e : occupiedItems) if (Py.contains(e, "unit")) defenseUnits.add(e);
        // py: sort(key=int(strength), reverse=True) -- stable, equal keys keep their order
        final java.util.IdentityHashMap<Object, Long> keys = new java.util.IdentityHashMap<>();
        for (Object e : defenseUnits) keys.put(e, Py.asLong(Py.get(Py.get(e, "unit"), "-strength", "1000")));
        defenseUnits.sort((a, b) -> Long.compare(keys.get(b), keys.get(a)));

        Object subtype = !defenseUnits.isEmpty() ? Py.get(defenseUnits.get(0), "-subtype") : "army";

        PyList filtered = new PyList();
        for (Object e : defenseUnits) if (Py.eq(Py.get(e, "-subtype"), subtype)) filtered.add(e);
        defenseUnits = (PyList) Py.slice(filtered, null, 5L);

        PyList defenseFleet = new PyList();
        for (Object e : defenseUnits) defenseFleet.add(BattleEngine.formatPlayerFleet(Py.get(e, "-code")));
        defenseFleet = (PyList) Py.slice(defenseFleet, null, 5L);

        if (defenseFleet.isEmpty()) {
            defenseFleet = list(BattleEngine.formatPlayerFleet("PT24"), BattleEngine.formatPlayerFleet("PT23"),
                    BattleEngine.formatPlayerFleet("PT02"), BattleEngine.formatPlayerFleet("PT22"), BattleEngine.formatPlayerFleet("PT12"));
        } else {
            Object filler = BattleEngine.formatPlayerFleet(Py.eq(subtype, "army") ? "U01" : (Py.eq(subtype, "navy") ? "U43" : "U66"));
            defenseFleet = (PyList) Py.slice(Py.add(defenseFleet, Py.mul(list(filler), 2L)), null, 5L);
        }

        gd(save, "user_object", "pvp", "invaders").put("u" + Py.str(GameSettings.getZid()), dict(
                "ts", nowTimestamp(),
                "pillTS", nowTimestamp(),
                "status", 1L,
                "pos", Py.str(Py.get(params, 1L)) + "," + Py.str(Py.get(params, 2L)),
                "size", 5L,
                "chID", Py.str(GameSettings.getZid()),
                "defender_fleet", defenseFleet));
        SaveEngine.storeSession(save);

        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py immunity_start_response
    public static Object immunityStartResponse() {
        PyDict meta = meta0();
        if (Immunity.startImmunity(Py.get(S(), "user_object"))) {
            String me = "u" + Py.str(GameSettings.getZid());
            for (Object save : allSaves()) {   // the client also gives up the islands the player occupies
                PyDict invaders = gd(save, "user_object", "pvp", "invaders");
                if (Py.eq(Py.get(Py.get(invaders, me, new PyDict()), "status", null), Immunity.STATUS_OCCUPIED)) {
                    invaders.remove(me);
                    SaveEngine.storeSession(save);
                }
            }
            QuestEngine.handleQuestProgress(meta, QuestEngine.progressAction("startImmunity"));
        }
        return resp(meta, new PyList());
    }

    // py: empires-server.py immunity_extend_response
    public static Object immunityExtendResponse() {
        Immunity.extendImmunity(Py.get(S(), "user_object"));
        return resp(meta0(), new PyList());
    }

    // py: empires-server.py:2321 pillage_response
    public static Object pillageResponse(Object params) {
        Object save = unpack1(savesByUid(Py.get(params, 0L)));
        Py.setItem(g(save, "user_object", "pvp", "invaders", "u" + Py.str(GameSettings.getZid())), "pillTS", nowTimestamp());
        SaveEngine.storeSession(save);
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:2338 generic_string_response
    public static Object genericStringResponse(Object param) {
        PyDict meta = meta0();
        if (Py.eq(param, "ExitBattle")) {
            // the client sends this after every battle, but only a paused battle (pause button) still has its state here
            BattlePause.pauseCurrentBattle();
        }
        QuestEngine.handleQuestProgress(meta, QuestEngine.allLambda(QuestEngine.progressAction("genericString"),
                QuestEngine.progressParameterEquals("_string", Py.str(param))));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2348 streak_bonus_response
    public static Object streakBonusResponse(Object param) {
        PyDict meta = meta0();
        QuestEngine.doRewards("Streak", dict("_type", "coins", "_count", Py.get(param, "amount")), meta);
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2358 world_name_response
    public static Object worldNameResponse(Object name) {
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
        gd(S(), "user_object", "userInfo").put("worldName", name);
        return r;
    }

    // py: empires-server.py titan_name_response
    /** Saves the name from the "Name your Titan!" popup. The client shows that popup again for result 4 (invalid). */
    public static Object titanNameResponse(Object name) {
        String n = Py.truthy(name) ? Py.strip(Py.str(name)) : "";
        if (!n.isEmpty()) gd(S(), "user_object", "userInfo").put("titanName", n);
        return resp(meta0(), dict("name", n, "result", n.isEmpty() ? 4L : 0L));
    }

    // py: empires-server.py road_cells
    /** The tiles of the saved roads, e.g. "46,43|46,45" is a road over three tiles. */
    static java.util.Set<List<Long>> roadCells(Object roads) {
        java.util.Set<List<Long>> cells = new java.util.HashSet<>();
        if (!Py.truthy(roads)) return cells;
        for (Object road : (List<?>) roads) {
            String[] ends = splitAll(road, "|"), a = splitAll(ends[0], ","), b = splitAll(ends[1], ",");
            long x1 = Py.asLong(a[0]), y1 = Py.asLong(a[1]), x2 = Py.asLong(b[0]), y2 = Py.asLong(b[1]);
            for (long x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
                for (long y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) cells.add(List.of(x, y));
        }
        return cells;
    }

    // The client builds and sells one road tile at a time and only sends the new road layout (RoadTileSetManager).
    // py: empires-server.py buy_road_response
    public static Object buyRoadResponse(Object roads) {
        if (roadCells(roads).size() > roadCells(Py.get(world(), "roadData")).size())
            StateMachine.doCosts(Py.get(GameSettings.lookupItemByName("Road"), "cost"));
        return updateRoadsResponse(roads);
    }

    // py: empires-server.py sell_road_response
    public static Object sellRoadResponse(Object roads) {
        if (roadCells(roads).size() < roadCells(Py.get(world(), "roadData")).size())
            addCoins(GameSettings.sellPrice(GameSettings.lookupItemByName("Road")));
        return updateRoadsResponse(roads);
    }

    // py: empires-server.py:2366 update_roads_response
    public static Object updateRoadsResponse(Object roads) {
        gd(S(), "user_object", "userInfo", "world").put("roadData", roads);
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:2373 stream_publish_response
    public static Object streamPublishResponse(Object params) {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressFeed(Py.get(params, 0L)));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2381 stop_mayhem_response
    public static Object stopMayhemResponse() {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:2387 save_options_response
    public static Object saveOptionsResponse(Object options) {
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
        gd(S(), "user_object", "userInfo", "player").put("options", options);
        return r;
    }

    // py: empires-server.py:2394 full_screen_response
    public static Object fullScreenResponse() {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressAction("fullscreen"));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2402 view_zoom_response
    public static Object viewZoomResponse(Object zoom) {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.allLambda(QuestEngine.progressAction("zoom"),
                QuestEngine.progressParameterEquals("_zoom", Py.str(zoom))));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2410 load_world_response
    public static Object loadWorldResponse(Object params) {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressAction("visit"));

        long req = Py.asLong(Py.get(params, 0L));   // py: print("world response. requested uid=", int(params[0]), ...)
        g(S(), "user_object", "userInfo", "player", "uid");
        PyDict ally;
        Object immuneUntil = null, cooldown = null;
        if (Py.eq(req, g(S(), "user_object", "userInfo", "player", "uid"))) {
            ally = gd(S(), "user_object", "userInfo");
        } else {
            if (Py.eq(Py.get(params, 2L), Immunity.VISIT_MODE_ATTACK)) cooldown = Immunity.cancelImmunity(Py.get(S(), "user_object"));
            ally = (PyDict) Py.deepCopy(Py.get(initUser(), "userInfo"));
            if (Py.eq(Py.asLong(Py.get(params, 0L)), STEELEID)) {
                gd(ally, "world").put("sizeX", 100L);
                gd(ally, "world").put("sizeY", 100L);
            }
            gd(ally, "player").put("uid", Py.asLong(Py.get(params, 0L)));
            Object key = Py.str(Py.get(params, 0L));
            if (Py.contains(GameSettings.allies, key)) {
                Object a = Py.get(GameSettings.allies, key);
                if (Py.contains(a, "objects")) gd(ally, "world").put("objects", Py.get(a, "objects"));
                if (Py.contains(a, "roads")) gd(ally, "world").put("roadData", Py.get(a, "roads"));
                if (Py.contains(a, "expansions")) ally.put("expansions", Py.get(a, "expansions"));
                if (Py.contains(a, "worldName")) ally.put("worldName", Py.get(a, "worldName"));
                if (Py.contains(a, "titanName")) ally.put("titanName", Py.get(a, "titanName"));
            } else {
                Object save = unpack1(savesByUid(Py.get(params, 0L)));
                immuneUntil = immunityEndOrNull(Py.get(save, "user_object"));
                gd(ally, "world").put("objects", g(save, "user_object", "userInfo", "world", "objects"));
                gd(ally, "world").put("roadData", g(save, "user_object", "userInfo", "world", "roadData"));
                ally.put("expansions", g(save, "user_object", "userInfo", "player", "expansions"));
                ally.put("worldName", g(save, "user_object", "userInfo", "worldName"));
                ally.put("titanName", g(save, "user_object", "userInfo", "titanName"));
                ally.put("pvpInvaders", g(save, "user_object", "pvp", "invaders"));
            }
        }
        ally.put("pvpMode", Py.get(params, 2L));
        ally.put("pvpImmunity", dict("expTS", immuneUntil));
        if (cooldown != null) ally.put("pvpImmunityCooldown", cooldown);
        ally.put("visitorEnergy", 5L);

        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", ally);
    }

    // py: empires-server.py:2463 tend_ally_response
    public static Object tendAllyResponse(Object params) {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressAction("tending"));

        for (Object save : allSaves()) {
            if (Py.eq(g(save, "user_object", "userInfo", "player", "uid"), Py.asLong(Py.get(params, 0L)))) {
                PyDict uo = gd(save, "user_object");
                if (!Py.truthy(Py.get(uo, "visitorHelpRequests"))) uo.put("visitorHelpRequests", new PyDict());
                PyDict reqs = gd(uo, "visitorHelpRequests");
                String zid = Py.str(GameSettings.getZid());
                if (Py.contains(reqs, zid)) {
                    reqs.put(zid, Py.add(Py.get(reqs, zid), "," + Py.str(Py.get(params, 1L))));
                } else {
                    reqs.put(zid, Py.str(Py.get(params, 1L)));
                }
                SaveEngine.storeSession(save);
                StateMachine.clickNextState(Boolean.FALSE, Py.get(params, 1L), meta, null, null, Boolean.FALSE, Boolean.TRUE,
                        Py.deepCopy(save), Boolean.FALSE, Py.get(params, 2L), Boolean.TRUE);
            }
        }
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2483 accept_tend_ally_response
    public static Object acceptTendAllyResponse(Object params) {
        PyDict meta = meta0();
        for (String item : splitAll(Py.get(gd(S(), "user_object", "visitorHelpRequests"), Py.get(params, 0L)), ",")) {
            StateMachine.clickNextState(Boolean.FALSE, Py.asLong(item), meta, null, null, Boolean.FALSE, Boolean.FALSE, null,
                    Boolean.TRUE, null, Boolean.TRUE);
        }
        del(gd(S(), "user_object", "visitorHelpRequests"), Py.get(params, 0L));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2495 decline_tend_ally_response
    public static Object declineTendAllyResponse(Object params) {
        PyDict meta = meta0();
        del(gd(S(), "user_object", "visitorHelpRequests"), Py.get(params, 0L));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2505 add_fleet_response
    public static Object addFleetResponse(Object param) {
        PyDict meta = meta0();
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
        PyDict session = S();
        PyDict fleets = (PyDict) Py.get(session, "fleets");
        Object name = Py.get(param, "name");
        Object expectedEnemyFleet = nextFleetName(name); // the client names the island's fleet right after the player's
        Object paused = Py.get(session, "paused_battles", null);
        if (paused instanceof Map) {
            for (Map.Entry<?, ?> e : new ArrayList<>(((Map<?, ?>) paused).entrySet())) {
                Object context = Py.getItem(Py.get(e.getValue(), "battle"), 3L);
                if (Py.eq(e.getKey(), name) || (Py.eq(Py.get(context, "kind", null), "campaign")
                        && Py.eq(Py.get(context, "enemy_fleet", null), expectedEnemyFleet))) {
                    BattlePause.resumePausedBattle(e.getKey()); // continuing a battle that was paused before its units were picked
                    break;
                }
            }
        }
        Object context = BattlePause.currentBattleContext();
        if (context != null && Py.eq(Py.get(context, "kind", null), "campaign") && Py.truthy(Py.get(context, "enemy_fleet", null))
                && !Py.eq(Py.get(context, "player_fleet", null), name)
                && Py.getItem(Py.get(session, "battle"), 0L) == null) { // the units of a campaign battle that hasn't started yet
            PyDict ctx = (PyDict) context;
            if (Py.truthy(ctx.get("player_fleet"))) BattlePause.releaseFleetUnits(ctx.get("player_fleet"));
            if (!Py.eq(ctx.get("enemy_fleet"), expectedEnemyFleet) && fleets.containsKey(ctx.get("enemy_fleet"))) {
                fleets.put(expectedEnemyFleet, fleets.get(ctx.get("enemy_fleet")));
                fleets.put(ctx.get("enemy_fleet"), null);
                ctx.put("enemy_fleet", expectedEnemyFleet);
            }
            ctx.put("player_fleet", name);
        }
        fleets.put(name, Py.get(param, "units"));
        if (Py.contains(param, "allies")) {
            fleets.put(Py.add("ally_", name), Py.get(param, "allies"));
        }
        BattlePause.rememberFleetInfo(name, param);
        Object holds = Py.get(Py.get(session, "fleet_holds", new PyDict()), name, null);
        if (!Py.truthy(Py.get(Py.truthy(holds) ? holds : new PyDict(), "store", null))) { // a resumed battle's units are held already
            BattlePause.recordFleetSources(name, Py.get(param, "units"));
            Object lost = Py.get(session, "lost_units", null);
            if (lost instanceof Map) ((Map<?, ?>) lost).remove(name);
        }
        return r;
    }

    // py: empires-server.py next_fleet_name
    public static Object nextFleetName(Object name) {
        Long number = BattlePause.fleetNumber(name);
        if (number == null) return null;
        String n = (String) name;
        return "fleet" + (number + 1) + n.substring(n.indexOf('_'));
    }

    // py: empires-server.py:2517 buy_item_response
    public static Object buyItemResponse(Object param) {
        PyDict meta = meta0();
        buyItem(meta, Py.get(param, "code"), Py.get(param, "amount"));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2527 buy_item
    public static Object buyItem(Object meta, Object code, Object amount) {
        Object item = GameSettings.lookupItemByCode(code);
        PyDict player = player();
        PyDict resources = gd(world(), "resources");
        if (!canAfford(item, amount)) {
            System.out.println("Buy refused: not enough to pay for " + code + " x" + amount + " " + Py.get(item, "cost", new PyDict()));
            return null;
        }
        if (Py.eq(Py.get(item, "-type"), "mercenary")) {
            // py: Buying mercenary
        } else if (Py.eq(Py.get(item, "-subtype", null), "expansion")) {
            // py: Buying expansion
        } else if (Py.contains(item, "-resourceType") && !Py.eq(Py.get(item, "-resourceType"), "energy")) {
            Object rt = Py.get(item, "-resourceType");
            resources.put(rt, Py.add(Py.get(resources, rt), Py.mul(amount, Py.asLong(Py.get(item, "resourceYield", "1")))));
        } else {
            PyDict itemInventory = inventoryItems();
            itemInventory.put(code, Py.add(Py.get(itemInventory, code, 0L), 1L));
        }
        Object costs = Py.get(item, "cost", new PyDict());
        if (Py.contains(costs, "-cash")) {
            player.put("cash", Py.sub(Py.get(player, "cash"), getCashCost(item, amount)));
        } else {
            PyDict c = new PyDict();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) costs).entrySet()) {
                c.put(e.getKey(), Py.str(Py.mul(Py.asLong(splitPart(e.getValue(), "|", 0)), amount)));
            }
            StateMachine.doCosts(c);
        }
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressBuyConsumable(item));
        return null;
    }

    // py: empires-server.py:2555 buy_items_response
    public static Object buyItemsResponse(Object param) {
        PyDict meta = meta0();
        Object itemData = Py.get(param, "itemData");
        PyDict resourceDict = new PyDict((Map<?, ?>) itemData);
        for (Object resCode : new ArrayList<>(resourceDict.keySet())) {
            buyItem(meta, resCode, resourceDict.get(resCode));
        }
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:2566 use_item_response
    public static Object useItemResponse(Object param) {
        PyDict itemInventory = inventoryItems();
        itemInventory.put(param, Py.sub(Py.get(itemInventory, param), 1L));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:2578 purchase_energy_refill_response
    public static Object purchaseEnergyRefillResponse(Object param) {
        PyDict player = player();
        gd(world(), "resources");
        player.put("energy", Py.add(Py.get(player, "energy"), Py.asLong(Py.sub(Py.get(player, "energyMax"), Py.get(player, "energy")))));
        player.put("cash", Py.sub(Py.get(player, "cash"), Py.asLong(Py.sub(Py.get(player, "energyMax"), Py.get(player, "energy")))));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py mana_cap
    /** The player's Element Z cap, as the client computes it (PlayerMana.updateCap): none below manaStartingLevel,
     * then a start value plus manaCapLevelIncrease per manaCapLevelJump levels, up to a maximum (manaValues, by the
     * variant of the empires_support_units_mana_maxcap experiment). */
    public static long manaCap() {
        Object general = g(GameSettings.gameSettings, "settings", "gamesettings");
        long level = Py.asLong(Py.get(player(), "level"));
        long startingLevel = Py.asLong(Py.get(general, "-manaStartingLevel"));
        if (level < startingLevel) return 0L;
        Object experiments = Py.get(Py.get(S(), "user_object"), "experiments", new PyDict());
        int variant = (int) Py.asLong(Py.get(experiments, "empires_support_units_mana_maxcap", 0L));
        Object manaValues = Py.get(Py.get(GameSettings.gameSettings, "settings"), "manaValues", new PyDict());
        long cap = (level - startingLevel) / Py.asLong(Py.get(general, "-manaCapLevelJump"))
                * Py.asLong(Py.get(general, "-manaCapLevelIncrease"));
        return Math.min(manaValue(manaValues, "-exp_su_mana_maxcap_max", variant, 15L),
                cap + manaValue(manaValues, "-exp_su_mana_maxcap_start", variant, 5L));
    }

    private static long manaValue(Object manaValues, String key, int variant, long fallback) {
        String[] values = String.valueOf(Py.get(manaValues, key, "")).split(",");
        return variant < values.length && !values[variant].trim().isEmpty() ? Long.parseLong(values[variant].trim()) : fallback;
    }

    // py: empires-server.py purchase_mana_refill_response
    /** Free, like purchaseEnergyRefillResponse: the client fills Element Z to its cap (BuyManaCard.refillamount). */
    public static Object purchaseManaRefillResponse() {
        PyDict mana = gd(player(), "mana");
        long cap = manaCap();
        if (Py.lt(Py.get(mana, "value"), cap)) mana.put("value", cap);
        System.out.println("Element Z refilled: " + Py.get(mana, "value"));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py is_completed_hidden_quest
    /** Hidden quests only give a reward, e.g. a building. When one completes while the page loads, the save that is sent
     *  already has the reward, and the client would add it once more if it was told about the quest. */
    private static boolean isCompletedHiddenQuest(Object quest) {
        return Py.truthy(Py.get(quest, "complete"))
                && Py.eq(Py.get(QuestEngine.lookupQuest(Py.get(quest, "name")), "_visible", null), "false");
    }

    // py: empires-server.py:2594 buy_quest_task_response
    public static Object buyQuestTaskResponse(Object param) {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressQuestTask(Py.get(param, "name"), Py.get(param, "taskIndex")));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2607 buy_expansion_response
    public static Object buyExpansionResponse(Object param) {
        GameSettings.unlockExpansion(Py.get(param, "index"));
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressAction("expansionsPurchased"));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2617 purchase_contact_unlock
    public static Object purchaseContactUnlock(Object param) {
        Object item = GameSettings.lookupItemByCode(Py.get(param, "itemCode"));
        Object unlockCost = Py.mul(Py.asLong(g(GameSettings.gameSettings, "settings", "gamesettings", "-contractUnlockMultiple")),
                getCashCost(item, 1L));
        PyDict player = player();
        player.put("cash", Py.sub(Py.get(player, "cash"), unlockCost));
        PyDict itemInventory = inventoryItems();
        Object ic = Py.get(param, "itemCode");
        itemInventory.put(ic, Py.add(Py.get(itemInventory, ic, 0L), 1L));
        gl(player, "unlockedContracts").add(ic);
        PyDict meta = meta0();
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // ------------------------------------------------------------------ Bombing Run mini-game (MiniGameService)
    // py: empires-server.py Bombing Run block. Client: BomberGameManager / PlayBomberGame / EndBomberPopup.
    // Each response carries a random number "sc" and the code of the next prize "sr" (XOR-encoded, see
    // BomberGameManager.calculateNextReward). On the next bomb the client raises its tier counter, picks the crate the
    // bomb lands on from sc and that tier's <bombTier> hit chances, draws the prize icon on it, and dropBomb then
    // delivers that same prize. So the prize for the next bomb is picked here, from the crate the client will pick.
    // The crate is only drawn up to about a second after the click, when the next piece of ground scrolls in. If the
    // answer to dropBomb is there first, the client already uses the new sc/sr: the bomb hits the next bomb's crate. The
    // answer also enables the bomb button again, and a second bomb in the air takes over the first one's crate. So the
    // answer is sent when the bomb has landed (ANSWER_DELAY), while the client still pauses the ground (2 seconds).
    // When the player closes the game while a bomb falls, that answer puts the closed window's click listener back on
    // the button. Until the page is loaded again, one click then sends dropBomb twice, and the double must not use up a
    // bomb. Such a "stop", and later each double, waits for the bomb's answer and arrives soon after it. Without a double
    // after a bomb, the game was closed at another moment and nothing is ignored any more.

    static final String BOMBER_GAME_CODE = "MIG0";
    static final String BOMBER_FREE_BOMB = "MGB0";   // 2 free per day
    static final String BOMBER_PAID_BOMB = "MGB1";   // bought with Empire Points (UserService.buyItem)
    static final String BOMBER_FUEL = "MGF0";        // fuel refill, bought with Empire Points (MiniGameService.buyMiniGameFuel)
    static final long BOMBER_DAILY_FREE_BOMBS = 2L;  // BomberGameManager.DAILY_FREE_BOMB_SUPPLY
    static final long BOMBER_COOLDOWN_SECONDS = 86400L;   // BomberGameManager.MINIGAME_COOLDOWN_TIME
    public static volatile double BOMBER_ANSWER_DELAY_SECONDS = 3.9;   // a bit more than PlayBomberGame.BOMB_DROP_TIME (3644 ms)
    static final double BOMBER_QUEUED_CALL_SECONDS = 4;      // a call that waited for the bomb's answer arrives within this time after it
    static final int BOMBER_MAX_REWARDS_KEPT = 5;    // BomberGameManager.MAX_REWARD_STORED
    /** The crates' loot tables lived on Zynga's server and were never archived. Rebuilt from the prizes each crate
     *  shows (its "icon" list in gameSettings miniGames): {prize, amount, weight}. xp/cash/coins/wood are generic. */
    static final Map<String, Object[][]> BOMBER_LOOT = Map.of(
            "MCR0", new Object[][]{{"xp", 50L, 5}, {"xp", 100L, 3}, {"xp", 250L, 1}},   // blue crate
            "MCR1", new Object[][]{{"EN5", 1L, 3}, {"xk01", 1L, 2}, {"coins", 2500L, 3}, {"wood", 500L, 2}},   // copper crate
            "MCR2", new Object[][]{{"EN6", 1L, 3}, {"N23", 1L, 3}, {"N01", 1L, 3}},   // bronze crate
            "MCR3", new Object[][]{{"UB14", 1L, 2}, {"U119", 1L, 2}, {"N42", 1L, 3}, {"N33", 1L, 3}},   // silver crate
            "MCR4", new Object[][]{{"N73", 1L, 3}, {"UB67", 1L, 2}, {"UT66", 1L, 2}, {"UB53", 1L, 2}, {"cash", 10L, 1}});   // gold crate

    // py: bomber_settings
    static Object bomberSettings() {
        for (Object m : (List<?>) GameSettings.simpleList(g(GameSettings.gameSettings, "settings", "miniGames", "minigame")))
            if (Py.eq(Py.get(m, "-id"), BOMBER_GAME_CODE)) return m;
        throw PyException.indexError("list index out of range");
    }

    // py: bomber_player -- the player's Bombing Run fields (older saves may lack some)
    static PyDict bomberPlayer() {
        PyDict player = player();
        Object[][] defaults = {{"miniGamePlayedTS", 0L}, {"bomberFuel", 1000L}, {"bombTierReached", 0L},
                {"miniGameRewardTier", 0L}, {"miniGameRewards", null}, {"miniGameTotalFuel", 1500L}};
        for (Object[] kv : defaults)
            if (!player.containsKey(kv[0])) player.put(kv[0], kv[1] == null ? new PyList() : kv[1]);
        Object m = player.get("mgrsData");
        String s = Py.truthy(m) ? Py.str(m) : "";
        if (s.isEmpty() || !s.chars().allMatch(Character::isDigit))
            player.put("mgrsData", Py.str(PyRandom.global().randint(1000L, 9999L)));   // key for the prize code (client reads it in initUser)
        return player;
    }

    // py: bomber_reset -- mirror of BomberGameManager.reset(): full fuel and the day's free bombs
    static void bomberReset(PyDict player, boolean resetTiers) {
        player.put("miniGamePlayedTS", (long) Math.floor(nowTimestamp()));
        if (resetTiers) {
            player.put("bombTierReached", 0L);
            player.put("miniGameRewardTier", 0L);
        }
        player.put("bomberFuel", player.get("miniGameTotalFuel"));
        Py.setItem(g(player, "inventory", "items"), BOMBER_FREE_BOMB, BOMBER_DAILY_FREE_BOMBS);
    }

    // py: bomber_next_tiers -- mirror of BomberGameManager.setParams(): the (bomb tier, reward tier) of the next bomb
    static long[] bomberNextTiers(PyDict player) {
        Object settings = bomberSettings();
        long bombTier = Math.floorMod(Py.asLong(player.get("bombTierReached")), Py.asLong(Py.get(settings, "-resetTier"))) + 1;
        return new long[]{bombTier, Math.min(Py.asLong(Py.get(settings, "-numBombTiers")), bombTier)};
    }

    // py: bomber_crate_for -- mirror of BomberGameManager.getCrateType() in bomb mode: the crate the bomb lands on
    static Object bomberCrateFor(double sc, long rewardTier) {
        Object tier = null;
        for (Object t : (List<?>) GameSettings.simpleList(g(bomberSettings(), "bombTiers", "bombTier")))
            if (Py.asLong(Py.get(t, "-index")) == rewardTier) { tier = t; break; }
        if (tier == null) throw PyException.indexError("list index out of range");
        double cum = 0.0;
        for (Object hit : (List<?>) GameSettings.simpleList(Py.get(tier, "hitProbability"))) {
            double prob = Py.asDouble(Py.get(hit, "-chance"));
            if (sc <= prob + cum) return Py.get(hit, "-crateName");
            cum += prob;
        }
        return null;
    }

    // py: bomber_encode -- inverse of BomberGameManager.calculateNextReward/doXOR
    static PyList bomberEncode(String code, PyDict player) {
        long key = (Math.floorMod(Py.asLong(GameSettings.getZid()), 10000L)) ^ Py.asLong(player.get("mgrsData")) ^ 0x1EE3;
        PyList out = new PyList();
        for (char c : code.toCharArray()) out.add((long) c ^ key);
        return out;
    }

    // py: bomber_prepare_next -- pick sc and the next bomb's prize (kept in the session until dropBomb)
    static PyDict bomberPrepareNext(PyDict player) {
        double sc = Py.asDouble(Py.roundN(PyRandom.global().uniform(0.0001, 0.9999), 4));
        Object crate = bomberCrateFor(sc, bomberNextTiers(player)[1]);
        if (!Py.truthy(crate)) crate = "MCR0";
        Object[][] loot = BOMBER_LOOT.get(Py.str(crate));
        List<Object> pop = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        for (Object[] row : loot) { pop.add(row); weights.add((Integer) row[2]); }
        Object[] pick = (Object[]) PyRandom.global().choices(pop, weights, 1).get(0);
        S().put("bomber_next", dict("sc", sc, "crate", crate, "code", pick[0], "amount", pick[1]));
        return dict("sc", sc, "sr", bomberEncode((String) pick[0], player));
    }

    // py: bomber_award -- give a prize; returns {client reward object, miniGameRewards entry}
    static Object[] bomberAward(Object prize, Object amount, Object meta) {
        String handler;
        long kind;
        if (in(prize, "xp", "cash", "coins", "wood")) {
            QuestEngine.doRewards("Bombing Run", dict("_type", prize, "_count", Py.str(amount)), meta);
            if (isStr(prize, "xp")) { handler = "awardUserXP"; kind = 0; }
            else if (isStr(prize, "cash")) { handler = "awardUserCash"; kind = 3; }
            else { handler = "addResource"; kind = 1; }
        } else {
            QuestEngine.doRewards("Bombing Run", dict("_type", "item", "_item", prize, "_count", Py.str(amount)), meta);
            handler = "addLootToInventory";
            kind = 2;
        }
        return new Object[]{dict("itemCode", prize, "amount", amount, "handler", handler),
                kind + "," + Py.str(prize) + "," + Py.str(amount)};
    }

    // py: mini_game_load_response
    public static Object miniGameLoadResponse() {
        PyDict player = bomberPlayer();
        if (nowTimestamp() - Py.asDouble(player.get("miniGamePlayedTS")) > BOMBER_COOLDOWN_SECONDS)
            bomberReset(player, true);   // same 24-hour reset the client did in canStartGame()
        S().remove("bomber_bomb_done_at");
        PyDict data = bomberPrepareNext(player);
        data.put("fuel", player.get("bomberFuel"));
        return resp(meta0(), data);
    }

    // py: mini_game_drop_bomb_response
    public static Object miniGameDropBombResponse() {
        PyDict meta = meta0();
        PyDict player = bomberPlayer();
        Object items = g(player, "inventory", "items");
        String bomb = Py.gt(Py.get(items, BOMBER_FREE_BOMB, 0L), 0L) ? BOMBER_FREE_BOMB : BOMBER_PAID_BOMB;
        Object pending = S().get("bomber_next");
        Object reward = "0";
        double now = nowTimestamp();
        boolean isDouble = Py.truthy(S().get("bomber_double_clicks")) && bomberWaitedForAnswer(now);
        if (Py.truthy(S().remove("bomber_bomb_done_at")) && !isDouble) S().remove("bomber_double_clicks");
        if (isDouble) {
            long[] tiers = bomberNextTiers(player);   // the client counted it
            player.put("bombTierReached", tiers[0]);
            player.put("miniGameRewardTier", tiers[1]);
            System.out.println("Bombing Run: second dropBomb for the same click, ignored");
        } else if (Py.gt(Py.get(items, bomb, 0L), 0L) && Py.truthy(pending)) {
            S().put("bomber_bomb_done_at", now + BOMBER_ANSWER_DELAY_SECONDS);
            Py.setItem(items, bomb, Py.sub(Py.get(items, bomb), 1L));
            long[] tiers = bomberNextTiers(player);
            player.put("bombTierReached", tiers[0]);
            player.put("miniGameRewardTier", tiers[1]);
            Object[] award = bomberAward(Py.get(pending, "code"), Py.get(pending, "amount"), meta);
            reward = award[0];
            PyList rewards = new PyList();
            rewards.addAll((List<?>) player.get("miniGameRewards"));
            rewards.add(award[1]);
            player.put("miniGameRewards", new PyList(rewards.subList(Math.max(0, rewards.size() - BOMBER_MAX_REWARDS_KEPT), rewards.size())));
        }
        player.put("miniGamePlayedTS", (long) Math.floor(nowTimestamp()));
        PyDict data = bomberPrepareNext(player);
        data.put("fuel", player.get("bomberFuel"));
        data.put("reward", reward);
        return resp(meta, data);
    }

    // py: bomber_waited_for_answer
    private static boolean bomberWaitedForAnswer(double now) {
        return now < Py.asDouble(Py.get(S(), "bomber_bomb_done_at", 0.0)) + BOMBER_QUEUED_CALL_SECONDS;
    }

    // py: mini_game_stop_response
    public static Object miniGameStopResponse(Object fuel) {
        PyDict player = bomberPlayer();
        if (bomberWaitedForAnswer(nowTimestamp())) S().put("bomber_double_clicks", Boolean.TRUE);   // closed while the bomb was falling
        try {
            double f = Py.asDouble(fuel);   // fuel left, counted by the client
            double total = Py.asDouble(player.get("miniGameTotalFuel"));
            player.put("bomberFuel", Math.max(0.0, Math.min(f, total)));
        } catch (RuntimeException e) {
            // py: except (TypeError, ValueError): pass
        }
        player.put("miniGamePlayedTS", (long) Math.floor(nowTimestamp()));
        return resp(meta0(), dict("fuel", player.get("bomberFuel")));
    }

    // py: mini_game_buy_fuel_response
    public static Object miniGameBuyFuelResponse() {
        PyDict player = bomberPlayer();
        player.put("cash", Py.sub(player.get("cash"), getCashCost(GameSettings.lookupItemByCode(BOMBER_FUEL), 1L)));
        bomberReset(player, false);   // EndBomberPopup.buyItem -> BomberGameManager.reset(false)
        return resp(meta0(), new PyDict());
    }

    // py: empires-server.py:2636 get_cash_cost
    /** py global: MAX_GAME_INT - the game client keeps EP, coins and resources in signed 32-bit ints */
    public static final long MAX_GAME_INT = 2147483647L;

    // py: empires-server.py keep_save_values_in_range
    /** EP, coins, wood, oil, ores, energy and Element Z are never saved below 0 or above the game's 32-bit limit
     * (the client would show a value past MAX_GAME_INT as negative). */
    @SuppressWarnings("unchecked")
    public static void keepSaveValuesInRange() {
        Object userInfo = Py.get(Py.get(S(), "user_object"), "userInfo");
        Object player = Py.get(userInfo, "player", new PyDict());
        Object resources = Py.get(Py.get(userInfo, "world", new PyDict()), "resources", new PyDict());
        List<Object[]> values = new ArrayList<>();
        if (resources instanceof Map) {
            for (Object k : new ArrayList<>(((Map<Object, Object>) resources).keySet())) values.add(new Object[]{resources, k});
        }
        values.add(new Object[]{player, "cash"});
        values.add(new Object[]{player, "energy"});
        Object mana = Py.get(player, "mana", null);
        if (mana instanceof Map) values.add(new Object[]{mana, "value"});
        for (Object[] v : values) {
            if (!(v[0] instanceof Map)) continue;
            Map<Object, Object> owner = (Map<Object, Object>) v[0];
            Object value = owner.get(v[1]);
            Object kept = value;
            if (value instanceof Long || value instanceof Integer) {
                kept = Math.max(0L, Math.min(((Number) value).longValue(), MAX_GAME_INT));
            } else if (value instanceof Double) {
                kept = Math.max(0.0, Math.min((Double) value, (double) MAX_GAME_INT));
            }
            if (!kept.equals(value)) {
                System.out.println("WARNING: " + v[1] + " was " + value + " - kept within 0 .. " + MAX_GAME_INT);
                owner.put(v[1], kept);
            }
        }
    }

    // py: empires-server.py can_afford
    /** Whether the player has the Empire Points (or coins, for RS11-RS15) that buyItem takes for this item. */
    public static boolean canAfford(Object item, Object amount) {
        PyDict resources = gd(world(), "resources");
        Object costs = Py.get(item, "cost", new PyDict());
        if (Py.contains(costs, "-cash")) return Py.ge(Py.get(player(), "cash"), getCashCost(item, amount));
        for (Map.Entry<?, ?> e : ((Map<?, ?>) costs).entrySet()) {
            String resource = String.valueOf(e.getKey()).substring(1);
            if (resources.containsKey(resource) && Py.lt(Py.get(resources, resource, 0L),
                    Py.mul(Py.asLong(splitPart(e.getValue(), "|", 0)), amount))) return false;
        }
        return true;
    }

    public static Object getCashCost(Object item, Object amount) {
        double cashCost = Py.asDouble(g(item, "cost", "-cash"));
        long requiredLevel = Py.asLong(Py.get(item, "requiredLevel", "0"));
        Object playerLevel = g(S(), "user_object", "userInfo", "player", "level");

        double leDiscount = 0;
        if (Py.contains(item, "requiredDate")) {
            if (requiredLevel >= 25) {
                if (Py.ge(playerLevel, 51L)) leDiscount = .25;
                else if (Py.ge(playerLevel, 35L)) leDiscount = .15;
            } else if (requiredLevel >= 15) {
                if (Py.ge(playerLevel, 51L)) leDiscount = .30;
                else if (Py.ge(playerLevel, 35L)) leDiscount = .20;
                else if (Py.ge(playerLevel, 20L)) leDiscount = .10;
            }
        }
        double v = cashCost * Py.asDouble(amount) * (1 - leDiscount);
        return (long) Math.ceil(v);   // py: math.ceil -> int
    }

    // py: empires-server.py:2663 select_response
    public static Object selectResponse(Object param) {
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.allLambda(QuestEngine.progressAction("select"),
                QuestEngine.progressParameterEquals("_item", Py.get(param, "itemCode"))));
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2672 part_request_response
    public static Object partRequestResponse(Object params) {
        Object item = GameSettings.lookupItemByName(Py.get(params, 0L));
        PyDict itemInventory = inventoryItems();
        Object code = Py.get(item, "-code");
        long n = Py.len(Py.get(params, 3L));
        itemInventory.put(code, Py.add(Py.get(itemInventory, code, 0L), n));
        PyDict meta = meta0();
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressGiftedParts(item, n));
        QuestEngine.handleQuestProgress(meta, QuestEngine.progressInventoryCount());
        return dict("errorType", 0L, "userId", 1L, "metadata", meta, "data", new PyList());
    }

    // py: empires-server.py:2686 crew_request_response
    public static Object crewRequestResponse(Object params) {
        Object friends = Py.get(params, 0L);
        Object buildingId = Py.get(params, 1L);
        Object buildingName = Py.get(params, 2L);
        Object action = Py.get(params, 3L);

        Object building = SaveEngine.lookupObject(buildingId);

        if (Py.eq(action, "crew")) {
            Object currentCrew = Py.get(building, "crewInfo", list());

            Object crewTemplate = GameSettings.lookupCrewTemplate(buildingName);
            Py.asLong(Py.get(crewTemplate, "-numUnbuyableSlots"));
            long numSlots = Py.len(Py.get(crewTemplate, "position"));

            PyList autoAcceptFriends = new PyList();
            for (Object f : (List<?>) friends) {
                if (Py.truthy(Py.get(Py.get(GameSettings.allies, Py.str(f)), "neighbor"))) autoAcceptFriends.add(f);
            }
            long availSlots = Math.max(Math.min(numSlots - Py.len(currentCrew), numSlots), 0L);
            Object newCrew = Py.add(currentCrew, Py.slice(autoAcceptFriends, null, availSlots));
            PyList strs = new PyList();
            for (Object x : (List<?>) newCrew) strs.add(Py.str(x));
            Py.setItem(building, "crewInfo", strs);
        }

        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // py: empires-server.py:2716 exit_battle_response
    public static Object exitBattleResponse(Object param) {
        if (param == null) param = new PyDict();
        PyDict r = dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
        PyDict session = S();
        Object context = BattlePause.currentBattleContext();
        Object fleet = Py.get(param, "fleet", null);
        Object paused = Py.get(session, "paused_battles", new PyDict());
        if (Py.contains(paused, fleet) && (context == null || !Py.eq(Py.get(context, "player_fleet", null), fleet))) {
            context = Py.getItem(Py.get(BattlePause.resumePausedBattle(fleet), "battle"), 3L);
        }
        if (context != null && Py.eq(Py.get(context, "kind", null), "campaign")) {
            BattlePause.finishBattle(context);
        } else if (context != null && Py.eq(Py.get(context, "kind", null), "survival")
                && (Py.truthy(Py.get(param, "retreat", null)) || Py.truthy(Py.get(param, "cancel", null)))) {
            BattlePause.finishBattle(context);
            session.put("survival", null);
        }
        session.put("battle", null);
        return r;
    }

    // py: empires-server.py load_survival_mode_response
    public static Object loadSurvivalModeResponse(Object param) {
        return BattlePause.loadSurvivalMode(param);
    }

    // py: empires-server.py:2831 dummy_response
    public static Object dummyResponse() {
        return dict("errorType", 0L, "userId", 1L, "metadata", meta0(), "data", new PyList());
    }

    // ------------------------------------------------------------------ session codec hooks

    private static boolean isBattleContext(Object o) {
        return o instanceof Map && ("BattleContext".equals(((Map<?, ?>) o).get("type")));
    }

    // py: empires-server.py:2888 enc_hook
    public static Object encHook(Object obj) {
        if (isBattleContext(obj)) {
            Map<?, ?> m = (Map<?, ?>) obj;
            return dict("__type__", "BattleContext", "__v__", 1L,
                    "map_name", m.get("map_name"), "island", m.get("island"), "replaying", m.get("replaying"));
        }
        throw PyException.typeError(null);
    }

    // py: empires-server.py:2899 decode_objects
    public static Object decodeObjects(Object obj) {
        if (obj instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) obj;
            if ("BattleContext".equals(m.get("__type__")) || "BattleContext".equals(m.get("type"))) {
                // msgspec Struct BattleContext (tag=True) in value-model form
                return dict("type", "BattleContext",
                        "map_name", m.get("map_name"),
                        "island", m.get("island"),
                        "replaying", m.containsKey("replaying") ? m.get("replaying") : (Object) Boolean.FALSE);
            }
        }
        if (obj instanceof PyTuple) return obj;
        if (obj instanceof List) {
            PyList out = new PyList();
            for (Object x : (List<?>) obj) out.add(decodeObjects(x));
            return out;
        }
        if (obj instanceof Map) {
            PyDict out = new PyDict();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) obj).entrySet()) out.put(e.getKey(), decodeObjects(e.getValue()));
            return out;
        }
        return obj;
    }

    /**
     * py: the decode_wrapper installed by serializer_init_patch: restores BattleContext objects of a decoded
     * session (only session["battle"] is walked when the session is a dict).
     */
    @SuppressWarnings("unchecked")
    public static Object decodeSessionObjects(Object decoded) {
        if (decoded instanceof Map) {
            Map<Object, Object> m = (Map<Object, Object>) decoded;
            if (m.get("battle") != null) m.put("battle", decodeObjects(m.get("battle")));
            return decoded;
        }
        return decodeObjects(decoded);
    }


    // ------------------------------------------------------------------ not ported (Flask routes / HTTP layer / editor)
    public static Object index() { throw new TodoPort("empires-server.py:index"); }
    public static Object home() { throw new TodoPort("empires-server.py:home"); }
    public static Object ruffle() { throw new TodoPort("empires-server.py:ruffle"); }
    public static Object mobile() { throw new TodoPort("empires-server.py:mobile"); }
    public static Object mobileManifest() { throw new TodoPort("empires-server.py:mobile_manifest"); }
    public static Object noDebug() { throw new TodoPort("empires-server.py:no_debug"); }
    public static Object wipeSession() { throw new TodoPort("empires-server.py:wipe_session"); }
    public static Object listSession() { throw new TodoPort("empires-server.py:list_session"); }
    public static Object moreMoney() { throw new TodoPort("empires-server.py:more_money"); }
    public static Object deprogressBattleMap() { throw new TodoPort("empires-server.py:deprogress_battle_map"); }
    public static Object changeSeed(Object w, Object z) { throw new TodoPort("empires-server.py:change_seed"); }
    public static Object patchUserEmptyDict(Object path) { throw new TodoPort("empires-server.py:patch_user_empty_dict"); }
    public static Object patchUserEmptyList(Object path) { throw new TodoPort("empires-server.py:patch_user_empty_list"); }
    public static Object patchUserDict(Object path) { throw new TodoPort("empires-server.py:patch_user_dict"); }
    public static Object patchUser(Object path, Object value) { throw new TodoPort("empires-server.py:patch_user"); }
    public static Object patchUserList(Object path, Object i, Object value) { throw new TodoPort("empires-server.py:patch_user_list"); }
    public static Object unlockQuest(Object value) { throw new TodoPort("empires-server.py:unlock_quest"); }
    public static Object completeQuest(Object value) { throw new TodoPort("empires-server.py:complete_quest"); }
    public static Object removeQuest(Object value) { throw new TodoPort("empires-server.py:remove_quest"); }
    public static Object saveEditor() { throw new TodoPort("empires-server.py:save_editor"); }
    public static Object saveSavegame() { throw new TodoPort("empires-server.py:save_savegame"); }
    public static Object formatBackupMessage(Object backup) { throw new TodoPort("empires-server.py:format_backup_message"); }
    public static Object recordStats() { throw new TodoPort("empires-server.py:record_stats"); }
    public static Object flashFile() { throw new TodoPort("empires-server.py:flashFile"); }
    public static Object gameSettingsFile() { throw new TodoPort("empires-server.py:game_settings_file"); }
    public static Object enUsFile() { throw new TodoPort("empires-server.py:en_us_file"); }
    public static Object questSettingsFile() { throw new TodoPort("empires-server.py:quest_settings_file"); }
    public static Object releases() { throw new TodoPort("empires-server.py:releases"); }
    public static Object friendsPage() { throw new TodoPort("empires-server.py:friends_page"); }
    public static Object loginPage() { throw new TodoPort("empires-server.py:login_page"); }
    public static Object getAvailAvatars() { throw new TodoPort("empires-server.py:get_avail_avatars"); }
    public static Object getAvailMotds() { throw new TodoPort("empires-server.py:get_avail_motds"); }
    public static Object newPlayerPage() { throw new TodoPort("empires-server.py:new_player_page"); }
    public static Object chooseAvatar(Object path) { throw new TodoPort("empires-server.py:choose_avatar"); }
    public static Object getAvatarPic() { throw new TodoPort("empires-server.py:get_avatar_pic"); }
    public static Object getMotd() { throw new TodoPort("empires-server.py:get_motd"); }
    public static Object changeLog() { throw new TodoPort("empires-server.py:change_log"); }
    public static Object templateImg(Object path) { throw new TodoPort("empires-server.py:template_img"); }
    public static Object templateJs(Object path) { throw new TodoPort("empires-server.py:template_js"); }
    public static Object templateCss(Object path) { throw new TodoPort("empires-server.py:template_css"); }
    public static Object sendSolAssets(Object path) { throw new TodoPort("empires-server.py:send_sol_assets"); }
    public static Object sendSolAssetsAlternate(Object path) { throw new TodoPort("empires-server.py:send_sol_assets_alternate"); }
    public static Object sendFromDirectoryMod(Object directory, Object filename, PyDict options) { throw new TodoPort("empires-server.py:send_from_directory_mod"); }
    public static Object languageEditor() { throw new TodoPort("empires-server.py:language_editor"); }
    public static Object handleMessage(Object message) { throw new TodoPort("empires-server.py:handle_message"); }
    public static Object handleMyCustomEvent(Object json) { throw new TodoPort("empires-server.py:handle_my_custom_event"); }
    public static Object deleteSave(Object message) { throw new TodoPort("empires-server.py:delete_save"); }
    public static Object serverErrorPage(Object error) { throw new TodoPort("empires-server.py:server_error_page"); }
    public static Object serializerInitPatch(Object self, Object app, Object format) { throw new TodoPort("empires-server.py:serializer_init_patch"); }
}
