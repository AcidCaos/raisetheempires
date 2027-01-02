package com.rte.shell;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.rte.server.Main;
import com.rte.server.http.HttpServer;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * The game screen both apps share: unpacks the game, runs the game server (Java port of Raise The Empires) inside
 * the app, shows the loading screen until the game has loaded, and puts the menu (save editor, save import,
 * multiplayer, settings) on top of the game. The app decides how the game itself is shown (Ruffle in a WebView, or
 * the Flash Player plugin) by implementing the abstract methods.
 */
public abstract class GameActivity extends Activity {
    protected static final String TAG = "EmpiresApp";

    // ------------------------------------------------------------------ what the app provides

    /** Port of the in-app server (different per app, so both apps can run at the same time). */
    protected abstract int serverPort();

    /** The game page on the server, e.g. "/mobile" (Ruffle) or "/flash" (Flash Player). */
    protected abstract String gamePagePath();

    /** "ruffle" or "flash": players can only join a host running the same app. */
    protected abstract String appKind();

    /** Shown under the title on the loading screen. */
    protected abstract String splashSubtitle();

    /** Creates the view that shows the game (added to the stage once the server runs). */
    protected abstract View createGameView();

    /** Loads (or reloads) the game page at url. */
    protected abstract void loadGame(String url);

    /** The game is hidden (a panel is open over it / the app goes to the background) or visible again. */
    protected abstract void setGamePaused(boolean paused);

    /** Opens the game's settings. */
    protected abstract void openSettings();

    /** true: the stage is 16:9 in the middle of the screen with black bars on wider phones (Flash Player). */
    protected boolean lockAspect16x9() { return false; }

    // ------------------------------------------------------------------ state

    private static volatile boolean serverStarted;
    private static volatile String serverError;

    protected final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private AspectStage stage;
    private SplashView splash;
    private TextView menuButton;
    private GamePanel.Host panels;
    private View gameView;
    private LocalAssets localAssets;
    private volatile boolean gameLoaded;
    /** host:port of the game this device has joined, or null for its own game. */
    private volatile String joinedHost;
    private int pausedBy;

    public GamePanel.Host panels() { return panels; }

    public LocalAssets localAssets() { return localAssets; }

    public File gameDir() { return new File(getFilesDir(), "game"); }

    public File dataDir() { return new File(getFilesDir(), "data"); }

    public HttpServer server() { return Main.server(); }

    public SharedPreferences prefs() { return getSharedPreferences("rte_app", MODE_PRIVATE); }

    public int screenWidth() {
        int w = root != null ? root.getWidth() : 0;
        return w > 0 ? w : getResources().getDisplayMetrics().widthPixels;
    }

    public int screenHeight() {
        int h = root != null ? root.getHeight() : 0;
        return h > 0 ? h : getResources().getDisplayMetrics().heightPixels;
    }

    /** URL of the game server the game page comes from (this device's, or the host's when joined). */
    public String serverUrl() {
        String j = joinedHost;
        return j != null ? "http://" + j : "http://127.0.0.1:" + serverPort();
    }

    public String gameUrl() {
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        return serverUrl() + gamePagePath() + (debuggable ? "?perf=1" : "");
    }

    public String joinedHost() { return joinedHost; }

    /** Calls the game server this device plays on (its own, or the joined host's) as the player. Not on the UI thread. */
    public String callServer(String method, String path) throws Exception {
        String url = serverUrl();
        String sid = cookieValue(CookieManager.getInstance().getCookie(url + "/"), HttpServer.COOKIE_NAME);
        return MultiplayerPanel.http(method, url + path, "POST".equals(method) ? "" : null,
                sid != null ? HttpServer.COOKIE_NAME + "=" + sid : null);
    }

