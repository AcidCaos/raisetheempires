package app.flashbrowser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.rte.shell.GameActivity;
import com.rte.shell.GamePanel;
import com.rte.shell.LocalAssets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;

/**
 * Empires &amp; Allies Flash: the original game SWF in Adobe Flash Player 16 (libflashplayer.so, 32-bit ARM) through
 * FlashBrowser's NPAPI plugin host. The game page (templates/flash.html) runs in a WebView; each SWF embed is drawn
 * by a {@link FlashView} placed over it. The stage is locked to 16:9, with black bars on wider phones.
 */
public class MainActivity extends GameActivity implements FlashHost {
    private FlashRuntime runtime;
    private String embedScript;
    private FrameLayout pageRoot;
    private FrameLayout overlay;
    private TapFirstFrameLayout fullScreenLayer;
    private WebView webView;
    private boolean documentStartScript;
    private final SparseArray<FlashView> embeds = new SparseArray<>();
    private int fullScreenInstance = -1;
    private View fullScreenView;
    private long rendererGoneAt;
    private boolean active = true;
    private String lastUrl;

    @Override protected int serverPort() { return 5006; }

    @Override protected String gamePagePath() { return "/flash"; }

    @Override protected String appKind() { return "flash"; }

    @Override protected String splashSubtitle() { return "Flash Player edition"; }

    @Override protected boolean lockAspect16x9() { return true; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        runtime = FlashRuntime.init(this);
        runtime.attach(this);
        embedScript = readAsset("flash_embed.js");
        // The game's files come from the APK / unpacked game, not through the game server (like the WebView's).
        NetworkLoader.localFiles = this::openLocalFile;
        String crash = FlashRuntime.takeCrashReport(this);
        if (crash != null) Log.w(TAG, "previous session: Flash crashed: " + crash);
        runtime.ensureLoaded(error -> {
            if (error != null) GamePanel.message(this, "Flash Player", "Flash Player could not start:\n" + error);
        });
    }

    /** A static game file for a URL of this phone's server (or a joined host with the same build), else null. */
    private InputStream openLocalFile(String url) throws IOException {
        LocalAssets assets = localAssets();
        if (assets == null) return null;
        Uri u = Uri.parse(url);
        String host = u.getHost(), joined = joinedHost();
        boolean ours = ("127.0.0.1".equals(host) || "localhost".equals(host)) && u.getPort() == serverPort();
        boolean hosts = joinedSameBuild() && joined != null && joined.equals(host + ":" + u.getPort());
        if (!ours && !hosts) return null;
        String path = u.getPath();
        if (path == null || path.endsWith("en_US.xml")) return null; // the server picks the language by cookie
        return assets.open(path);
    }

