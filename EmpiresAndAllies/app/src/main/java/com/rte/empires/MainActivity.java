package com.rte.empires;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.Uri;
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
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;


import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Unpacks the game (first launch), runs the Raise The Empires game server (Java port) inside the app
 * with Chaquopy, and shows the game page (Ruffle) in a fullscreen WebView.
 */
public class MainActivity extends Activity {
    private static final String TAG = "EmpiresApp";
    private static final int PORT = 5005;
    private static final String GAME_URL = "http://127.0.0.1:" + PORT + "/mobile";

    private static volatile boolean serverThreadStarted = false;
    private static volatile String serverError = null;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private WebView webView;
    private LinearLayout loadingView;
    private TextView statusText;
    private ProgressBar progressBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        buildLoadingView();
        hideSystemBars();

        new Thread(this::bootstrap, "rte-bootstrap").start();
    }

    // ---------------------------------------------------------------- startup sequence

    private void bootstrap() {
        try {
            File gameDir = new File(getFilesDir(), "game");
            extractGameIfNeeded(gameDir);

            if (!serverThreadStarted) {
                serverThreadStarted = true;
                status("Starting game server…", -1);
                final File dataDir = new File(getFilesDir(), "data");
                Thread server = new Thread(() -> {
                    try {
                        // One-time import of saves made by the old Python version of the app.
                        LegacySaves.importIfNeeded(gameDir, dataDir);
                        com.rte.server.Main.start(gameDir.getAbsolutePath(), dataDir.getAbsolutePath(), PORT);
                    } catch (Throwable t) {
                        Log.e(TAG, "Server crashed", t);
                        serverError = String.valueOf(t);
                    }
                }, "rte-server");
                server.setDaemon(true);
                server.start();
            }

            status("Starting game server…", -1);
            long deadline = System.currentTimeMillis() + 240_000;
            while (!portOpen()) {
                if (serverError != null) throw new RuntimeException("Server error:\n" + serverError);
                if (System.currentTimeMillis() > deadline)
                    throw new RuntimeException("The game server did not start within 4 minutes.");
                Thread.sleep(400);
            }
            ui.post(this::showGame);
        } catch (Throwable t) {
            Log.e(TAG, "Startup failed", t);
            ui.post(() -> showError(String.valueOf(t.getMessage() != null ? t.getMessage() : t)));
        }
    }

    private static boolean portOpen() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Copies the game files from the APK to internal storage. On later app updates only files
     * whose checksum changed are copied again (the save game is never touched).
     */
    private void extractGameIfNeeded(File gameDir) throws IOException {
        AssetManager am = getAssets();
        List<String> paths = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        List<String> sums = new ArrayList<>();
        String buildId;
        StringBuilder indexText = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(am.open("game.index"), StandardCharsets.UTF_8))) {
            buildId = r.readLine();
            indexText.append(buildId).append('\n');
            String line;
            while ((line = r.readLine()) != null) {
                indexText.append(line).append('\n');
                String[] parts = line.split("\t");
                if (parts.length < 2) continue;
                paths.add(parts[0]);
                sizes.add(Long.parseLong(parts[1]));
                sums.add(parts.length > 2 ? parts[2] : "");
            }
        }
        File marker = new File(gameDir, ".extracted");
        if (marker.exists() && buildId.equals(readText(marker))) return;

        // What is already on disk from a previous version (path -> size + checksum).
        java.util.Map<String, String> installed = new java.util.HashMap<>();
        File oldIndex = new File(gameDir, ".index");
        if (marker.exists() && oldIndex.exists()) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new java.io.FileInputStream(oldIndex), StandardCharsets.UTF_8))) {
                r.readLine();
                String line;
                while ((line = r.readLine()) != null) {
                    String[] parts = line.split("\t");
                    if (parts.length >= 3) installed.put(parts[0], parts[1] + "\t" + parts[2]);
                }
            }
        }

        long total = 0;
        List<Integer> todo = new ArrayList<>();
        for (int i = 0; i < paths.size(); i++) {
            String have = installed.get(paths.get(i));
            File out = new File(gameDir, paths.get(i));
            boolean same = have != null && !sums.get(i).isEmpty()
                    && have.equals(sizes.get(i) + "\t" + sums.get(i))
                    && out.isFile() && out.length() == sizes.get(i);
            if (!same) {
                todo.add(i);
                total += sizes.get(i);
            }
        }

        marker.delete(); // if we get interrupted, the next launch redoes the copy

        // Remove files an older version unpacked that are no longer needed on disk
        // (they are now read from the APK, or were dropped). Save data is never listed.
        java.util.Set<String> keep = new java.util.HashSet<>(paths);
        for (String old : installed.keySet()) {
            if (!keep.contains(old)) new File(gameDir, old).delete();
        }
        for (String dir : new String[]{"assets/sol_assets_octdict", "assets/sol_assets_unknown",
                "assets/sol_assets_old", "assets/sol_assets_dict1_only", "assets/32995", "assets/cooking",
                "templates/js", "templates/img", "mods/gameRevision_107829_settings",
                "mods/gameRevision_107829_swf", "mods/gameRevision_57372"}) {
            deleteTree(new File(gameDir, dir));
        }
        for (String f : new String[]{"assets/ZGame.109338.swf", "assets/ZGame.109338_tracer.swf",
                "assets/ZGame.109338_tracer2.swf", "assets/ZGame.109338_tracer2a.swf",
                "assets/ZGame.109338_tracer_old.swf", "assets/zh_CN.xml",
                "assets/29oct2012/gameSettings.xml", "assets/29oct2012/gameSettings_placeholders.xml",
                "assets/29oct2012/gameSettings_with_fixes.xml", "assets/29oct2012/questSettings.xml",
                "assets/29oct2012/questSettings_with_fixes.xml"}) {
            new File(gameDir, f).delete();
        }
        long done = 0;
        byte[] buf = new byte[256 * 1024];
        String msg = installed.isEmpty() ? "Unpacking game files (first launch only)…" : "Updating game files…";
        status(msg, 0);
        for (int k = 0; k < todo.size(); k++) {
            int i = todo.get(k);
            File out = new File(gameDir, paths.get(i));
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                throw new IOException("Cannot create " + parent);
            try (InputStream in = am.open("game/" + paths.get(i), AssetManager.ACCESS_STREAMING);
                 OutputStream os = new FileOutputStream(out)) {
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            done += sizes.get(i);
            if (k % 10 == 0 || k == todo.size() - 1) {
                int pct = total > 0 ? (int) (done * 100 / total) : 100;
                status(msg + " " + pct + "%", pct);
            }
        }
        try (OutputStream os = new FileOutputStream(oldIndex)) {
            os.write(indexText.toString().getBytes(StandardCharsets.UTF_8));
        }
        try (OutputStream os = new FileOutputStream(marker)) {
            os.write(buildId.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        f.delete();
    }

    private static String readText(File f) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
            String l = r.readLine();
            return l == null ? "" : l;
        } catch (IOException e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- UI

    private void buildLoadingView() {
        loadingView = new LinearLayout(this);
        loadingView.setOrientation(LinearLayout.VERTICAL);
        loadingView.setGravity(Gravity.CENTER);
        loadingView.setBackgroundColor(Color.rgb(0x1b, 0x1b, 0x3a));
        int pad = dp(32);
        loadingView.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Empires & Allies");
        title.setTextColor(Color.rgb(0xff, 0xc8, 0x3d));
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);
        loadingView.addView(title);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(360), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(24);
        loadingView.addView(progressBar, lp);

        statusText = new TextView(this);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(15);
        statusText.setGravity(Gravity.CENTER);
        statusText.setText("Loading…");
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(16);
        loadingView.addView(statusText, tp);

        root.addView(loadingView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void status(String text, int percent) {
        ui.post(() -> {
            statusText.setText(text);
            if (percent < 0) {
                progressBar.setIndeterminate(true);
            } else {
                progressBar.setIndeterminate(false);
                progressBar.setProgress(percent);
            }
        });
    }

    private void showError(String message) {
        root.removeAllViews();
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(13);
        int pad = dp(24);
        tv.setPadding(pad, pad, pad, pad);
        tv.setTextIsSelectable(true);
        tv.setText("Could not start the game.\n\n" + message);
        sv.addView(tv);
        root.addView(sv);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void showGame() {
        if (webView != null) return;
        WebView.setWebContentsDebuggingEnabled(true); // chrome://inspect on the PC for debugging
        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " EmpiresApp/1");
        CookieManager.getInstance().setAcceptCookie(true);

        final LocalAssets localAssets = new LocalAssets(new File(getFilesDir(), "game"), getAssets());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // Static game files are served straight from disk; only the page and the
                // game's server calls go to the game server.
                try {
                    return localAssets.intercept(request);
                } catch (Throwable t) {
                    Log.w(TAG, "local asset failed: " + request.getUrl(), t);
                    return null;
                }
            }


            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if ("127.0.0.1".equals(u.getHost()) || "localhost".equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG + "-js", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });

        root.addView(webView, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Debug builds show the FPS / server-time readout.
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        webView.loadUrl(debuggable ? GAME_URL + "?perf=1" : GAME_URL);
        // Keep the loading screen briefly so the page has time to paint, then remove it.
        ui.postDelayed(() -> root.removeView(loadingView), 1500);
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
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

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush(); // keep the login cookie = keep your save
        if (webView != null) webView.onPause();
        // Write pending save changes now (the app may be closed while in the background).
        new Thread(com.rte.server.Main::flushSaves, "rte-flush").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // Don't close the game (it would reload); just go to the background.
        moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