    /** Joined a host whose game files are the same build as ours (its static files can be read from our APK). */
    public boolean joinedSameBuild() { return joinedHost != null && sameVersionAsHost; }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setBackgroundDrawableResource(android.R.color.black);
        if (Build.VERSION.SDK_INT >= 28) {
            w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        GameUi.initSounds(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        stage = new AspectStage(this, lockAspect16x9());
        root.addView(stage, GameUi.fill());

        menuButton = buildMenuButton();
        menuButton.setVisibility(View.GONE);
        int s = GameUi.dp(this, 40);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(s, s, Gravity.BOTTOM | Gravity.START);
        mp.leftMargin = GameUi.dp(this, 6);
        mp.bottomMargin = GameUi.dp(this, 6);
        stage.addOverlay(menuButton, mp);

        splash = new SplashView(this, splashSubtitle());
        root.addView(splash, GameUi.fill());

        FrameLayout layer = GamePanel.Host.newLayer(this);
        root.addView(layer, GameUi.fill());
        panels = new GamePanel.Host(layer);
        panels.setOnEmpty(() -> pauseGame(false));

        hideSystemBars();
        localAssets = null;
        new Thread(this::bootstrap, "rte-bootstrap").start();
    }

    private TextView buildMenuButton() {
        TextView b = GameUi.text(this, "\u2630", 19, GameUi.BROWN, true);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFE9A6, 0xFFD59A2C});
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(GameUi.dp(this, 2), GameUi.GOLD_DARK);
        b.setBackground(g);
        b.setAlpha(0.85f);
        b.setClickable(true);
        b.setOnClickListener(v -> { GameUi.click(); openMenu(); });
        return b;
    }

    private void bootstrap() {
        try {
            File gameDir = gameDir();
            GameFiles.extractIfNeeded(getAssets(), gameDir, (text, pct) -> splashStatus(text + "\u2026 " + pct + "%", pct));
            localAssets = new LocalAssets(gameDir, getAssets());
            HttpServer.BUILD = GameFiles.readFirstLine(new File(gameDir, ".extracted"));
            final android.content.res.AssetManager am = getAssets();
            com.rte.server.http.StaticFiles.apk = new com.rte.server.http.StaticFiles.AssetSource() {
                @Override public java.io.InputStream open(String rel) {
                    try { return am.open("game/" + rel, android.content.res.AssetManager.ACCESS_STREAMING); }
                    catch (IOException e) { return null; }
                }
                @Override public long length(String rel) {
                    try (android.content.res.AssetFileDescriptor fd = am.openFd("game/" + rel)) { return fd.getLength(); }
                    catch (IOException e) { return -1; } // compressed entry: size unknown
                }
            };
            if (!serverStarted) {
                serverStarted = true;
                splashStatus("Starting the game server\u2026", -1);
                Thread server = new Thread(() -> {
                    try {
                        Main.start(gameDir.getAbsolutePath(), dataDir().getAbsolutePath(), serverPort());
                        Main.server().setAppKind(appKind());
                    } catch (Throwable t) {
                        Log.e(TAG, "Server crashed", t);
                        serverError = String.valueOf(t);
                    }
                }, "rte-server");
                server.setDaemon(true);
                server.start();
            }
            splashStatus("Starting the game server\u2026", -1);
            long deadline = System.currentTimeMillis() + 240_000;
            while (Main.server() == null || !portOpen(serverPort())) {
                if (serverError != null) throw new RuntimeException("Server error:\n" + serverError);
                if (System.currentTimeMillis() > deadline) throw new RuntimeException("The game server did not start within 4 minutes.");
                Thread.sleep(300);
            }
            ui.post(this::showGame);
        } catch (Throwable t) {
            Log.e(TAG, "Startup failed", t);
            ui.post(() -> GamePanel.message(this, "Could not start", String.valueOf(t.getMessage() != null ? t.getMessage() : t)));
        }
    }

    private static boolean portOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void showGame() {
        if (gameView == null) {
            gameView = createGameView();
            stage.setGame(gameView);
        }
        splashStatus("Loading your empire\u2026", 5);
        loadGame(gameUrl());
        // in case the page never reports that the game has loaded
        ui.postDelayed(() -> { if (!gameLoaded) onGameLoaded(); }, 180_000);
    }

    protected void splashStatus(String text, int pct) {
        ui.post(() -> {
            if (splash == null) return;
            splash.setStatus(text);
            splash.setProgress(pct);
        });
    }

    /** The game page says the game is ready: the loading screen goes, the menu button comes. */
    protected void onGameLoaded() {
        ui.post(() -> {
            gameLoaded = true;
            if (splash != null) {
                splash.setProgress(100);
                SplashView s = splash;
                splash = null;
                ui.postDelayed(s::dismiss, 250);
            }
            menuButton.setVisibility(View.VISIBLE);
        });
    }

    /** Reloads the game page (after the save changed, joining/leaving a game, ...) with the loading screen. */
    public void reloadGame() {
        ui.post(() -> {
            panels.closeAll();
            gameLoaded = false;
            if (splash == null) {
                splash = new SplashView(this, splashSubtitle());
                root.addView(splash, root.indexOfChild(panelsLayer()), GameUi.fill());
            }
            menuButton.setVisibility(View.GONE);
            splashStatus(joinedHost != null ? "Joining " + joinedHost + "\u2026" : "Loading your empire\u2026", 5);
            if (localAssets != null) localAssets.setJoinedHost(joinedHost != null && sameVersionAsHost ? joinedHost : null);
            loadGame(gameUrl());
            ui.postDelayed(() -> { if (!gameLoaded) onGameLoaded(); }, 180_000);
        });
    }

    private View panelsLayer() { return root.getChildAt(root.getChildCount() - 1); }

    private volatile boolean sameVersionAsHost;

    /** Join another device's game (null: back to this device's own game). */
    public void setJoinedHost(String hostAndPort, boolean sameVersion) {
        joinedHost = hostAndPort;
        sameVersionAsHost = sameVersion;
        reloadGame();
    }

    /** Pause the game while a panel covers it (true); every panel closed resumes it (false). */
    public void pauseGame(boolean paused) {
        if (paused) {
            if (pausedBy++ == 0) setGamePaused(true);
        } else if (pausedBy > 0) {
            pausedBy = 0;
            setGamePaused(false);
        }
    }

    // ------------------------------------------------------------------ menu

    public void openMenu() {
        if (!panels.isEmpty()) return;
        pauseGame(true);
        new MenuPanel(this).show();
    }

    public void openSaveEditor() {
        if (joinedHost != null) {
            GamePanel.message(this, "Save editor", "You are playing on " + joinedHost
                    + ". Only the host can edit saves there. Leave the game (Multiplayer) to edit your own save.");
            return;
        }
        pauseGame(true);
        new SaveEditorPanel(this).show();
    }

    /** Empire Points added by "Get Empire Points" in the game menu (the desktop page's button adds 10,000). */
    static final long EMPIRE_POINTS_PER_CLICK = 100;

    /** "Get Empire Points" in the game menu: adds EMPIRE_POINTS_PER_CLICK to this device's save (with a backup, like
     * the desktop page's /gazillionaire), then reloads the game so it shows them. */
    public void getEmpirePoints() {
        if (joinedHost != null) {
            GamePanel.message(this, "Get Empire Points", "You are playing on " + joinedHost
                    + ". Leave the game (Multiplayer) to add Empire Points to your own save.");
            return;
        }
        String sid = localSid();
        if (sid == null || server() == null) {
            GamePanel.message(this, "Get Empire Points", "Start the game first.");
            return;
        }
        new Thread(() -> {
            try {
                server().withSession(sid, (s, session) -> {
                    com.rte.server.game.SaveEditor.addEmpirePoints(EMPIRE_POINTS_PER_CLICK);
                    return null;
                });
                ui.post(() -> {
                    GameUi.success();
                    reloadGame();
                });
            } catch (Exception e) {
                ui.post(() -> GamePanel.message(this, "Get Empire Points", "Could not add Empire Points: "
                        + (e.getMessage() != null ? e.getMessage() : e)));
            }
        }, "get-empire-points").start();
    }

    public void openImport() {
        if (joinedHost != null) {
            GamePanel.message(this, "Import save", "Leave the multiplayer game first (Multiplayer \u2192 Leave).");
            return;
        }
        pauseGame(true);
        new ImportPanel(this).show();
    }

    public void openMultiplayer() {
        pauseGame(true);
        new MultiplayerPanel(this).show();
    }

    // ------------------------------------------------------------------ the session (save) of this device

    /** The session cookie the game page uses on this device's server (= which save is played), or null. */
    public String localSid() {
        String c = CookieManager.getInstance().getCookie("http://127.0.0.1:" + serverPort() + "/");
        return cookieValue(c, HttpServer.COOKIE_NAME);
    }

    static String cookieValue(String cookies, String name) {
        if (cookies == null) return null;
        for (String part : cookies.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).equals(name)) return p.substring(eq + 1);
        }
        return null;
    }

    public void setLocalSid(String sid) {
        CookieManager cm = CookieManager.getInstance();
        cm.setCookie("http://127.0.0.1:" + serverPort() + "/", HttpServer.COOKIE_NAME + "=" + sid + "; Path=/; Max-Age=314496000");
        cm.flush();
    }

    // ------------------------------------------------------------------ page bridge

    /** window.RteApp in the game page. */
    public final class PageBridge {
        @JavascriptInterface public boolean isApp() { return true; }
        @JavascriptInterface public String kind() { return appKind(); }
        @JavascriptInterface public void progress(int pct, String message) {
            if (!gameLoaded) splashStatus(message == null || message.isEmpty() ? "Loading your empire\u2026" : message, Math.max(5, Math.min(99, pct)));
        }
        @JavascriptInterface public void gameLoaded() { onGameLoaded(); }
        @JavascriptInterface public void openMenu() { ui.post(GameActivity.this::openMenu); }
        @JavascriptInterface public void openSaveEditor() { ui.post(GameActivity.this::openSaveEditor); }
        /** A page setting chosen in the app's settings screen ("" when not set). */
        @JavascriptInterface public String setting(String key) { return prefs().getString("page_" + key, ""); }
    }

    /** Stores a page setting (read by the game page through RteApp.setting). */
    public void setPageSetting(String key, String value) { prefs().edit().putString("page_" + key, value).apply(); }

    public String pageSetting(String key, String dflt) {
        String v = prefs().getString("page_" + key, "");
        return v.isEmpty() ? dflt : v;
    }

    public PageBridge pageBridge() { return new PageBridge(); }

    // ------------------------------------------------------------------ system UI

    @SuppressWarnings("deprecation")
    protected void hideSystemBars() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush(); // the cookie is which save is played
        new Thread(Main::flushSaves, "rte-flush").start(); // the app may be closed while in the background
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (panels.back()) return;
        if (gameLoaded) openMenu();
        else moveTaskToBack(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        ImportPanel.onActivityResult(this, requestCode, resultCode, data);
    }

    // ------------------------------------------------------------------ stage

    /** Holds the game view: the whole screen, or a centered 16:9 box with black bars (lockAspect16x9). */
    static final class AspectStage extends FrameLayout {
        private final boolean lock;
        private final FrameLayout box;

        AspectStage(Activity a, boolean lock16x9) {
            super(a);
            lock = lock16x9;
            setBackgroundColor(Color.BLACK);
            box = new FrameLayout(a);
            box.setBackgroundColor(Color.BLACK);
            addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }

        void setGame(View v) { box.addView(v, 0, GameUi.fill()); }

        void addOverlay(View v, FrameLayout.LayoutParams lp) { box.addView(v, lp); }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec), h = MeasureSpec.getSize(heightMeasureSpec);
            if (lock && w > 0 && h > 0) {
                int bw = w, bh = h;
                if (w * 9 > h * 16) bw = h * 16 / 9; // wider than 16:9 (20:9, 21:9): bars left and right
                else if (w * 9 < h * 16) bh = w * 9 / 16; // narrower (4:3 tablets): bars top and bottom
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) box.getLayoutParams();
                if (lp.width != bw || lp.height != bh) {
                    lp.width = bw;
                    lp.height = bh;
                    box.setLayoutParams(lp);
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }
}
