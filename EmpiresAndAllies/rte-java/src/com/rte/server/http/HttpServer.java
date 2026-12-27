package com.rte.server.http;

import com.rte.server.Ctx;
import com.rte.server.py.PyDict;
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
 * Mirrors the routes of empires-server.py that the mobile page needs.
 */
public final class HttpServer {
    private final File gameDir;
    private final SessionStore store;
    private final StaticFiles statics;
    private final SaveMenu saves;
    private final int requestedPort;
    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;
    private Thread acceptThread;

    public static final String COOKIE_NAME = "session";
    private static final long COOKIE_LIFETIME_SECONDS = 520L * 7 * 24 * 3600; // permanent_session_lifetime

    public HttpServer(File gameDir, SessionStore store, int port) {
        this.gameDir = gameDir;
        this.store = store;
        this.statics = new StaticFiles(gameDir);
        this.saves = new SaveMenu(store);
        this.requestedPort = port;
    }

    public SessionStore store() { return store; }

    public int port() { return server == null ? requestedPort : server.getLocalPort(); }

    public synchronized void start() throws IOException {
        if (running) return;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), requestedPort), 64);
        final AtomicInteger n = new AtomicInteger();
        pool = new ThreadPoolExecutor(0, 32, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread t = new Thread(r, "rte-http-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
        running = true;
        acceptThread = new Thread(this::acceptLoop, "rte-http-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        if (pool != null) pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket s = server.accept();
                s.setTcpNoDelay(true);
                s.setSoTimeout(60_000);
                pool.execute(() -> serve(s));
            } catch (IOException e) {
                if (running) System.err.println("accept: " + e);
            }
        }
    }

    // ------------------------------------------------------------------ request/response model
    static final class Request {
        String method, target, path, rawQuery = "", version;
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
        final List<String[]> headers = new ArrayList<>();
        Response header(String k, String v) { headers.add(new String[]{k, v}); return this; }
        static Response bytes(int status, String type, byte[] b) { Response r = new Response(); r.status = status; r.contentType = type; r.body = b; return r; }
        static Response text(int status, String type, String s) { return bytes(status, type, s.getBytes(StandardCharsets.UTF_8)); }
        static Response redirect(String to) { Response r = text(302, "text/html; charset=utf-8", ""); return r.header("Location", to); }
    }

    // ------------------------------------------------------------------ connection loop
    private void serve(Socket sock) {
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
            case 403: return "Forbidden"; case 404: return "Not Found"; case 405: return "Method Not Allowed"; case 500: return "Internal Server Error";
            default: return "Status";
        }
    }

    private void write(OutputStream out, Response r, String method, boolean keep) throws IOException {
        long len = r.file != null ? r.file.length() : r.body.length;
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
            if (r.file != null) {
                try (InputStream fi = new FileInputStream(r.file)) {
                    byte[] buf = new byte[64 * 1024];
                    int k;
                    while ((k = fi.read(buf)) > 0) out.write(buf, 0, k);
                }
            } else out.write(r.body);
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
            case "/manifest.webmanifest":
                return Response.text(200, "application/manifest+json", MobilePage.manifest());
            case "/127.0.0.1record_stats.php":
            case "/record_stats.php":
                return Response.text(204, "text/plain", "");
            case "/wipe_session":
                return wipeSession(req);
            case "/rte/add_cash":
                if (get) return Response.text(405, "text/plain", "POST only");
                return addCash(req);
            case "/":
                return Response.redirect("/menu");
            case "/menu":
                if (!get) return Response.text(405, "text/plain", "Method Not Allowed").header("Allow", "GET, HEAD");
                return Response.bytes(200, "text/html; charset=utf-8",
                        java.nio.file.Files.readAllBytes(new File(gameDir, "templates/menu.html").toPath())).header("Cache-Control", "no-cache");
            default:
        }
        if (p.startsWith("/rte/save/")) {
            // Another web page open on the phone must not be able to change the saves.
            String origin = req.headers.get("origin");
            if (post && origin != null && !origin.equals("http://" + req.headers.get("host")))
                return Response.text(403, "text/plain", "wrong origin");
            return saves.handle(p.substring(10), get, req);
        }
        if (!get) return Response.text(404, "text/plain; charset=utf-8", "Not Found");
        String rel = StaticFiles.map(p);
        if (rel != null && !rel.isEmpty()) {
            File f = statics.resolve(rel);
            // Language picked in the mobile settings: "en" skips the bahasa-indonesia mod's en_US.xml.
            if (rel.equals("assets/29oct2012/en_US.xml") && "en".equals(req.cookie("rte_lang"))) f = statics.base(rel);
            if (f != null) {
                Response r = new Response();
                r.contentType = StaticFiles.mimeOf(rel);
                if (r.contentType.startsWith("text/")) r.contentType += "; charset=utf-8";
                r.file = f;
                r.header("Cache-Control", "no-cache");
                return r;
            }
        }
        return Response.text(404, "text/html; charset=utf-8", "<!doctype html><title>404 Not Found</title><h1>Not Found</h1>");
    }

    /** Session handling shared by the non-asset routes (flask-session open/save). */
    private interface SessionWork { Response run(String sid, PyDict session) throws Exception; }

    private Response withSession(Request req, SessionWork work) throws Exception {
        String cookie = req.cookie(COOKIE_NAME);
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
                    setCookie(resp, o.sid);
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

    /** Makes sid the save that /mobile and the game's calls use. */
    static Response setCookie(Response resp, String sid) {
        ZonedDateTime exp = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(COOKIE_LIFETIME_SECONDS);
        return resp.header("Set-Cookie", COOKIE_NAME + "=" + sid + "; Expires=" + HTTP_DATE.format(exp) + "; Path=/");
    }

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
            player.put("cash", cash + n);
            return Response.text(200, "text/plain", String.valueOf(cash + n));
        });
    }

    // py: empires-server.py:175 mobile
    private Response mobile(Request req) throws Exception {
        return withSession(req, (sid, session) -> {
            String host = req.headers.get("host");
            if (host == null) host = "127.0.0.1:" + port();
            String html = MobilePage.render(gameDir, sid, session, "http://" + host + "/");
            if (html == null) return Response.redirect("/save-editor");
            return Response.text(200, "text/html; charset=utf-8", html);
        });
    }

    // py: empires-server.py:830 post_gateway
    private Response gateway(Request req) throws Exception {
        return withSession(req, (sid, session) -> {
            Ctx.set(new Ctx(session, sid, req.query));
            try {
                byte[] out = callPostGateway(req.body);
                return Response.bytes(200, "application/x-amf", out);
            } catch (Throwable t) {
                Throwable c = t;
                while (c instanceof InvocationTargetException && c.getCause() != null) c = c.getCause();
                System.err.println("gateway error: " + c);
                return Response.text(500, "text/plain; charset=utf-8", "It went wrong\n" + c);
            } finally {
                Ctx.clear();
            }
        });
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
