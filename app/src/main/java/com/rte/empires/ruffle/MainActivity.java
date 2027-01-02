package com.rte.empires.ruffle;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.rte.shell.GameActivity;
import com.rte.shell.GamePanel;
import com.rte.shell.LocalAssets;

/**
 * Empires &amp; Allies Ruffle: the game runs in Ruffle (WebAssembly Flash emulator, our 9-slice build) inside a
 * fullscreen WebView, on the page templates/mobile.html (touch controls, settings, medal menu). Uses the whole screen
 * at any aspect ratio.
 */
public class MainActivity extends GameActivity {
    private WebView webView;

    @Override protected int serverPort() { return 5005; }

    @Override protected String gamePagePath() { return "/mobile"; }

    @Override protected String appKind() { return "ruffle"; }

    @Override protected String splashSubtitle() { return "Ruffle edition"; }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected View createGameView() {
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        WebView.setWebContentsDebuggingEnabled(debuggable); // chrome://inspect on the PC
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
        webView.addJavascriptInterface(pageBridge(), "RteApp");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // Static game files are served straight from the APK / disk; only the page and the game's server
                // calls go to the game server (this phone's, or the host's when joined).
                LocalAssets assets = localAssets();
                if (assets == null) return null;
                try {
                    return assets.intercept(request);
                } catch (Throwable t) {
                    Log.w(TAG, "local asset failed: " + request.getUrl(), t);
                    return null;
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String host = u.getHost();
                String joined = joinedHost();
                if ("127.0.0.1".equals(host) || "localhost".equals(host)
                        || (joined != null && joined.equals(host + ":" + u.getPort()))) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request.isForMainFrame() && joinedHost() != null) {
                    GamePanel.message(MainActivity.this, "Multiplayer", "Lost the connection to " + joinedHost()
                            + ". Back to your own game.");
                    setJoinedHost(null, false);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG + "-js", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        return webView;
    }

    /** Our Ruffle build (0.7.1 with 9-slice scaling) has only the WebAssembly module that needs the wasm extensions
     * (SIMD, reference types, bulk memory...), no fallback: Android System WebView 96 or newer. */
    private static final int MIN_WEBVIEW = 96;

    @Override
    protected void loadGame(String url) {
        if (webView == null) return;
        int version = webViewMajorVersion();
        if (version > 0 && version < MIN_WEBVIEW) {
            GamePanel.message(this, "Update needed", "This phone's Android System WebView is version " + version
                    + ". The game needs version " + MIN_WEBVIEW + " or newer: update \"Android System WebView\" (or Chrome) "
                    + "in the Play Store, then open the game again.");
            return;
        }
        webView.loadUrl(url);
    }

    private static int webViewMajorVersion() {
        try {
            android.content.pm.PackageInfo p = WebView.getCurrentWebViewPackage();
            if (p == null || p.versionName == null) return -1;
            return Integer.parseInt(p.versionName.split("\\.")[0]);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    @Override
    protected void setGamePaused(boolean paused) {
        if (webView == null) return;
        if (paused) webView.onPause();
        else webView.onResume();
    }

    @Override
    protected void openSettings() {
        if (webView != null) webView.evaluateJavascript("window.rteOpenSettings && rteOpenSettings()", null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null && panels().isEmpty()) webView.onResume();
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
