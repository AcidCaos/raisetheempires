package com.rte.server.http;

import com.rte.server.Ctx;
import com.rte.server.game.SaveEditor;
import com.rte.server.game.SaveEngine;
import com.rte.server.py.*;
import com.rte.server.store.SessionStore;

import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Small HTTP/1.1 server on plain java.net sockets (no com.sun.net.httpserver: not on Android).
 * Mirrors the routes of empires-server.py that the game pages need.
 *
 * <p>Offline (the default) it listens on 127.0.0.1 only. {@link #setHosting(boolean)} rebinds it to 0.0.0.0 so other
 * devices on the same network can join (multiplayer host mode); switching hosting off rebinds to 127.0.0.1 and closes
 * the other devices' connections. The save editor, save import, medal menu and session wipe only answer requests from
 * this device (loopback).
 */
public final class HttpServer {
    private final File gameDir;
    private final SessionStore store;
    private final StaticFiles statics;
    private final int requestedPort;
    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;
    private Thread acceptThread;
    private volatile boolean hosting;
    private final Set<Socket> openSockets = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Player> players = new ConcurrentHashMap<>();
    /** One game call at a time across all sessions: a call may read and write other players' saves (neighbors,
     * invasions), and per-session locks taken in different orders by two players could deadlock. */
    private static final ReentrantLock GAME_LOCK = new ReentrantLock(true);

    /** Another device playing on this server (hosting). */
    public static final class Player {
        public final String address;
        public volatile String sid;
        public volatile String name;
        public volatile long lastSeen;
        Player(String address) { this.address = address; }
    }

    public static final String COOKIE_NAME = "session";
    private static final long COOKIE_LIFETIME_SECONDS = 520L * 7 * 24 * 3600; // permanent_session_lifetime

    public HttpServer(File gameDir, SessionStore store, int port) {
        this.gameDir = gameDir;
        this.store = store;
        this.statics = new StaticFiles(gameDir);
        this.requestedPort = port;
    }

    public SessionStore store() { return store; }

    public int port() { return server == null ? requestedPort : server.getLocalPort(); }

    public File gameDir() { return gameDir; }

    public synchronized void start() throws IOException {
        if (running) return;
        final AtomicInteger n = new AtomicInteger();
        pool = new ThreadPoolExecutor(0, 32, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread t = new Thread(r, "rte-http-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
        running = true;
        SaveEngine.savesProvider = gameSaves;
        SaveEngine.saveStorer = gameSaveStorer;
        bind(hosting);
    }

    /** Opens the listening socket (127.0.0.1, or 0.0.0.0 while hosting) and starts accepting on it. */
    private void bind(boolean everywhere) throws IOException {
        int port = server != null ? server.getLocalPort() : requestedPort;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(InetAddress.getByName(everywhere ? "0.0.0.0" : "127.0.0.1"), port), 64);
        server = ss;
        acceptThread = new Thread(() -> acceptLoop(ss), "rte-http-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (SaveEngine.savesProvider == gameSaves) SaveEngine.savesProvider = null;
        if (SaveEngine.saveStorer == gameSaveStorer) SaveEngine.saveStorer = null;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        if (pool != null) pool.shutdownNow();
        for (Socket s : openSockets) try { s.close(); } catch (IOException ignored) { }
    }

    // py: save_engine.py get_all_sessions / decode_save: every player's save on this server, for neighbors, visits and
    // invasions. Only user_object is used and changed there, so only that is copied (a save can hold big backups).
    private final java.util.function.Supplier<Object> gameSaves = () -> {
        PyList out = new PyList();
        for (Object[] row : store().all()) {
            PyDict session = (PyDict) row[1];
            if (!session.containsKey("user_object")) continue;
            PyDict save = new PyDict(session);
            save.put("user_object", Py.deepCopy(session.get("user_object")));
            save.put("session_id", row[0]);
            out.add(save);
        }
        return out;
    };

    // py: save_engine.py store_session. The current player's own save is written at the end of their request.
    private final java.util.function.Consumer<Object> gameSaveStorer = save -> {
        String sid = Py.str(Py.get(save, "session_id"));
        if (sid.equals(Ctx.sid())) return;
        PyDict session = store().load(sid);
        if (session == null) return;
        session.put("user_object", Py.get(save, "user_object"));
        try {
            store().save(sid, session);
        } catch (IOException e) {
            System.err.println("session save failed: " + e);
        }
    };

    public boolean isHosting() { return hosting; }

    private volatile String appKind = "";

    /** "ruffle" or "flash": which app serves the game here (players must join with the same app). */
    public void setAppKind(String kind) { appKind = kind == null ? "" : kind; }

    /** Multiplayer host mode on/off: listen on every network interface, or on 127.0.0.1 only. */
    public synchronized void setHosting(boolean on) throws IOException {
        if (on == hosting && running) return;
        hosting = on;
        if (!running) return;
        ServerSocket old = server;
        try { old.close(); } catch (IOException ignored) { }
        try {
            bind(on);
        } catch (IOException e) {
            hosting = false;
            bind(false);
            throw e;
        }
        if (!on) {
            for (Socket s : openSockets) {
                if (!s.getInetAddress().isLoopbackAddress()) try { s.close(); } catch (IOException ignored) { }
            }
            players.clear();
        }
    }

    /** Other devices that made a game call in the last minute (while hosting). */
    public List<Player> connectedPlayers() {
        long cutoff = System.currentTimeMillis() - 60_000;
        List<Player> out = new ArrayList<>();
        for (Player p : players.values()) if (p.lastSeen >= cutoff) out.add(p);
        out.sort(Comparator.comparing(p -> p.address));
        return out;
    }

    private void acceptLoop(ServerSocket ss) {
        while (running && server == ss) {
            try {
                final Socket s = ss.accept();
                if (!hosting && !s.getInetAddress().isLoopbackAddress()) { s.close(); continue; }
                s.setTcpNoDelay(true);
                s.setSoTimeout(60_000);
                pool.execute(() -> serve(s));
            } catch (IOException e) {
                if (running && server == ss) System.err.println("accept: " + e);
            }
        }
    }

    // ------------------------------------------------------------------ request/response model
    static final class Request {
        String method, target, path, rawQuery = "", version;
        InetAddress remote;
        Map<String, String> headers = new HashMap<>();
        Map<String, String> query = new LinkedHashMap<>();
        byte[] body = new byte[0];

        String cookie(String name) {
            String c = headers.get("cookie");
            if (c == null) return null;
            for (String part : c.split(";")) {
                String p = part.trim();
                int eq = p.indexOf('=');
                if (eq > 0 && p.substring(0, eq).equals(name)) return p.substring(eq + 1);
            }
            return null;
        }
    }

    static final class Response {
        int status = 200;
        String contentType = "text/plain; charset=utf-8";
        byte[] body = new byte[0];
        File file;                       // streamed instead of body when set
        InputStream stream;              // streamed instead of body when set (length: streamLength)
        long streamLength = -1;
        final List<String[]> headers = new ArrayList<>();
        Response header(String k, String v) { headers.add(new String[]{k, v}); return this; }
        static Response bytes(int status, String type, byte[] b) { Response r = new Response(); r.status = status; r.contentType = type; r.body = b; return r; }
        static Response text(int status, String type, String s) { return bytes(status, type, s.getBytes(StandardCharsets.UTF_8)); }
        static Response redirect(String to) { Response r = text(302, "text/html; charset=utf-8", ""); return r.header("Location", to); }
    }

    // ------------------------------------------------------------------ connection loop
    private void serve(Socket sock) {
        openSockets.add(sock);
        try (Socket s = sock) {
            InputStream in = new BufferedInputStream(s.getInputStream(), 16 * 1024);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 16 * 1024);
            while (running) {
                Request req;
                try {
                    req = readRequest(in, out);
                } catch (SocketTimeoutException | EOFException e) {
                    return;
                } catch (BadRequest e) {
                    write(out, Response.text(400, "text/plain", "Bad Request"), "GET", false);
                    return;
                }
                if (req == null) return;
                req.remote = s.getInetAddress();
                Response resp;
                try {
                    resp = route(req);
                } catch (Throwable t) {
                    System.err.println("500 " + req.method + " " + req.path + ": " + t);
                    resp = Response.text(500, "text/plain; charset=utf-8", "It went wrong\n" + t);
                }
                boolean keep = !"close".equalsIgnoreCase(req.headers.get("connection"))
                        && !"HTTP/1.0".equals(req.version);
                write(out, resp, req.method, keep);
                if (!keep) return;
            }
        } catch (IOException ignored) {
        } finally {
            openSockets.remove(sock);
        }
    }

    private static final class BadRequest extends Exception { }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 64 * 1024) break;
        }
        if (c < 0 && sb.length() == 0) throw new EOFException();
        return sb.toString();
    }

    private Request readRequest(InputStream in, OutputStream out) throws IOException, BadRequest {
        String line = readLine(in);
        while (line.isEmpty()) line = readLine(in);
        String[] p = line.split(" ");
        if (p.length < 2) throw new BadRequest();
        Request r = new Request();
        r.method = p[0].toUpperCase(Locale.ROOT);
        r.target = p[1];
        r.version = p.length > 2 ? p[2] : "HTTP/1.0";
        for (String h; !(h = readLine(in)).isEmpty(); ) {
            int c = h.indexOf(':');
            if (c <= 0) throw new BadRequest();
            r.headers.put(h.substring(0, c).trim().toLowerCase(Locale.ROOT), h.substring(c + 1).trim());
        }
        String t = r.target;
        int hash = t.indexOf('#');
        if (hash >= 0) t = t.substring(0, hash);
        if (t.startsWith("http://") || t.startsWith("https://")) { // absolute-form
            int slash = t.indexOf('/', t.indexOf("//") + 2);
            t = slash < 0 ? "/" : t.substring(slash);
        }
        int q = t.indexOf('?');
        String rawPath = q < 0 ? t : t.substring(0, q);
        r.rawQuery = q < 0 ? "" : t.substring(q + 1);
        r.path = percentDecode(rawPath, false);
        for (String kv : r.rawQuery.split("&")) {
            if (kv.isEmpty()) continue;
            int eq = kv.indexOf('=');
            String k = percentDecode(eq < 0 ? kv : kv.substring(0, eq), true);
            if (!r.query.containsKey(k)) r.query.put(k, eq < 0 ? "" : percentDecode(kv.substring(eq + 1), true));
        }
        String te = r.headers.get("transfer-encoding");
        if ("100-continue".equalsIgnoreCase(r.headers.get("expect"))) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            while (true) {
                String sz = readLine(in);
                int semi = sz.indexOf(';');
                if (semi >= 0) sz = sz.substring(0, semi);
                int n;
                try { n = Integer.parseInt(sz.trim(), 16); } catch (NumberFormatException e) { throw new BadRequest(); }
                if (n == 0) { while (!readLine(in).isEmpty()) { } break; }
                bo.write(readN(in, n));
                readLine(in);
            }
            r.body = bo.toByteArray();
        } else {
            String cl = r.headers.get("content-length");
            if (cl != null) {
                int n;
                try { n = Integer.parseInt(cl.trim()); } catch (NumberFormatException e) { throw new BadRequest(); }
                if (n < 0 || n > 64 * 1024 * 1024) throw new BadRequest();
                r.body = readN(in, n);
            }
        }
        return r;
    }

    private static byte[] readN(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int k = in.read(b, off, n - off);
            if (k < 0) throw new EOFException();
            off += k;
        }
        return b;
    }

    static String percentDecode(String s, boolean plus) {
        if (s.indexOf('%') < 0 && (!plus || s.indexOf('+') < 0)) return s;
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length() + 0 && isHex(s.charAt(i + 1)) && isHex(s.charAt(i + 2))) {
                bo.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                i += 2;
            } else if (c == '+' && plus) bo.write(' ');
            else { byte[] u = String.valueOf(c).getBytes(StandardCharsets.UTF_8); bo.write(u, 0, u.length); }
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private static boolean isHex(char c) { return Character.digit(c, 16) >= 0; }

    private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);

    private static String reason(int s) {
        switch (s) {
            case 200: return "OK"; case 204: return "No Content"; case 302: return "Found"; case 400: return "Bad Request";
            case 403: return "Forbidden"; case 404: return "Not Found"; case 405: return "Method Not Allowed";
            case 409: return "Conflict"; case 500: return "Internal Server Error";
            default: return "Status";
        }
    }

    private void write(OutputStream out, Response r, String method, boolean keep) throws IOException {
        if (r.stream != null && r.streamLength < 0) { // unknown size: read it (compressed APK entries are small)
            try (InputStream in = r.stream) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int k;
                while ((k = in.read(buf)) > 0) bo.write(buf, 0, k);
                r.body = bo.toByteArray();
            }
            r.stream = null;
        }
        long len = r.file != null ? r.file.length() : r.stream != null ? r.streamLength : r.body.length;
        StringBuilder h = new StringBuilder(256);
        h.append("HTTP/1.1 ").append(r.status).append(' ').append(reason(r.status)).append("\r\n");
        h.append("Date: ").append(HTTP_DATE.format(ZonedDateTime.now(ZoneOffset.UTC))).append("\r\n");
        if (r.status != 204) {
            h.append("Content-Type: ").append(r.contentType).append("\r\n");
            h.append("Content-Length: ").append(len).append("\r\n");
        }
        for (String[] kv : r.headers) h.append(kv[0]).append(": ").append(kv[1]).append("\r\n");
        h.append("Connection: ").append(keep ? "keep-alive" : "close").append("\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!"HEAD".equals(method) && r.status != 204) {
            if (r.file != null || r.stream != null) {
                try (InputStream fi = r.file != null ? new FileInputStream(r.file) : r.stream) {
                    byte[] buf = new byte[64 * 1024];
                    int k;
                    while ((k = fi.read(buf)) > 0) out.write(buf, 0, k);
                }
            } else out.write(r.body);
        } else if (r.stream != null) {
            r.stream.close();
        }
        out.flush();
    }

    // ------------------------------------------------------------------ routing
    private Response route(Request req) throws Exception {
        String p = req.path;
        boolean get = req.method.equals("GET") || req.method.equals("HEAD");
        boolean post = req.method.equals("POST");

        switch (p) {
            case "/gateway.php":
            case "/flashservices/gateway.php":
            case "/127.0.0.1flashservices/gateway.php":
            case "/files/empire-s.assets.zgncdn.com/assets/109338/127.0.0.1flashservices/gateway.php":
                if (!post) return Response.text(405, "text/plain", "Method Not Allowed").header("Allow", "POST");
                return gateway(req);
            case "/mobile":
            case "/mobile.html":
                if (!get) return Response.text(405, "text/plain", "Method Not Allowed").header("Allow", "GET, HEAD");
                return mobile(req);
            case "/flash":
            case "/flash.html":
                if (!get) return Response.text(405, "text/plain", "Method Not Allowed").header("Allow", "GET, HEAD");
                return gamePage(req, "flash.html");
            case "/manifest.webmanifest":
                return Response.text(200, "application/manifest+json", MobilePage.manifest());
            case "/127.0.0.1record_stats.php":
            case "/record_stats.php":
                return Response.text(204, "text/plain", "");
            case "/wipe_session":
                if (!local(req)) return forbidden();
                return wipeSession(req);
            case "/rte/add_cash":
                if (get) return Response.text(405, "text/plain", "POST only");
                if (!local(req)) return forbidden();
                return addCash(req);
            case "/save-editor":
                if (!local(req)) return forbidden();
                return Response.text(200, "text/html; charset=utf-8", SAVE_EDITOR_PAGE);
            case "/rte/save-editor":
                if (!local(req)) return forbidden();
                return saveEditor(req, post);
            case "/rte/status":
                return Response.text(200, "application/json", Json.dump(Py.dict("hosting", hosting, "app", appKind,
                        "players", (long) connectedPlayers().size(), "version", com.rte.server.game.Server.version,
                        "build", BUILD)));
            case "/rte/profile":
                return profile(req);
            case "/rte/new-empire":
                if (!post) return Response.text(405, "text/plain", "POST only");
                return newEmpire(req);
            case "/rte/avatar":
                if (!post) return Response.text(405, "text/plain", "POST only");
                return chooseAvatar(req);
            case "/rte/bring-save":
                if (!post) return Response.text(405, "text/plain", "POST only");
                return bringSave(req);
            case "/":
                return Response.redirect("/mobile");
            default:
        }
        if (!get) return Response.text(404, "text/plain; charset=utf-8", "Not Found");
        String rel = StaticFiles.map(p);
        if (rel != null && !rel.isEmpty()) {
            // Language picked in the game's settings (rte_lang cookie): "en" = the game's own text file,
            // another code = that translation mod's file (on disk, or in the APK for the big language mods).
            String texts = rel.equals(StaticFiles.TEXTS) ? StaticFiles.textsPath(req.cookie("rte_lang")) : null;
            if (texts != null && statics.base(texts) == null && !inApk(texts)) texts = StaticFiles.TEXTS; // not built
            if (texts != null) rel = texts;
            File f = texts != null ? statics.base(rel) : statics.resolve(rel);
            if (f != null) {
                Response r = new Response();
                r.contentType = StaticFiles.mimeOf(rel);
                if (r.contentType.startsWith("text/")) r.contentType += "; charset=utf-8";
                r.file = f;
                r.header("Cache-Control", "no-cache");
                return r;
            }
            StaticFiles.AssetSource apk = StaticFiles.apk;
            InputStream in = apk != null && !rel.contains("..") ? apk.open(rel) : null;
            if (in != null) { // not unpacked: straight from the APK (other devices playing on this one)
                Response r = new Response();
                r.contentType = StaticFiles.mimeOf(rel);
                if (r.contentType.startsWith("text/")) r.contentType += "; charset=utf-8";
                r.stream = in;
                r.streamLength = apk.length(rel);
                r.header("Cache-Control", "no-cache");
                return r;
            }
        }
        return Response.text(404, "text/html; charset=utf-8", "<!doctype html><title>404 Not Found</title><h1>Not Found</h1>");
    }

    private static boolean inApk(String rel) {
        StaticFiles.AssetSource apk = StaticFiles.apk;
        if (apk == null) return false;
        try (InputStream in = apk.open(rel)) {
            return in != null;
        } catch (IOException e) {
            return false;
        }
    }

    /** Session handling shared by the non-asset routes (flask-session open/save). */
    private interface SessionWork { Response run(String sid, PyDict session) throws Exception; }

    private Response withSession(Request req, SessionWork work) throws Exception {
        GAME_LOCK.lock();
        try {
            return withSessionLocked(req.cookie(COOKIE_NAME), work);
        } finally {
            GAME_LOCK.unlock();
        }
    }

    private Response withSessionLocked(String cookie, SessionWork work) throws Exception {
        String lockSid = SessionStore.validSid(cookie) ? cookie : null;
        ReentrantLock lock = lockSid != null ? store.lockFor(lockSid) : null;
        if (lock != null) lock.lock();
        try {
            SessionStore.Opened o = store.open(cookie);
            ReentrantLock lock2 = null;
            if (lock == null || !o.sid.equals(lockSid)) {
                lock2 = store.lockFor(o.sid);
                lock2.lock();
            }
            try {
                Response resp;
                try {
                    resp = work.run(o.sid, o.session);
                } finally {
                    try { store.save(o.sid, o.session); } catch (IOException e) { System.err.println("session save failed: " + e); }
                }
                if (SessionStore.isNonEmpty(o.session)) {
                    ZonedDateTime exp = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(COOKIE_LIFETIME_SECONDS);
                    resp.header("Set-Cookie", COOKIE_NAME + "=" + o.sid + "; Expires=" + HTTP_DATE.format(exp) + "; Path=/");
                    resp.header("Vary", "Cookie");
                }
                return resp;
            } finally {
                if (lock2 != null) lock2.unlock();
            }
        } finally {
            if (lock != null) lock.unlock();
        }
    }

    private static boolean local(Request req) { return req.remote == null || req.remote.isLoopbackAddress(); }

    private static Response forbidden() {
        return Response.text(403, "text/plain; charset=utf-8", "Only the device that hosts the game can do this.");
    }

    /** Work on a session from inside the app (save editor screen, save import): same locks as a request, and the
     * session is the current request's (Ctx), so the ported Python code can run. */
    public interface SessionFn<T> { T run(String sid, PyDict session) throws Exception; }

    public <T> T withSession(String sid, SessionFn<T> fn) throws Exception {
        final Object[] result = new Object[1];
        GAME_LOCK.lock();
        try {
            withSessionLocked(sid, (s, session) -> {
                Ctx.set(new Ctx(session, s, null));
                try {
                    result[0] = fn.run(s, session);
                } finally {
                    Ctx.clear();
                }
                return Response.text(200, "text/plain", "");
            });
        } finally {
            GAME_LOCK.unlock();
        }
        @SuppressWarnings("unchecked") T t = (T) result[0];
        return t;
    }

    /**
     * Replaces the save of session sid (or of a new session if sid is null or unknown) with an imported one.
     * The current save is first written to dataDir/backups/. Returns the sid the save is stored under (the app sets
     * it as the WebView's session cookie).
     */
    public String importSession(String sid, PyDict imported) throws IOException {
        GAME_LOCK.lock();
        try {
            String target = SessionStore.validSid(sid) ? sid : store.newSid();
            ReentrantLock l = store.lockFor(target);
            l.lock();
            try {
                PyDict current = store.load(target);
                if (current != null && SessionStore.isNonEmpty(current)) {
                    File dir = new File(store.dir().getParentFile(), "backups");
                    dir.mkdirs();
                    String stamp = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                    java.nio.file.Files.write(new File(dir, target + "-" + stamp + ".json").toPath(),
                            Json.dump(TaggedJson.dump(current), true).getBytes(StandardCharsets.UTF_8));
                }
                PyDict copy = (PyDict) Py.deepCopy(imported);
                if (!copy.containsKey("_permanent")) copy.put("_permanent", Boolean.TRUE);
                store.put(target, copy);
            } finally {
                l.unlock();
            }
            return target;
        } finally {
            GAME_LOCK.unlock();
        }
    }

    /** JSON save editor for this device (the app's save-editor screen uses the Java API directly; this is the same
     * for tools on the PC). GET: the editor data. POST: {"op": "save"|"restore"|"empire_points"|"patch"|
     * "unlock_quest"|"complete_quest"|"remove_quest", ...}. */
    private Response saveEditor(Request req, boolean post) throws Exception {
        return withSession(req, (sid, session) -> {
            Ctx.set(new Ctx(session, sid, req.query));
            try {
                if (!post) return json(200, SaveEditor.editorData());
                Object body = Json.parse(new String(req.body, StandardCharsets.UTF_8));
                runSaveEditorOp(body);
                return json(200, Py.dict("ok", Boolean.TRUE));
            } catch (SaveEditor.NoSave e) {
                return json(409, Py.dict("ok", Boolean.FALSE, "error", e.getMessage()));
            } catch (RuntimeException e) {
                return json(400, Py.dict("ok", Boolean.FALSE, "error", String.valueOf(e)));
            } finally {
                Ctx.clear();
            }
        });
    }

    /** One save-editor operation (see saveEditor); the current request's session must be set (Ctx). */
    public static void runSaveEditorOp(Object body) {
        String op = Py.str(Py.get(body, "op", ""));
        switch (op) {
            case "save": SaveEditor.saveSavegame(Py.get(body, "savegame"), Py.str(Py.get(body, "message", ""))); break;
            case "restore": SaveEditor.restoreBackup((int) Py.asLong(Py.get(body, "index"))); break;
            case "empire_points": SaveEditor.addEmpirePoints(Py.asLong(Py.get(body, "amount", 10000L))); break;
            case "patch": SaveEditor.patch(Py.str(Py.get(body, "path")), Py.get(body, "value", null)); break;
            case "unlock_quest": SaveEditor.unlockQuest(Py.str(Py.get(body, "quest"))); break;
            case "complete_quest": SaveEditor.completeQuest(Py.str(Py.get(body, "quest"))); break;
            case "remove_quest": SaveEditor.removeQuest(Py.str(Py.get(body, "quest"))); break;
            default: throw new IllegalArgumentException("unknown save editor op " + op);
        }
    }

    private static Response json(int status, Object value) {
        return Response.text(status, "application/json; charset=utf-8", Json.dump(value));
    }

    /** Build stamp of the game files (the app sets it): joining devices with the same build serve the host's static
     * files from their own APK. */
    public static volatile String BUILD = "";

    /** A joining player brings their own save: it becomes (or replaces) their session on this server. Only their own
     * session (by cookie) is ever replaced; a backup of it is kept. */
    private Response bringSave(Request req) throws Exception {
        Object v;
        try {
            v = TaggedJson.load(Json.parse(new String(req.body, StandardCharsets.UTF_8)));
        } catch (RuntimeException e) {
            return json(400, Py.dict("ok", Boolean.FALSE, "error", "not a save game"));
        }
        if (!(v instanceof PyDict) || !((PyDict) v).containsKey("user_object"))
            return json(400, Py.dict("ok", Boolean.FALSE, "error", "not a save game"));
        PyDict save = (PyDict) v;
        save.remove("backup"); // the player's backups stay on their own device
        String cookie = req.cookie(COOKIE_NAME);
        String sid = importSession(store.exists(cookie) ? cookie : null, save);
        ZonedDateTime exp = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(COOKIE_LIFETIME_SECONDS);
        return json(200, Py.dict("ok", Boolean.TRUE, "sid", sid))
                .header("Set-Cookie", COOKIE_NAME + "=" + sid + "; Expires=" + HTTP_DATE.format(exp) + "; Path=/");
    }

    /** The player's empire on this server (by cookie), for the join screen and the avatar setting. */
    private Response profile(Request req) throws Exception {
        return withSession(req, (sid, session) -> {
            Object userInfo = Py.get(Py.get(session, "user_object", new PyDict()), "userInfo", new PyDict());
            return json(200, Py.dict("exists", session.containsKey("user_object"), "name", Py.get(userInfo, "worldName", null),
                    "level", Py.get(Py.get(userInfo, "player", new PyDict()), "level", null),
                    "avatar", Py.get(session, "profilePic", null), "avatars", new PyList(Avatars.LIST)));
        });
    }

    // py: empires-server.py new_player_page + choose_avatar ("Create New Empire"): a new save with the chosen avatar.
    // The game itself fills it when it loads. The player's earlier empire, if any, stays on this server.
    private Response newEmpire(Request req) throws Exception {
        String avatar = req.query.get("avatar");
        if (!Avatars.LIST.contains(avatar)) return json(400, Py.dict("ok", Boolean.FALSE, "error", "no such avatar"));
        GAME_LOCK.lock();
        try {
            String sid = store.newSid();
            PyDict session = SessionStore.blankSession();
            session.put("profilePic", avatar);
            store.saveNow(sid, session);
            ZonedDateTime exp = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(COOKIE_LIFETIME_SECONDS);
            return json(200, Py.dict("ok", Boolean.TRUE, "sid", sid))
                    .header("Set-Cookie", COOKIE_NAME + "=" + sid + "; Expires=" + HTTP_DATE.format(exp) + "; Path=/");
        } finally {
            GAME_LOCK.unlock();
        }
    }

    // py: empires-server.py choose_avatar, for the player's own save
    private Response chooseAvatar(Request req) throws Exception {
        String avatar = req.query.get("name");
        if (!Avatars.LIST.contains(avatar)) return json(400, Py.dict("ok", Boolean.FALSE, "error", "no such avatar"));
        return withSession(req, (sid, session) -> {
            session.put("profilePic", avatar);
            return json(200, Py.dict("ok", Boolean.TRUE));
        });
    }

    /** Opened when the game page finds an invalid save: the app shows its own save-editor screen. */
    private static final String SAVE_EDITOR_PAGE = "<!doctype html><html><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Save editor</title></head>"
            + "<body style=\"background:#0b1830;color:#f3e3b0;font-family:sans-serif;text-align:center;padding-top:15vh\">"
            + "<h2>Your save game needs fixing</h2><p>Open the menu and pick <b>Save editor</b> to restore a backup.</p>"
            + "<script>try{RteApp.openSaveEditor()}catch(e){}</script></body></html>";

    private Response wipeSession(Request req) throws Exception {
        return withSession(req, (sid, session) -> {
            session.clear();
            session.put("_permanent", Boolean.TRUE);
            return Response.redirect("/login.html");
        });
    }

    /** Medal ("cash") menu on the mobile page: adds n medals to the save; the page then tells the game. */
    private Response addCash(Request req) throws Exception {
        long n;
        try { n = Long.parseLong(req.query.get("n")); } catch (Exception e) { return Response.text(400, "text/plain", "bad n"); }
        if (n <= 0 || n > 1_000_000) return Response.text(400, "text/plain", "bad n");
        return withSession(req, (sid, session) -> {
            Object uo = session.get("user_object");
            Object ui = uo instanceof Map ? ((Map<?, ?>) uo).get("userInfo") : null;
            Object pl = ui instanceof Map ? ((Map<?, ?>) ui).get("player") : null;
            if (!(pl instanceof PyDict)) return Response.text(409, "text/plain", "no save loaded");
            PyDict player = (PyDict) pl;
            long cash = player.get("cash") instanceof Number ? ((Number) player.get("cash")).longValue() : 0L;
            long now = Math.min(cash + n, com.rte.server.game.Server.MAX_GAME_INT); // the game stores EP as a 32-bit int
            player.put("cash", now);
            return Response.text(200, "text/plain", String.valueOf(now));
        });
    }

    // py: empires-server.py:175 mobile
    private Response mobile(Request req) throws Exception {
        return gamePage(req, "mobile.html");
    }

    /** A game page: mobile.html (Ruffle) or flash.html (Flash Player), like empires-server.py's home/mobile routes. */
    private Response gamePage(Request req, String template) throws Exception {
        return withSession(req, (sid, session) -> {
            String host = req.headers.get("host");
            if (host == null) host = "127.0.0.1:" + port();
            // A new player gets their session (and cookie) with the page, not with the first game call: the page already
            // tells the game the player's id, which is worked out from the session.
            if (!SessionStore.isNonEmpty(session)) session.put("profilePic", null);
            String html = MobilePage.render(gameDir, store, sid, session, "http://" + host + "/", template);
            if (html == null) return Response.redirect("/save-editor");
            return Response.text(200, "text/html; charset=utf-8", html);
        });
    }

    // py: empires-server.py:830 post_gateway
    private Response gateway(Request req) throws Exception {
        final long[] sendAt = {System.nanoTime()};
        Response response = withSession(req, (sid, session) -> {
            PyDict before = (PyDict) Py.deepCopy(session);
            if (!local(req)) notePlayer(req, sid, session);
            Ctx.set(new Ctx(session, sid, req.query));
            try {
                byte[] out = callPostGateway(req.body);
                Object delay = Ctx.g().get("answer_delay");
                if (delay != null) sendAt[0] = System.nanoTime() + (long) (Py.asDouble(delay) * 1e9);
                return Response.bytes(200, "application/x-amf", out);
            } catch (Throwable t) {
                Throwable c = t;
                while (c instanceof InvocationTargetException && c.getCause() != null) c = c.getCause();
                System.err.println("gateway error: " + c);
                // The client sends a failed batch again (up to 4 times). Keeping the half that worked would do it twice,
                // e.g. place the same building two times.
                session.clear();
                session.putAll(before);
                return Response.text(500, "text/plain; charset=utf-8", "It went wrong\n" + c);
            } finally {
                Ctx.clear();
            }
        });
        // py: delay_answer. The save is already written and unlocked by now, so other requests don't wait.
        long wait = sendAt[0] - System.nanoTime();
        if (wait > 0) Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
        return response;
    }

    private void notePlayer(Request req, String sid, PyDict session) {
        String address = req.remote.getHostAddress();
        Player p = players.computeIfAbsent(address, Player::new);
        p.sid = sid;
        Object name = null;
        try {
            name = Py.get(Py.get(Py.get(session, "user_object", null), "userInfo", null), "worldName", null);
        } catch (RuntimeException ignored) {
        }
        p.name = name != null ? Py.str(name) : null;
        p.lastSeen = System.currentTimeMillis();
    }

    private static volatile Method gatewayMethod;

    private static byte[] callPostGateway(byte[] body) throws Throwable {
        Method m = gatewayMethod;
        if (m == null) {
            Class<?> c = Class.forName("com.rte.server.game.Server");
            try {
                m = c.getMethod("postGateway", byte[].class);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("Server.postGateway(byte[]) is not available yet");
            }
            gatewayMethod = m;
        }
        try {
            Object r = m.invoke(null, (Object) body);
            if (r instanceof byte[]) return (byte[]) r;
            throw new IllegalStateException("postGateway returned " + (r == null ? "null" : r.getClass().getName()));
        } catch (InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }
}