    // ------------------------------------------------------------------ the game view

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected View createGameView() {
        pageRoot = new FrameLayout(this);
        pageRoot.setBackgroundColor(Color.BLACK);
        createWebView();
        fullScreenLayer = new TapFirstFrameLayout(this, null);
        fullScreenLayer.setBackgroundColor(Color.BLACK);
        fullScreenLayer.setVisibility(View.GONE);
        pageRoot.addView(fullScreenLayer, new FrameLayout.LayoutParams(-1, -1));
        return pageRoot;
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void createWebView() {
        boolean debuggable = BuildConfig.DEBUG;
        WebView.setWebContentsDebuggingEnabled(debuggable);
        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setUserAgentString(s.getUserAgentString() + " EmpiresApp/1");
        CookieManager.getInstance().setAcceptCookie(true);
        webView.addJavascriptInterface(new JsBridge(this), "FlashBridge");
        webView.addJavascriptInterface(pageBridge(), "RteApp");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            // Per-frame embed positions without blocking the page (see FlashBrowser: compositor crash)
            WebViewCompat.addWebMessageListener(webView, "FlashBridgeAsync", Collections.singleton("*"),
                    (view, message, origin, isMainFrame, reply) -> onEmbedMessage(message.getData()));
        }
        documentStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        if (documentStartScript) {
            // Runs before page scripts, so the page sees "Shockwave Flash" installed.
            WebViewCompat.addDocumentStartJavaScript(webView, embedScript, Collections.singleton("*"));
        }
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                LocalAssets assets = localAssets();
                if (assets == null) return null;
                try {
                    return assets.intercept(request);
                } catch (Throwable t) {
                    return null;
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String host = u.getHost(), joined = joinedHost();
                if ("127.0.0.1".equals(host) || "localhost".equals(host)
                        || (joined != null && joined.equals(host + ":" + u.getPort()))) return false;
                openExternal(u);
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (view != webView) return;
                destroyAllEmbeds();
                if (!documentStartScript) view.evaluateJavascript(embedScript, null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != webView) return;
                if (!documentStartScript) view.evaluateJavascript(embedScript, null);
                view.evaluateJavascript("window.__fb && __fb.scan()", null);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // The page's renderer died (crash or killed for memory): rebuild the WebView and reload the game
                // instead of letting Android close the app. A second crash right away: let the player decide.
                Log.w(TAG, "WebView renderer gone (crashed=" + detail.didCrash() + ")");
                if (view != webView) return true;
                destroyAllEmbeds();
                pageRoot.removeView(webView);
                pageRoot.removeView(overlay);
                webView.destroy();
                webView = null;
                createWebView();
                long now = SystemClock.elapsedRealtime();
                boolean again = rendererGoneAt != 0 && now - rendererGoneAt < 30_000;
                rendererGoneAt = now;
                if (again) GamePanel.message(MainActivity.this, "Game stopped", "The game page keeps crashing. Use Menu \u2192 Reload game to try again.");
                else reloadGame();
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request.isForMainFrame() && joinedHost() != null) {
                    GamePanel.message(MainActivity.this, "Multiplayer", "Lost the connection to " + joinedHost() + ". Back to your own game.");
                    setJoinedHost(null, false);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (BuildConfig.DEBUG) Log.d(TAG + "-js", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        overlay = new FrameLayout(this);
        pageRoot.addView(webView, 0, new FrameLayout.LayoutParams(-1, -1));
        pageRoot.addView(overlay, 1, new FrameLayout.LayoutParams(-1, -1));
        if (!active) webView.onPause();
    }

    @Override
    protected void loadGame(String url) {
        if (webView == null) return;
        lastUrl = url;
        exitAnyFullScreen();
        destroyAllEmbeds();
        webView.loadUrl(url);
    }

    @Override
    protected void setGamePaused(boolean paused) { setActive(!paused); }

    /** Only a visible game runs: Flash is paused (off screen) while a panel covers it or the app is in the background. */
    private void setActive(boolean on) {
        if (active == on) return;
        active = on;
        if (webView == null) return;
        if (on) {
            webView.onResume();
            for (int i = 0; i < embeds.size(); i++) {
                FlashNative.nativeLifecycle(embeds.keyAt(i), FlashNative.LIFECYCLE_ON_SCREEN);
                FlashNative.nativeLifecycle(embeds.keyAt(i), FlashNative.LIFECYCLE_RESUME);
            }
        } else {
            for (int i = 0; i < embeds.size(); i++) {
                FlashNative.nativeLifecycle(embeds.keyAt(i), FlashNative.LIFECYCLE_OFF_SCREEN);
                FlashNative.nativeLifecycle(embeds.keyAt(i), FlashNative.LIFECYCLE_PAUSE);
            }
            webView.onPause();
        }
    }

    @Override
    protected void openSettings() {
        pauseGame(true);
        new FlashSettingsPanel(this).show();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onPause() {
        super.onPause();
        setActive(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        runtime.attach(this);
        if (panels().isEmpty()) setActive(true);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL && level < TRIM_MEMORY_UI_HIDDEN) {
            for (int i = 0; i < embeds.size(); i++) FlashNative.nativeLifecycle(embeds.keyAt(i), FlashNative.LIFECYCLE_FREE_MEMORY);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (fullScreenInstance >= 0) {
            exitAnyFullScreen();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        exitAnyFullScreen();
        destroyAllEmbeds();
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        runtime.detach(this);
        if (NetworkLoader.localFiles != null) NetworkLoader.localFiles = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------------ FlashHost: embeds

    @Override public Activity activity() { return this; }

    /** FlashBridgeAsync messages: "r,id,x,y,w,h,cssW,cssH" (embed moved) or "x,id" (removed). */
    private void onEmbedMessage(String data) {
        if (data == null) return;
        String[] f = data.split(",");
        try {
            if (f.length == 8 && f[0].equals("r")) {
                updateEmbedRect(Integer.parseInt(f[1]), Float.parseFloat(f[2]), Float.parseFloat(f[3]),
                        Float.parseFloat(f[4]), Float.parseFloat(f[5]), Float.parseFloat(f[6]), Float.parseFloat(f[7]));
            } else if (f.length == 2 && f[0].equals("x")) {
                removeEmbed(Integer.parseInt(f[1]));
            }
        } catch (NumberFormatException ignored) {
        }
    }

    @Override
    public void createEmbed(int id, String[] names, String[] values, String src, String pageUrl, int jsId) {
        if (embeds.get(id) != null || webView == null || overlay == null) return;
        String absSrc = NetworkLoader.resolve(pageUrl, src);
        FlashView v = new FlashView(this, id, names, values, absSrc, pageUrl, jsId);
        embeds.put(id, v);
        // the real size arrives with the first rect() call from flash_embed.js
        overlay.addView(v, new FrameLayout.LayoutParams(1, 1));
        if (!active) {
            FlashNative.nativeLifecycle(id, FlashNative.LIFECYCLE_OFF_SCREEN);
            FlashNative.nativeLifecycle(id, FlashNative.LIFECYCLE_PAUSE);
        }
        Log.i(TAG, "embed #" + id + " " + absSrc);
    }

    @Override
    public void updateEmbedRect(int id, float x, float y, float w, float h, float cssW, float cssH) {
        FlashView v = embeds.get(id);
        if (v == null) return;
        int wi = Math.max(1, Math.round(w)), hi = Math.max(1, Math.round(h));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (lp.width != wi || lp.height != hi) {
            lp.width = wi;
            lp.height = hi;
            v.setLayoutParams(lp);
        }
        v.setTranslationX(x);
        v.setTranslationY(y);
        v.setContentSize(Math.max(1, Math.round(cssW)), Math.max(1, Math.round(cssH)));
    }

    @Override
    public void removeEmbed(int id) {
        FlashView v = embeds.get(id);
        if (v == null) return;
        embeds.remove(id);
        if (fullScreenInstance == id) exitFullScreen(id);
        releaseVideoSurfaces(id);
        v.destroy();
        if (overlay != null) overlay.removeView(v);
        runtime.forgetInstance(id);
    }

    private void destroyAllEmbeds() {
        while (embeds.size() > 0) removeEmbed(embeds.keyAt(0));
    }

    @Override
    public WebView webViewForInstance(int instanceId) { return embeds.get(instanceId) != null ? webView : null; }

    @Override
    public void evaluateAsync(int instanceId, String js) {
        WebView wv = webViewForInstance(instanceId);
        if (wv != null) wv.evaluateJavascript(js, null);
    }

    // ------------------------------------------------------------------ FlashHost: plugin requests

    @Override
    public void navigateFromPlugin(int instanceId, String url, String target) {
        String abs = NetworkLoader.resolve(runtime.pageUrl(instanceId), url);
        if (abs.regionMatches(true, 0, "javascript:", 0, 11)) {
            if (webView != null) webView.evaluateJavascript(abs.substring(11), null);
            return;
        }
        Uri u = Uri.parse(abs);
        String host = u.getHost(), joined = joinedHost();
        boolean game = "127.0.0.1".equals(host) || "localhost".equals(host) || (joined != null && joined.equals(host + ":" + u.getPort()));
        if (game && !"_blank".equalsIgnoreCase(target) && !"_new".equalsIgnoreCase(target)) {
            if (webView != null) webView.loadUrl(abs);
        } else if (!game) {
            openExternal(u);
        }
    }

    private void openExternal(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void showKeyboard(int id, boolean show) {
        FlashView v = embeds.get(id);
        if (v != null) v.showKeyboard(show);
    }

    @Override
    public void setKeepScreenOn(boolean on) {
        // the game screen always keeps the screen on
    }

    @Override
    public void setContentInverted(int id, boolean inverted) {
        FlashView v = embeds.get(id);
        if (v != null) v.setContentInverted(inverted);
    }

    // ------------------------------------------------------------------ FlashHost: full screen

    @Override
    public void setFullScreenOrientation(int id, int anpOrientation) {
        // the game screen is always landscape
    }

    /** Flash asked for full screen (the game's full-screen button); it hands over its own view (FlashPaintSurface).
     * It fills the 16:9 stage, which is already the whole game area. */
    @Override
    public void enterFullScreen(int id, View pluginView) {
        if (fullScreenInstance >= 0) return;
        fullScreenInstance = id;
        fullScreenView = pluginView;
        if (pluginView != null) {
            if (pluginView.getParent() instanceof ViewGroup) ((ViewGroup) pluginView.getParent()).removeView(pluginView);
            int w = pageRoot.getWidth(), h = pageRoot.getHeight();
            fullScreenLayer.addView(pluginView, new FrameLayout.LayoutParams(-1, -1));
            fitFlashSurface(pluginView, w, h);
        }
        fullScreenLayer.setTapFirst(true);
        fullScreenLayer.setVisibility(View.VISIBLE);
    }

    /**
     * Flash's full-screen view only accepts a surface whose size equals the "screen size" it was last told through
     * nativeOrientationChanged, and only reports that when the orientation changes (Flash bug). Pin the surface to
     * the stage and report that size (see FlashBrowser's BrowserActivity.fitFlashSurface).
     */
    private void fitFlashSurface(View v, int w, int h) {
        if (!(v instanceof android.view.SurfaceView) || w <= 0 || h <= 0) return;
        ((android.view.SurfaceView) v).getHolder().setFixedSize(w, h);
        try {
            Class<?> c = v.getClass();
            java.lang.reflect.Field npp = c.getDeclaredField("npp");
            java.lang.reflect.Field valid = c.getDeclaredField("validNPP");
            java.lang.reflect.Field lock = c.getDeclaredField("nppLock");
            java.lang.reflect.Field last = c.getDeclaredField("mLastOrientation");
            java.lang.reflect.Method changed = c.getDeclaredMethod("nativeOrientationChanged", int.class, int.class, int.class, int.class);
            for (java.lang.reflect.AccessibleObject o : new java.lang.reflect.AccessibleObject[]{npp, valid, lock, last, changed}) o.setAccessible(true);
            @SuppressWarnings("deprecation")
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            synchronized (lock.get(v)) {
                if (valid.getBoolean(v)) changed.invoke(v, npp.getInt(v), rotation, w, h);
                last.setInt(v, rotation);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "cannot size Flash's full-screen surface", e);
        }
    }

    @Override
    public void exitFullScreen(int id) {
        if (fullScreenInstance != id) return;
        if (fullScreenView != null) fullScreenLayer.removeView(fullScreenView);
        fullScreenView = null;
        fullScreenInstance = -1;
        fullScreenLayer.setTapFirst(false);
        fullScreenLayer.setVisibility(View.GONE);
    }

    private void exitAnyFullScreen() {
        if (fullScreenInstance >= 0) {
            int id = fullScreenInstance;
            FlashNative.nativeExitFullScreen(id);
            exitFullScreen(id);
        }
    }

    // ------------------------------------------------------------------ FlashHost: video windows

    private static final class VideoWindow {
        int instanceId;
        SurfaceTexture texture;
        Surface surface;
        TextureView view;
    }

    private final HashMap<Long, VideoWindow> videoWindows = new HashMap<>();

    @Override
    public void addVideoSurface(int instanceId, long key, SurfaceTexture st, Surface s) {
        VideoWindow w = new VideoWindow();
        w.instanceId = instanceId;
        w.texture = st;
        w.surface = s;
        videoWindows.put(key, w);
    }

    @Override
    public void setVideoRect(int instanceId, long key, float l, float t, float r, float b) {
        VideoWindow w = videoWindows.get(key);
        FlashView host = embeds.get(instanceId);
        if (w == null || host == null || overlay == null) return;
        if (w.view == null) {
            w.view = new TextureView(this);
            w.view.setSurfaceTexture(w.texture);
            overlay.addView(w.view, new FrameLayout.LayoutParams(1, 1));
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) w.view.getLayoutParams();
        lp.width = Math.max(1, Math.round(r - l));
        lp.height = Math.max(1, Math.round(b - t));
        w.view.setLayoutParams(lp);
        w.view.setTranslationX(host.getTranslationX() + l);
        w.view.setTranslationY(host.getTranslationY() + t);
    }

    @Override
    public void releaseVideoSurface(long key) {
        VideoWindow w = videoWindows.remove(key);
        if (w == null) return;
        if (w.view != null && overlay != null) overlay.removeView(w.view);
        w.surface.release();
        w.texture.release();
    }

    private void releaseVideoSurfaces(int instanceId) {
        for (Long key : new ArrayList<>(videoWindows.keySet())) {
            if (videoWindows.get(key).instanceId == instanceId) releaseVideoSurface(key);
        }
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            throw new IllegalStateException("missing asset " + name, e);
        }
    }
}
