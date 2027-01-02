package com.rte.shell;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.rte.server.http.HttpServer;
import com.rte.server.py.Json;
import com.rte.server.py.Py;
import com.rte.server.py.TaggedJson;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Multiplayer on the local network. Host: this phone's game server is opened to the local network (off by
 * default: only this phone can reach it), other phones with the same app join it and each plays their own save on
 * this phone, next to each other as neighbors. Join: pick a game found on the network (or type its address).
 */
final class MultiplayerPanel extends GamePanel {
    private final LinearLayout hostCard, joinCard;
    private Lan.Finder finder;
    private List<Lan.Game> found = java.util.Collections.emptyList();
    private boolean bringSave;
    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            renderHost();
            activity.ui.postDelayed(this, 2000);
        }
    };

    MultiplayerPanel(GameActivity a) {
        super(a, "Multiplayer", 0.92f, 0.92f, false);
        LinearLayout cols = GameUi.row(c);
        cols.setGravity(Gravity.TOP);
        hostCard = GameUi.card(c, true);
        joinCard = GameUi.card(c, true);
        ScrollView hs = new ScrollView(c), js = new ScrollView(c);
        hs.addView(hostCard, new ViewGroup.LayoutParams(-1, -2));
        js.addView(joinCard, new ViewGroup.LayoutParams(-1, -2));
        cols.addView(hs, GameUi.margins(GameUi.lp(0, -1, 1), 0, 0, GameUi.dp(c, 6), 0));
        cols.addView(js, GameUi.margins(GameUi.lp(0, -1, 1), GameUi.dp(c, 6), 0, 0, 0));
        content.addView(cols, GameUi.lp(-1, -1));
        HostService.onStoppedFromNotification = () -> a.ui.post(this::renderHost);
        setOnClosed(() -> {
            a.ui.removeCallbacks(refresher);
            if (finder != null) finder.stop();
        });
    }

    @Override
    protected void onShown() {
        renderHost();
        renderJoin();
        activity.ui.postDelayed(refresher, 2000);
        if (activity.joinedHost() == null && !hosting()) startFinder();
    }

    private boolean hosting() { return activity.server() != null && activity.server().isHosting(); }

    private void startFinder() {
        if (finder != null) return;
        finder = new Lan.Finder(activity, games -> { found = games; renderJoin(); });
        finder.start();
    }

    // ------------------------------------------------------------------ host

    private void renderHost() {
        hostCard.removeAllViews();
        hostCard.addView(GameUi.text(c, "Host a game", 17, GameUi.GOLD_LIGHT, true));
        boolean on = hosting();
        String ip = Lan.localAddress();
        String address = ip != null ? ip + ":" + activity.serverPort() : null;
        TextView state = GameUi.body(c, on ? "Hosting \u2014 players on the same Wi-Fi can join at\n" + address
                : "Offline \u2014 only you can play on this phone.");
        hostCard.addView(state, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 6), 0, GameUi.dp(c, 8)));
        if (activity.joinedHost() != null) {
            hostCard.addView(GameUi.text(c, "Leave the game you joined to host your own.", 12, GameUi.TEXT_DIM, false));
            return;
        }
        TextView toggle = GameUi.button(c, on ? "Stop hosting" : "Start hosting", on ? GameUi.Kind.RED : GameUi.Kind.GREEN,
                v -> setHosting(!on));
        hostCard.addView(toggle);
        if (on) {
            hostCard.addView(GameUi.label(c, "Players"), GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 10), 0, GameUi.dp(c, 4)));
            List<HttpServer.Player> players = activity.server().connectedPlayers();
            if (players.isEmpty()) hostCard.addView(GameUi.text(c, "Nobody has joined yet.", 13, GameUi.TEXT_DIM, false));
            for (HttpServer.Player p : players) {
                hostCard.addView(GameUi.body(c, "\u2022 " + (p.name != null ? p.name : "New player") + "  (" + p.address + ")"));
            }
            hostCard.addView(GameUi.text(c, "Each player keeps their own empire on this phone and sees the others as neighbors. "
                    + "Keep this phone on Wi-Fi; the game keeps running when the screen is off.", 12, GameUi.TEXT_DIM, false),
                    GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 8), 0, 0));
        } else if (ip == null) {
            hostCard.addView(GameUi.text(c, "Connect to Wi-Fi (or turn on this phone's hotspot) to host.", 12, GameUi.TEXT_DIM, false),
                    GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 8), 0, 0));
        }
    }

    private void setHosting(boolean on) {
        if (on && Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7302);
        }
        new Thread(() -> {
            String error = null;
            try {
                activity.server().setHosting(on);
                if (on) {
                    String ip = Lan.localAddress();
                    String name = worldName();
                    Lan.announce(activity, name, activity.serverPort(), activity.appKind(), HttpServer.BUILD);
                    HostService.start(activity, (ip != null ? ip : "this phone") + ":" + activity.serverPort());
                } else {
                    Lan.stopAnnouncing(activity);
                    HostService.stop(activity);
                }
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String err = error;
            activity.ui.post(() -> {
                if (err != null) GamePanel.message(activity, "Multiplayer", "Could not " + (on ? "start" : "stop") + " hosting: " + err);
                else GameUi.success();
                if (on && finder != null) { finder.stop(); finder = null; }
                renderHost();
                renderJoin();
            });
        }, "rte-hosting").start();
    }

    /** The host's world name, for the game list on other phones. */
    private String worldName() {
        String sid = activity.localSid();
        if (sid == null) return "Empires & Allies";
        try {
            Object n = activity.server().withSession(sid, (s, session) ->
                    Py.get(Py.get(Py.get(session, "user_object", null), "userInfo", null), "worldName", null));
            return n != null ? Py.str(n) : "Empires & Allies";
        } catch (Exception e) {
            return "Empires & Allies";
        }
    }

    // ------------------------------------------------------------------ join

    private void renderJoin() {
        joinCard.removeAllViews();
        joinCard.addView(GameUi.text(c, "Join a game", 17, GameUi.GOLD_LIGHT, true));
        String joined = activity.joinedHost();
        if (joined != null) {
            joinCard.addView(GameUi.body(c, "You are playing on " + joined + "."), GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 6), 0, GameUi.dp(c, 8)));
            joinCard.addView(GameUi.button(c, "Leave and play my own game", GameUi.Kind.RED, v -> {
                close();
                activity.setJoinedHost(null, false);
            }));
            return;
        }
        if (hosting()) {
            joinCard.addView(GameUi.body(c, "Stop hosting to join another phone's game."), GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 6), 0, 0));
            return;
        }
        joinCard.addView(GameUi.label(c, "Games on this Wi-Fi"), GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 6), 0, GameUi.dp(c, 4)));
        int shown = 0;
        for (Lan.Game g : found) {
            if (!activity.appKind().equals(g.app)) continue;
            shown++;
            LinearLayout r = GameUi.row(c);
            LinearLayout names = GameUi.column(c);
            names.addView(GameUi.text(c, g.name, 15, GameUi.TEXT, true));
            names.addView(GameUi.text(c, g.address(), 11, GameUi.TEXT_DIM, false));
            r.addView(names, GameUi.lp(0, -2, 1));
            r.addView(GameUi.button(c, "Join", GameUi.Kind.GREEN, v -> join(g.address())));
            joinCard.addView(r, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 3), 0, GameUi.dp(c, 3)));
        }
        if (shown == 0) joinCard.addView(GameUi.text(c, "Searching\u2026 (the host must have \"Start hosting\" on)", 13, GameUi.TEXT_DIM, false));

        joinCard.addView(GameUi.label(c, "Or type the host's address"), GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 10), 0, GameUi.dp(c, 4)));
        LinearLayout manual = GameUi.row(c);
        EditText address = GameUi.input(c, "192.168.1.20:" + activity.serverPort(), false);
        address.setText(activity.prefs().getString("last_host", ""));
        manual.addView(address, GameUi.lp(0, -2, 1));
        manual.addView(GameUi.button(c, "Join", GameUi.Kind.GREEN, v -> {
            String s = address.getText().toString().trim();
            if (s.isEmpty()) return;
            if (!s.contains(":")) s = s + ":" + activity.serverPort();
            activity.prefs().edit().putString("last_host", s).apply();
            join(s);
        }), GameUi.margins(GameUi.lp(-2, -2), GameUi.dp(c, 6), 0, 0, 0));
        joinCard.addView(manual);
        TextView bring = GameUi.button(c, (bringSave ? "\u2611" : "\u2610") + "  Bring my save", bringSave ? GameUi.Kind.ORANGE : GameUi.Kind.DARK, v -> {
            bringSave = !bringSave;
            renderJoin();
        });
        joinCard.addView(bring, GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 8), 0, 0));
        joinCard.addView(GameUi.text(c, bringSave ? "Your empire from this phone is copied to the host and you play it there "
                + "(your copy here stays as it is)." : "You create a new empire on the host, or continue the one you have there.", 12, GameUi.TEXT_DIM, false));
    }

    private void join(String hostAndPort) {
        final GamePanel waiting = GamePanel.message(activity, "Joining", "Connecting to " + hostAndPort + "\u2026");
        new Thread(() -> {
            String error = null;
            boolean sameBuild = false;
            Object profile = null;
            try {
                Object status = Json.parse(http("GET", "http://" + hostAndPort + "/rte/status", null, null));
                String app = Py.str(Py.get(status, "app", ""));
                if (!app.equals(activity.appKind())) {
                    error = "That is a game of " + (app.equals("flash") ? "Empires & Allies Flash" : app.equals("ruffle")
                            ? "Empires & Allies Ruffle" : "another app") + ". Join it with the same app as the host.";
                } else {
                    sameBuild = HttpServer.BUILD.equals(Py.str(Py.get(status, "build", "")));
                    if (bringSave) bring(hostAndPort);
                    else profile = profileOn(hostAndPort);
                }
            } catch (Exception e) {
                error = "Could not reach " + hostAndPort + ". Check that both phones are on the same Wi-Fi and the host has hosting on.";
            }
            final String err = error;
            final boolean same = sameBuild;
            final Object mine = profile;
            activity.ui.post(() -> {
                if (waiting != null) waiting.close();
                if (err != null) {
                    GamePanel.message(activity, "Multiplayer", err);
                    return;
                }
                if (mine == null) activity.setJoinedHost(hostAndPort, same);
                else if (Py.truthy(Py.get(mine, "exists", null))) askWhichEmpire(hostAndPort, same, mine);
                else createEmpire(hostAndPort, same);
            });
        }, "rte-join").start();
    }

    /** This phone's empire on the host, or null if the host's app is too old to tell. */
    private static Object profileOn(String hostAndPort) {
        String url = "http://" + hostAndPort + "/";
        String sid = GameActivity.cookieValue(android.webkit.CookieManager.getInstance().getCookie(url), HttpServer.COOKIE_NAME);
        try {
            return Json.parse(http("GET", url + "rte/profile", null, sid != null ? HttpServer.COOKIE_NAME + "=" + sid : null));
        } catch (Exception e) {
            return null;
        }
    }

    private void askWhichEmpire(String hostAndPort, boolean same, Object profile) {
        GamePanel p = new GamePanel(activity, "Your empire", 0.6f, -1, false);
        TextView t = GameUi.body(c, "You already have an empire on this host: " + Py.str(Py.get(profile, "name", ""))
                + ", level " + Py.str(Py.get(profile, "level", 1L)) + ".");
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, GameUi.dp(c, 6), 0, GameUi.dp(c, 12));
        p.content.addView(t);
        LinearLayout r = GameUi.row(c);
        r.setGravity(Gravity.CENTER);
        r.addView(GameUi.button(c, "Create New Empire", GameUi.Kind.BLUE, v -> { p.close(); createEmpire(hostAndPort, same); }),
                GameUi.margins(GameUi.lp(-2, -2), 0, 0, GameUi.dp(c, 12), 0));
        r.addView(GameUi.button(c, "Continue", GameUi.Kind.GREEN, v -> activity.setJoinedHost(hostAndPort, same)));
        p.content.addView(r);
        p.show();
    }

    /** "Create New Empire" of the desktop version: pick an avatar, and the host makes a new save for this phone. */
    private void createEmpire(String hostAndPort, boolean same) {
        GamePanel p = new GamePanel(activity, "Create New Empire", 0.8f, -1, false);
        p.content.addView(GameUi.label(c, "Choose your avatar"));
        boolean[] busy = new boolean[1];
        p.content.addView(AvatarGrid.create(activity, null, avatar -> {
            if (busy[0]) return;
            busy[0] = true;
            new Thread(() -> {
                String error = null;
                try {
                    Object result = Json.parse(http("POST", "http://" + hostAndPort + "/rte/new-empire?avatar=" + avatar, "", null));
                    Object sid = Py.get(result, "sid", null);
                    if (sid == null) throw new IllegalStateException(Py.str(Py.get(result, "error", "the host refused")));
                    setHostSid(hostAndPort, Py.str(sid));
                } catch (Exception e) {
                    error = e.getMessage() != null ? e.getMessage() : e.toString();
                }
                final String err = error;
                activity.ui.post(() -> {
                    busy[0] = false;
                    if (err != null) GamePanel.message(activity, "Multiplayer", "Could not create your empire: " + err);
                    else activity.setJoinedHost(hostAndPort, same);
                });
            }, "rte-new-empire").start();
        }));
        p.show();
    }

    /** Which save this phone plays on the host. */
    private static void setHostSid(String hostAndPort, String sid) {
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.setCookie("http://" + hostAndPort + "/", HttpServer.COOKIE_NAME + "=" + sid + "; Path=/; Max-Age=314496000");
        cm.flush();
    }

    /** Copies this phone's save to the host as this player's save there (the host keeps the session cookie). */
    private void bring(String hostAndPort) throws Exception {
        String sid = activity.localSid();
        if (sid == null) return;
        String body = activity.server().withSession(sid, (s, session) -> Json.dump(TaggedJson.dump(session), true));
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        String url = "http://" + hostAndPort + "/";
        String cookie = GameActivity.cookieValue(cm.getCookie(url), HttpServer.COOKIE_NAME);
        Object result = Json.parse(http("POST", "http://" + hostAndPort + "/rte/bring-save", body,
                cookie != null ? HttpServer.COOKIE_NAME + "=" + cookie : null));
        Object newSid = Py.get(result, "sid", null);
        if (newSid == null) throw new IllegalStateException(Py.str(Py.get(result, "error", "the host refused the save")));
        setHostSid(hostAndPort, Py.str(newSid));
    }

    static String http(String method, String url, String body, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(4000);
        c.setReadTimeout(60000);
        if (cookie != null) c.setRequestProperty("Cookie", cookie);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = c.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        int code = c.getResponseCode();
        try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            }
            String text = bo.toString("UTF-8");
            if (code >= 400 && !text.startsWith("{")) throw new IllegalStateException("HTTP " + code);
            return text;
        } finally {
            c.disconnect();
        }
    }
}
