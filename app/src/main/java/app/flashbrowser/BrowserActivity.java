package app.flashbrowser;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.Space;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.snackbar.Snackbar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/**
 * The browser: Material 3 (Chrome-like) UI with tabs, bookmarks, history and settings. Each tab
 * is a WebView for HTML plus native Flash views laid over the SWF placeholders.
 */
public class BrowserActivity extends AppCompatActivity {
    private static final String TAG = FlashNative.TAG;
    static final String EXTRA_URL = "app.flashbrowser.URL";
    static final String EXTRA_NEW_TAB = "app.flashbrowser.NEW_TAB";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/82.0.4085.0 Safari/537.36";
    private static final int REQ_PICK_SWF = 1;

    private FlashRuntime runtime;
    private BrowserDb db;
    private String embedScript;
    private int uiStamp;
    private int nightMask;
    private boolean resumed;

    // ------------------------------------------------------------------------- views -----
    private View root;
    private LinearLayout tabStripRow;
    private RecyclerView tabStrip;
    private View toolbar;
    private View findBar;
    private ImageButton btnBack, btnForward, btnReload, btnHome, securityIcon, urlClear, urlStar, btnMenu;
    private View btnTabs;
    private TextView tabCount;
    private EditText urlBar;
    private View omnibox;
    private LinearProgressIndicator progress;
    private FrameLayout content;
    private FrameLayout tabHost;
    private View ntp;
    private View ntpColumn;
    private Space ntpTopSpace;
    private RecyclerView ntpTiles;
    private TextView ntpTilesTitle, ntpEmpty;
    private View suggestionsPanel;
    private RecyclerView suggestions;
    private View tabSwitcher;
    private RecyclerView switcherGrid;
    private GridLayoutManager switcherLayout;
    private GridLayoutManager tileLayout;
    private TextView switcherTitle;
    private TapFirstFrameLayout fullScreenLayer;
    private EditText findInput;
    private TextView findCount;

    // -------------------------------------------------------------------------- tabs -----
    private final ArrayList<Tab> tabs = new ArrayList<>();
    private Tab current;
    /** Flash instance id -> tab that owns it. */
    private final SparseArray<Tab> embedOwner = new SparseArray<>();
    private boolean tabletUi;
    private boolean wideToolbar;
    private boolean flashKeepScreenOn;
    private boolean currentBookmarked;
    private String starUrl;

    private final TabCardAdapter switcherAdapter = new TabCardAdapter();
    private final TabStripAdapter stripAdapter = new TabStripAdapter();
    private final TileAdapter tileAdapter = new TileAdapter();
    private final SuggestionAdapter suggestionAdapter = new SuggestionAdapter();

    // -------------------------------------------------------------------- full screen -----
    private int fullScreenInstance = -1;
    private View fullScreenView;
    /** Keep the current orientation unless Flash asks for one (portrait gets a box). */
    private int fullScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    // ======================================================================= lifecycle =====
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = BrowserDb.get(this);
        uiStamp = BrowserPrefs.uiStamp(this);
        nightMask = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        runtime = FlashRuntime.init(this);
        runtime.attach(this);
        embedScript = readAsset("flash_embed.js");
        if (BuildConfig.DEBUG) {
            // Debug switches (/data/local/tmp/flashhost_env) for isolating page-script effects.
            embedScript = "window.__fbDbg={noProxy:" + FlashRuntime.debugFlag("FB_NOPROXY")
                    + ",noTrack:" + FlashRuntime.debugFlag("FB_NOTRACK") + "};" + embedScript;
        }
        setContentView(R.layout.activity_browser);
        bindViews();
        setupToolbar();
        setupFindBar();
        setupNewTabPage();
        setupSuggestions();
        setupTabSwitcher();
        setupTabStrip();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        applyWindowClass();
        root.requestFocus();  // not the address bar (no keyboard on start)
        seedFavorites();

        String crash = FlashRuntime.takeCrashReport(this);
        if (crash != null) {
            Log.w(TAG, "previous session: Flash crashed: " + crash);
            Snackbar.make(root, "Flash Player crashed last time (" + crash + "). Your tabs were reopened.",
                    Snackbar.LENGTH_LONG).show();
        }
        runtime.ensureLoaded(error -> {
            if (error != null) showPluginHelp(error);
        });

        boolean restore = savedInstanceState != null || BrowserPrefs.bool(this, "restore_tabs", true);
        if (restore) restoreSession();
        String url = urlFromIntent(getIntent());
        if (url != null) newTab(url, true, null);
        if (tabs.isEmpty()) newTab(BrowserPrefs.homeUrl(this), true, null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = urlFromIntent(intent);
        if (url == null) return;
        hideTabSwitcher(false);
        urlBar.clearFocus();
        boolean newTab = intent.getBooleanExtra(EXTRA_NEW_TAB, intent.getData() != null);
        if (newTab || current == null) newTab(url, true, null);
        else loadInTab(current, url);
    }

    private static String urlFromIntent(Intent i) {
        if (i == null) return null;
        String u = i.getStringExtra(EXTRA_URL);
        if (u != null) return u;
        return i.getData() != null ? i.getData().toString() : null;
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (current != null) setTabActive(current, false);
        CookieManager.getInstance().flush();
        saveSession();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        runtime.attach(this);
        if (uiStamp != BrowserPrefs.uiStamp(this)) {
            // Theme or wallpaper colors changed in settings: rebuild (tabs are restored).
            recreate();
            return;
        }
        applySettingsToTabs();
        applyWindowClass();
        if (current != null) setTabActive(current, true);
        if (current != null && current.isNewTabPage()) refreshNewTabPage();
        starUrl = null;
        updateToolbar();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int night = newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (night != nightMask) {
            nightMask = night;
            // Dark mode switched: rebuild with the new colors unless Flash is running (a
            // rebuild would restart the game).
            if (embedOwner.size() == 0) {
                recreate();
                return;
            }
        }
        applyWindowClass();
        switcherAdapter.notifyDataSetChanged();
        stripAdapter.notifyDataSetChanged();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL && level < TRIM_MEMORY_UI_HIDDEN && current != null) {
            for (int i = 0; i < current.embeds.size(); i++)
                FlashNative.nativeLifecycle(current.embeds.keyAt(i), FlashNative.LIFECYCLE_FREE_MEMORY);
        }
        if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) {
            // Like Chrome: drop background tabs' pages; they reload when shown again.
            for (Tab t : tabs) {
                if (t != current && t.webView != null) {
                    String url = t.url;
                    destroyWebView(t);
                    t.lazyUrl = TextUtils.isEmpty(url) ? null : url;
                }
            }
        }
    }

    @Override
    protected void onDestroy() {
        getWindow().getDecorView().removeCallbacks(saveSessionSoon);
        saveSession();
        exitAnyFullScreen();
        for (Tab t : new ArrayList<>(tabs)) destroyTab(t);
        tabs.clear();
        runtime.detach(this);
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (customView != null) {
            hideCustomView();
            return;
        }
        if (fullScreenInstance >= 0) {
            FlashNative.nativeExitFullScreen(fullScreenInstance);
            return;
        }
        if (tabSwitcher.getVisibility() == View.VISIBLE) {
            hideTabSwitcher(true);
            return;
        }
        if (findBar.getVisibility() == View.VISIBLE) {
            closeFindBar();
            return;
        }
        if (urlBar.hasFocus()) {
            urlBar.clearFocus();
            return;
        }
        Tab t = current;
        if (t != null && t.webView != null && t.webView.canGoBack()) {
            t.webView.goBack();
            return;
        }
        if (t != null && t.opener != null && tabs.contains(t.opener)) {
            closeTab(t, false);
            return;
        }
        if (t != null && t.backToNtp && !t.isNewTabPage()) {
            loadInTab(t, "");
            return;
        }
        moveTaskToBack(true);
    }

    // ===================================================================== setup / UI =====
    private int color(int attr) {
        return Ui.attrColor(this, attr);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private void bindViews() {
        root = findViewById(R.id.root);
        tabStripRow = findViewById(R.id.tab_strip_row);
        tabStrip = findViewById(R.id.tab_strip);
        toolbar = findViewById(R.id.toolbar);
        findBar = findViewById(R.id.find_bar);
        btnBack = findViewById(R.id.btn_back);
        btnForward = findViewById(R.id.btn_forward);
        btnReload = findViewById(R.id.btn_reload);
        btnHome = findViewById(R.id.btn_home);
        securityIcon = findViewById(R.id.security_icon);
        urlClear = findViewById(R.id.url_clear);
        urlStar = findViewById(R.id.url_star);
        btnMenu = findViewById(R.id.btn_menu);
        btnTabs = findViewById(R.id.btn_tabs);
        tabCount = findViewById(R.id.tab_count);
        urlBar = findViewById(R.id.url_bar);
        omnibox = findViewById(R.id.omnibox);
        progress = findViewById(R.id.progress);
        content = findViewById(R.id.content);
        tabHost = findViewById(R.id.tab_host);
        ntp = findViewById(R.id.ntp);
        ntpColumn = findViewById(R.id.ntp_column);
        ntpTopSpace = findViewById(R.id.ntp_top_space);
        ntpTiles = findViewById(R.id.ntp_tiles);
        ntpTilesTitle = findViewById(R.id.ntp_tiles_title);
        ntpEmpty = findViewById(R.id.ntp_empty);
        suggestionsPanel = findViewById(R.id.suggestions_panel);
        suggestions = findViewById(R.id.suggestions);
        tabSwitcher = findViewById(R.id.tab_switcher);
        switcherGrid = findViewById(R.id.switcher_grid);
        switcherTitle = findViewById(R.id.switcher_title);
        fullScreenLayer = findViewById(R.id.full_screen_layer);
        // Full screen must cover the whole display, including the status bar / camera cutout strip.
        // AppCompat's content parent is fitsSystemWindows (pads by the cutout inset, leaving a
        // white strip on punch-hole phones), so the layer lives directly in the decor view.
        ((ViewGroup) fullScreenLayer.getParent()).removeView(fullScreenLayer);
        ((ViewGroup) getWindow().getDecorView()).addView(fullScreenLayer,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        findInput = findViewById(R.id.find_input);
        findCount = findViewById(R.id.find_count);
        fullScreenLayer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(this::refitFullScreenView);
        });
    }

    private void setupToolbar() {
        btnBack.setOnClickListener(v -> onBackPressed());
        btnForward.setOnClickListener(v -> {
            if (current != null && current.webView != null && current.webView.canGoForward())
                current.webView.goForward();
        });
        btnReload.setOnClickListener(v -> reloadOrStop());
        btnHome.setOnClickListener(v -> goHome());
        btnTabs.setOnClickListener(v -> showTabSwitcher());
        btnTabs.setOnLongClickListener(v -> {
            PopupMenu pm = new PopupMenu(this, v);
            pm.getMenu().add(0, 1, 0, "New tab");
            pm.getMenu().add(0, 2, 0, "Close tab");
            pm.setOnMenuItemClickListener(item -> {
                if (item.getItemId() == 1) newTab("", true, null);
                else if (current != null) closeTab(current, true);
                return true;
            });
            pm.show();
            return true;
        });
        btnMenu.setOnClickListener(this::showMenu);
        securityIcon.setOnClickListener(v -> {
            if (urlBar.hasFocus()) return;
            showPageInfo();
        });
        urlStar.setOnClickListener(v -> toggleBookmark());
        urlClear.setOnClickListener(v -> urlBar.setText(""));
        urlBar.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                navigateFromOmnibox(urlBar.getText().toString());
                return true;
            }
            return false;
        });
        urlBar.setOnFocusChangeListener((v, hasFocus) -> onOmniboxFocus(hasFocus));
        urlBar.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (!urlBar.hasFocus()) return;
                urlClear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                updateSuggestions(s.toString());
            }
        });
    }

    private void navigateFromOmnibox(String text) {
        String url = UrlUtil.fixup(this, text);
        if (url.isEmpty()) return;
        urlBar.clearFocus();
        loadInTab(current, url);
    }

    private void onOmniboxFocus(boolean focused) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (focused) {
            Tab t = current;
            String full = t == null || t.isNewTabPage() ? "" : t.effectiveUrl();
            urlBar.setText(full);
            urlBar.selectAll();
            suggestionsPanel.setVisibility(View.VISIBLE);
            updateSuggestions(full);
            urlClear.setVisibility(full.isEmpty() ? View.GONE : View.VISIBLE);
            urlStar.setVisibility(View.GONE);
            securityIcon.setImageResource(R.drawable.ic_search);
            if (!wideToolbar) {
                btnTabs.setVisibility(View.GONE);
                btnMenu.setVisibility(View.GONE);
                btnHome.setVisibility(View.GONE);
            }
            imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT);
        } else {
            suggestionsPanel.setVisibility(View.GONE);
            urlClear.setVisibility(View.GONE);
            btnTabs.setVisibility(View.VISIBLE);
            btnMenu.setVisibility(View.VISIBLE);
            imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
            applyWindowClass();
            updateToolbar();
        }
    }

    private void reloadOrStop() {
        Tab t = current;
        if (t == null) return;
        if (t.webView == null) {
            if (t.isNewTabPage()) refreshNewTabPage();
            return;
        }
        if (t.loading) t.webView.stopLoading();
        else t.webView.reload();
    }

    private void goHome() {
        if (current != null) loadInTab(current, BrowserPrefs.homeUrl(this));
    }

    /** Toolbar state for the current tab (address, buttons, star, tab count). */
    private void updateToolbar() {
        Tab t = current;
        tabCount.setText(tabs.size() > 99 ? ":D" : String.valueOf(tabs.size()));
        if (t == null) return;
        String url = t.effectiveUrl();
        if (!urlBar.hasFocus()) {
            urlBar.setText(t.isNewTabPage() ? "" : UrlUtil.display(url));
            if (t.isNewTabPage()) securityIcon.setImageResource(R.drawable.ic_search);
            else if (UrlUtil.isSecure(url)) securityIcon.setImageResource(R.drawable.ic_lock);
            else if (url.startsWith("http://")) securityIcon.setImageResource(R.drawable.ic_info);
            else securityIcon.setImageResource(R.drawable.ic_file);
        }
        boolean canBack = t.webView != null && (t.webView.canGoBack()
                || (t.opener != null && tabs.contains(t.opener)) || t.backToNtp);
        boolean canForward = t.webView != null && t.webView.canGoForward();
        setEnabledLook(btnBack, canBack);
        setEnabledLook(btnForward, canForward);
        btnReload.setImageResource(t.loading ? R.drawable.ic_close : R.drawable.ic_refresh);
        btnReload.setContentDescription(t.loading ? "Stop" : "Reload");
        updateProgress();
        if (!url.equals(starUrl)) {
            starUrl = url;
            currentBookmarked = false;
            applyStar();
            if (UrlUtil.isWeb(url)) {
                BrowserDb.query(() -> db.bookmark(url), e -> {
                    if (!url.equals(starUrl)) return;
                    currentBookmarked = e != null;
                    applyStar();
                });
            }
        }
    }

    private void applyStar() {
        urlStar.setImageResource(currentBookmarked ? R.drawable.ic_star : R.drawable.ic_star_border);
        urlStar.setImageTintList(ColorStateList.valueOf(color(currentBookmarked
                ? androidx.appcompat.R.attr.colorPrimary
                : com.google.android.material.R.attr.colorOnSurfaceVariant)));
        boolean show = wideToolbar && !urlBar.hasFocus() && current != null
                && UrlUtil.isWeb(current.effectiveUrl());
        urlStar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private static void setEnabledLook(View v, boolean enabled) {
        v.setEnabled(enabled);
        v.setAlpha(enabled ? 1f : 0.38f);
    }

    private void updateProgress() {
        Tab t = current;
        if (t != null && t.loading && t.progress < 100 && t.webView != null) {
            progress.setVisibility(View.VISIBLE);
            progress.setProgressCompat(Math.max(5, t.progress), true);
        } else {
            progress.setVisibility(View.INVISIBLE);
        }
    }

    // ================================================================ responsive layout =====
    /**
     * Adapts the chrome to the window size (Material window size classes): phones in portrait
     * (16:9 to 21:9) get a compact toolbar; wide windows (landscape phones, phablets, foldables)
     * also get back/forward/reload; tablets (smallest width >= 600dp) get the tab strip. Short
     * landscape windows get a slimmer toolbar and, optionally, no status bar.
     */
    private void applyWindowClass() {
        Configuration c = getResources().getConfiguration();
        int w = c.screenWidthDp, h = c.screenHeightDp, sw = c.smallestScreenWidthDp;
        String mode = BrowserPrefs.layoutMode(this);
        tabletUi = mode.equals("tablet") || (mode.equals("auto") && sw >= 600);
        wideToolbar = w >= 600;  // room for back/forward/reload next to the address bar
        boolean landscape = w > h;
        boolean shortScreen = h < 480;

        tabStripRow.setVisibility(tabletUi ? View.VISIBLE : View.GONE);
        boolean focusedCompact = urlBar.hasFocus() && !wideToolbar;
        int nav = wideToolbar ? View.VISIBLE : View.GONE;
        btnBack.setVisibility(nav);
        btnForward.setVisibility(nav);
        btnReload.setVisibility(nav);
        btnHome.setVisibility(BrowserPrefs.bool(this, "show_home_button", true) && !focusedCompact
                ? View.VISIBLE : View.GONE);
        applyStar();

        int barH = dp(shortScreen ? 48 : 56);
        setHeight(toolbar, barH);
        setHeight(findBar, barH);
        setHeight(omnibox, dp(shortScreen ? 38 : 44));

        if (fullScreenInstance < 0 && customView == null) {
            boolean hideStatus = landscape && shortScreen
                    && BrowserPrefs.bool(this, "landscape_immersive", true);
            if (hideStatus) getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }
        int top = color(tabletUi ? com.google.android.material.R.attr.colorSurfaceContainerHighest
                : com.google.android.material.R.attr.colorSurfaceContainer);
        Ui.styleSystemBars(this, top, color(com.google.android.material.R.attr.colorSurface));

        // Tab grid: ~180dp per card (2 columns on phones, more on tablets / landscape).
        switcherLayout.setSpanCount(Math.max(2, Math.min(6, w / 180)));
        // New tab page: centered column with a comfortable width.
        Ui.limitWidth(ntpColumn, 680);
        setHeight(ntpTopSpace, dp(shortScreen ? 12 : tabletUi ? 96 : 56));
        int ntpW = Math.min(w, 680) - 32;
        tileLayout.setSpanCount(Math.max(4, Math.min(6, ntpW / 84)));
        Ui.limitWidth(suggestions, 840);
        ((FrameLayout.LayoutParams) suggestions.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;
    }

    private static void setHeight(View v, int h) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp.height != h) {
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    // ========================================================================= tabs =====
    private Tab newTab(String url, boolean select, Tab opener) {
        Tab t = new Tab();
        t.desktop = BrowserPrefs.bool(this, "desktop_default", true);
        t.opener = opener;
        int idx = tabs.size();
        if (opener != null && tabs.contains(opener)) {
            idx = tabs.indexOf(opener) + 1;
            while (idx < tabs.size() && tabs.get(idx).opener == opener) idx++;
        }
        tabs.add(idx, t);
        if (!TextUtils.isEmpty(url)) loadInTab(t, url);
        if (select) selectTab(t);
        notifyTabsChanged();
        return t;
    }

    /** Creates the tab's WebView (and Flash overlay) on first use. */
    private void ensureWebView(Tab t) {
        if (t.webView != null) return;
        t.root = new FrameLayout(this);
        t.webView = new WebView(this);
        t.webView.setFocusable(true);
        t.webView.setFocusableInTouchMode(true);
        t.root.addView(t.webView, new FrameLayout.LayoutParams(-1, -1));
        t.overlay = new FrameLayout(this);
        t.root.addView(t.overlay, new FrameLayout.LayoutParams(-1, -1));
        t.root.setVisibility(t == current ? View.VISIBLE : View.GONE);
        tabHost.addView(t.root, new FrameLayout.LayoutParams(-1, -1));
        setupWebView(t);
        if (!t.active) t.webView.onPause();
    }

    private void destroyWebView(Tab t) {
        if (t.webView == null) return;
        destroyAllEmbeds(t);
        tabHost.removeView(t.root);
        t.webView.setFindListener(null);
        t.webView.destroy();
        t.webView = null;
        t.root = null;
        t.overlay = null;
        t.loading = false;
        t.progress = 100;
    }

    /** Loads a URL in a tab; "" shows the new tab page. */
    private void loadInTab(Tab t, String url) {
        if (t == null) return;
        boolean fromNtp = t.isNewTabPage() && t.ntpShown;
        t.lazyUrl = null;
        if (TextUtils.isEmpty(url)) {
            destroyWebView(t);
            t.url = "";
            t.title = "";
            t.favicon = null;
            t.backToNtp = false;
            if (t == current) showCurrent();
            notifyTabsChanged();
            return;
        }
        if (t.webView == null) t.backToNtp = fromNtp;
        ensureWebView(t);
        t.url = url;
        if (isSwfUrl(url)) openSwf(t, url);
        else t.webView.loadUrl(url);
        if (t == current) showCurrent();
        notifyTabsChanged();
    }

    private void selectTab(Tab t) {
        if (t == null) return;
        if (t != current) {
            Tab old = current;
            if (old != null) {
                setTabActive(old, false);
                if (old.root != null) old.root.setVisibility(View.GONE);
            }
            current = t;
            closeFindBar();
            if (t.lazyUrl != null) {
                String u = t.lazyUrl;
                t.lazyUrl = null;
                loadInTab(t, u);
            }
            if (t.root != null) t.root.setVisibility(View.VISIBLE);
            if (resumed) setTabActive(t, true);
        }
        showCurrent();
        notifyTabsChanged();
        int i = tabs.indexOf(t);
        if (i >= 0 && tabletUi) tabStrip.smoothScrollToPosition(i);
    }

    private void showCurrent() {
        Tab t = current;
        if (t == null) return;
        boolean showNtp = t.isNewTabPage();
        ntp.setVisibility(showNtp ? View.VISIBLE : View.GONE);
        if (showNtp) {
            t.ntpShown = true;
            refreshNewTabPage();
        }
        updateToolbar();
        updateKeepScreenOn();
    }

    /** Only the visible tab's page and Flash run; others are paused (Firefox/Chrome behavior). */
    private void setTabActive(Tab t, boolean active) {
        if (t.active == active) return;
        t.active = active;
        if (t.webView == null) return;
        if (active) {
            t.webView.onResume();
            for (int i = 0; i < t.embeds.size(); i++) {
                FlashNative.nativeLifecycle(t.embeds.keyAt(i), FlashNative.LIFECYCLE_ON_SCREEN);
                FlashNative.nativeLifecycle(t.embeds.keyAt(i), FlashNative.LIFECYCLE_RESUME);
            }
        } else {
            for (int i = 0; i < t.embeds.size(); i++) {
                FlashNative.nativeLifecycle(t.embeds.keyAt(i), FlashNative.LIFECYCLE_OFF_SCREEN);
                FlashNative.nativeLifecycle(t.embeds.keyAt(i), FlashNative.LIFECYCLE_PAUSE);
            }
            t.webView.onPause();
        }
    }

    private void closeTab(Tab t, boolean undoable) {
        int idx = tabs.indexOf(t);
        if (idx < 0) return;
        if (fullScreenInstance >= 0 && embedOwner.get(fullScreenInstance) == t) exitAnyFullScreen();
        tabs.remove(idx);
        setTabActive(t, false);
        if (t.root != null) t.root.setVisibility(View.GONE);
        for (Tab o : tabs) if (o.opener == t) o.opener = t.opener;
        boolean wasCurrent = t == current;
        if (wasCurrent) {
            current = null;
            Tab next = t.opener != null && tabs.contains(t.opener) ? t.opener
                    : tabs.isEmpty() ? null : tabs.get(Math.min(idx, tabs.size() - 1));
            if (next != null) selectTab(next);
            else newTab(BrowserPrefs.homeUrl(this), true, null);
        }
        notifyTabsChanged();
        if (!undoable) {
            destroyTab(t);
            return;
        }
        Snackbar.make(root, "Closed " + t.displayTitle(), Snackbar.LENGTH_LONG)
                .setAction("Undo", v -> {
                    tabs.add(Math.min(idx, tabs.size()), t);
                    if (wasCurrent) selectTab(t);
                    notifyTabsChanged();
                })
                .addCallback(new Snackbar.Callback() {
                    @Override
                    public void onDismissed(Snackbar s, int event) {
                        if (event != DISMISS_EVENT_ACTION && !tabs.contains(t)) destroyTab(t);
                    }
                })
                .show();
    }

    private void closeAllTabs() {
        exitAnyFullScreen();
        for (Tab t : new ArrayList<>(tabs)) {
            setTabActive(t, false);
            destroyTab(t);
        }
        tabs.clear();
        current = null;
        newTab(BrowserPrefs.homeUrl(this), true, null);
    }

    private void destroyTab(Tab t) {
        destroyWebView(t);
        t.thumbnail = null;
    }

    private void notifyTabsChanged() {
        switcherAdapter.notifyDataSetChanged();
        stripAdapter.notifyDataSetChanged();
        tabCount.setText(tabs.size() > 99 ? ":D" : String.valueOf(tabs.size()));
        switcherTitle.setText(tabs.size() == 1 ? "1 tab" : tabs.size() + " tabs");
        // Keep the saved session current: a Flash crash or low-memory kill skips onPause/onStop.
        View decor = getWindow().getDecorView();
        decor.removeCallbacks(saveSessionSoon);
        decor.postDelayed(saveSessionSoon, 1000);
    }

    private final Runnable saveSessionSoon = this::saveSession;

    private void saveSession() {
        JSONArray arr = new JSONArray();
        try {
            for (Tab t : tabs) {
                JSONObject o = new JSONObject();
                o.put("u", t.effectiveUrl());
                o.put("t", t.title == null ? "" : t.title);
                o.put("d", t.desktop);
                arr.put(o);
            }
        } catch (JSONException ignored) {
        }
        BrowserPrefs.get(this).edit().putString("session", arr.toString())
                .putInt("session_index", Math.max(0, tabs.indexOf(current))).apply();
    }

    private void restoreSession() {
        String json = BrowserPrefs.get(this).getString("session", null);
        if (json == null) return;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Tab t = new Tab();
                String u = o.optString("u", "");
                t.lazyUrl = u.isEmpty() ? null : u;
                t.title = o.optString("t", "");
                t.desktop = o.optBoolean("d", true);
                tabs.add(t);
            }
        } catch (JSONException e) {
            Log.w(TAG, "bad saved session", e);
        }
        if (!tabs.isEmpty()) {
            int idx = BrowserPrefs.get(this).getInt("session_index", 0);
            selectTab(tabs.get(Math.max(0, Math.min(idx, tabs.size() - 1))));
        }
    }

    /** First run: pin the RaiseTheEmpires game as a favorite tile. */
    private void seedFavorites() {
        if (BrowserPrefs.bool(this, "seeded", false)) return;
        BrowserPrefs.get(this).edit().putBoolean("seeded", true).apply();
        BrowserDb.query(() -> {
            db.saveBookmark(null, "http://127.0.0.1:5005/home.html", "RaiseTheEmpires", true);
            return 0;
        }, r -> {
            if (current != null && current.isNewTabPage()) refreshNewTabPage();
        });
    }

    // ================================================================= tab switcher =====
    private void setupTabSwitcher() {
        switcherLayout = new GridLayoutManager(this, 2);
        switcherGrid.setLayoutManager(switcherLayout);
        switcherGrid.setAdapter(switcherAdapter);
        findViewById(R.id.switcher_new_tab).setOnClickListener(v -> {
            hideTabSwitcher(true);
            newTab("", true, null);
        });
        findViewById(R.id.switcher_done).setOnClickListener(v -> hideTabSwitcher(true));
        findViewById(R.id.switcher_menu).setOnClickListener(v -> {
            PopupMenu pm = new PopupMenu(this, v);
            pm.getMenu().add(0, 1, 0, "New tab");
            pm.getMenu().add(0, 2, 0, "Close all tabs");
            pm.getMenu().add(0, 3, 0, "Bookmarks");
            pm.getMenu().add(0, 4, 0, "History");
            pm.getMenu().add(0, 5, 0, "Settings");
            pm.setOnMenuItemClickListener(item -> {
                switch (item.getItemId()) {
                    case 1: hideTabSwitcher(true); newTab("", true, null); break;
                    case 2:
                        new MaterialAlertDialogBuilder(this)
                                .setTitle("Close all tabs?")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Close all", (d, w) -> {
                                    closeAllTabs();
                                    hideTabSwitcher(true);
                                })
                                .show();
                        break;
                    case 3: openLibrary(LibraryActivity.MODE_BOOKMARKS); break;
                    case 4: openLibrary(LibraryActivity.MODE_HISTORY); break;
                    case 5: startActivity(new Intent(this, SettingsActivity.class)); break;
                }
                return true;
            });
            pm.show();
        });
        // Swipe a card sideways to close it; long-press and drag to reorder.
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN
                | ItemTouchHelper.START | ItemTouchHelper.END, ItemTouchHelper.START | ItemTouchHelper.END) {
            @Override
            public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder from,
                                  @NonNull RecyclerView.ViewHolder to) {
                int a = from.getBindingAdapterPosition(), b = to.getBindingAdapterPosition();
                if (a < 0 || b < 0) return false;
                tabs.add(b, tabs.remove(a));
                switcherAdapter.notifyItemMoved(a, b);
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int direction) {
                int pos = vh.getBindingAdapterPosition();
                if (pos >= 0 && pos < tabs.size()) closeTab(tabs.get(pos), true);
            }

            @Override
            public void clearView(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                stripAdapter.notifyDataSetChanged();
            }
        }).attachToRecyclerView(switcherGrid);
    }

    private void showTabSwitcher() {
        if (tabSwitcher.getVisibility() == View.VISIBLE) return;
        urlBar.clearFocus();
        closeFindBar();
        captureThumbnail(current, () -> {
            notifyTabsChanged();
            tabSwitcher.setVisibility(View.VISIBLE);
            tabSwitcher.setAlpha(0f);
            tabSwitcher.setScaleX(1.04f);
            tabSwitcher.setScaleY(1.04f);
            tabSwitcher.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
            int i = tabs.indexOf(current);
            if (i >= 0) switcherGrid.scrollToPosition(i);
            Ui.styleSystemBars(this, color(com.google.android.material.R.attr.colorSurfaceContainerLow),
                    color(com.google.android.material.R.attr.colorSurfaceContainerLow));
        });
    }

    private void hideTabSwitcher(boolean animate) {
        if (tabSwitcher.getVisibility() != View.VISIBLE) return;
        Runnable done = () -> {
            tabSwitcher.setVisibility(View.GONE);
            applyWindowClass();
        };
        if (!animate) {
            done.run();
            return;
        }
        tabSwitcher.animate().alpha(0f).scaleX(1.04f).scaleY(1.04f).setDuration(150)
                .withEndAction(done).start();
    }

    /** Thumbnail of what the tab shows now (PixelCopy also captures Flash's TextureViews). */
    private void captureThumbnail(Tab t, Runnable then) {
        View src = content;
        int w = src.getWidth(), h = src.getHeight();
        if (t == null || w == 0 || h == 0) {
            then.run();
            return;
        }
        float scale = Math.min(1f, dp(220) / (float) w);
        Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)), Bitmap.Config.ARGB_8888);
        if (Build.VERSION.SDK_INT >= 26) {
            int[] loc = new int[2];
            src.getLocationInWindow(loc);
            try {
                PixelCopy.request(getWindow(), new Rect(loc[0], loc[1], loc[0] + w, loc[1] + h), b,
                        result -> {
                            if (result == PixelCopy.SUCCESS) t.thumbnail = b;
                            then.run();
                        }, new Handler(Looper.getMainLooper()));
                return;
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "PixelCopy failed", e);
            }
        }
        Canvas c = new Canvas(b);
        c.scale(scale, scale);
        src.draw(c);
        t.thumbnail = b;
        then.run();
    }

    private final class TabCardAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemCount() {
            return tabs.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tab_card, parent, false);
            return new RecyclerView.ViewHolder(v) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            Tab t = tabs.get(position);
            MaterialCardView card = (MaterialCardView) h.itemView;
            card.setStrokeWidth(t == current ? dp(3) : 0);
            ((TextView) card.findViewById(R.id.title)).setText(t.displayTitle());
            ImageView fav = card.findViewById(R.id.favicon);
            bindFavicon(fav, t);
            ImageView thumb = card.findViewById(R.id.thumb);
            thumb.setImageBitmap(t.thumbnail);
            // Card thumbnails follow the shape of the page area (taller on 20:9 / 21:9 phones).
            int span = switcherLayout.getSpanCount();
            int colW = (switcherGrid.getWidth() - switcherGrid.getPaddingLeft()
                    - switcherGrid.getPaddingRight()) / Math.max(1, span) - dp(20);
            float ratio = content.getWidth() > 0 ? content.getHeight() / (float) content.getWidth() : 1.3f;
            ratio = Math.max(0.6f, Math.min(1.35f, ratio));
            setHeight(thumb, colW > 0 ? Math.round(colW * ratio) : dp(160));
            card.findViewById(R.id.close).setOnClickListener(v -> closeTab(t, true));
            card.setOnClickListener(v -> {
                selectTab(t);
                hideTabSwitcher(true);
            });
        }
    }

    private void bindFavicon(ImageView iv, Tab t) {
        if (t.favicon != null) {
            iv.setImageTintList(null);
            iv.setImageBitmap(t.favicon);
        } else {
            Bitmap cached = db.cachedIcon(UrlUtil.host(t.effectiveUrl()));
            if (cached != null) {
                iv.setImageTintList(null);
                iv.setImageBitmap(cached);
            } else if (t.isNewTabPage()) {
                iv.setImageTintList(null);
                iv.setImageResource(R.drawable.ic_logo);
            } else {
                iv.setImageResource(R.drawable.ic_public);
                iv.setImageTintList(ColorStateList.valueOf(color(
                        com.google.android.material.R.attr.colorOnSurfaceVariant)));
            }
        }
    }

    // ==================================================================== tab strip =====
    private void setupTabStrip() {
        tabStrip.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        tabStrip.setAdapter(stripAdapter);
        tabStrip.setItemAnimator(null);
        // Tab widths depend on the strip's width: re-measure once it is laid out / resized.
        tabStrip.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) v.post(stripAdapter::notifyDataSetChanged);
        });
        findViewById(R.id.strip_new_tab).setOnClickListener(v -> newTab("", true, null));
    }

    private final class TabStripAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemCount() {
            return tabs.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tab_strip, parent, false);
            return new RecyclerView.ViewHolder(v) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            Tab t = tabs.get(position);
            View v = h.itemView;
            int avail = tabStrip.getWidth() > 0 ? tabStrip.getWidth() : dp(600);
            int width = Math.max(dp(112), Math.min(dp(240), avail / Math.max(1, tabs.size())));
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp.width != width) {
                lp.width = width;
                v.setLayoutParams(lp);
            }
            boolean sel = t == current;
            v.setBackgroundResource(sel ? R.drawable.bg_strip_tab_selected : R.drawable.bg_strip_tab);
            ((TextView) v.findViewById(R.id.title)).setText(t.displayTitle());
            bindFavicon(v.findViewById(R.id.favicon), t);
            v.findViewById(R.id.close).setOnClickListener(x -> closeTab(t, true));
            v.setOnClickListener(x -> {
                if (t != current) captureThumbnail(current, () -> selectTab(t));
            });
        }
    }

    // ================================================================ new tab page =====
    private void setupNewTabPage() {
        tileLayout = new GridLayoutManager(this, 4);
        ntpTiles.setLayoutManager(tileLayout);
        ntpTiles.setAdapter(tileAdapter);
        findViewById(R.id.ntp_search).setOnClickListener(v -> {
            urlBar.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT);
        });
        findViewById(R.id.ntp_open_swf).setOnClickListener(v -> pickSwf());
    }

    private void refreshNewTabPage() {
        BrowserDb.query(() -> {
            List<BrowserDb.Entry> fav = db.bookmarks(null, true);
            if (!fav.isEmpty()) return fav;
            List<BrowserDb.Entry> mv = db.mostVisited(8);
            for (BrowserDb.Entry e : mv) e.time = -1;  // marks "most visited"
            return mv;
        }, list -> {
            if (list == null) list = new ArrayList<>();
            boolean mostVisited = !list.isEmpty() && list.get(0).time == -1;
            ntpTilesTitle.setText(mostVisited ? "Most visited" : "Favorites");
            ntpTilesTitle.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
            ntpEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
            tileAdapter.items = list;
            tileAdapter.notifyDataSetChanged();
        });
    }

    private final class TileAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        List<BrowserDb.Entry> items = new ArrayList<>();

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tile, parent, false);
            return new RecyclerView.ViewHolder(v) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            BrowserDb.Entry e = items.get(position);
            View v = h.itemView;
            SiteIcons.bind(v.findViewById(R.id.icon), v.findViewById(R.id.letter), e.url, e.title);
            ((TextView) v.findViewById(R.id.label)).setText(UrlUtil.titleOr(e.title, e.url));
            v.setOnClickListener(x -> loadInTab(current, e.url));
            v.setOnLongClickListener(x -> {
                PopupMenu pm = new PopupMenu(BrowserActivity.this, x);
                pm.getMenu().add(0, 1, 0, "Open in new tab");
                if (e.bookmarked) {
                    pm.getMenu().add(0, 2, 0, "Edit");
                    pm.getMenu().add(0, 3, 0, "Remove from favorites");
                }
                pm.setOnMenuItemClickListener(item -> {
                    switch (item.getItemId()) {
                        case 1: newTab(e.url, false, current); break;
                        case 2: BrowserDialogs.editBookmark(BrowserActivity.this, e.url, e.title,
                                e.favorite, true, BrowserActivity.this::refreshNewTabPage); break;
                        case 3: BrowserDb.query(() -> { db.setFavorite(e.url, false); return 0; },
                                r -> refreshNewTabPage()); break;
                    }
                    return true;
                });
                pm.show();
                return true;
            });
        }
    }

    // ================================================================= suggestions =====
    private void setupSuggestions() {
        suggestions.setLayoutManager(new LinearLayoutManager(this));
        suggestions.setAdapter(suggestionAdapter);
        suggestionsPanel.setOnClickListener(v -> urlBar.clearFocus());
    }

    private void updateSuggestions(String text) {
        final String q = text.trim();
        BrowserDb.query(() -> q.isEmpty() ? db.history(null, 8) : db.suggest(q, 8), list -> {
            if (!urlBar.hasFocus() || !q.equals(urlBar.getText().toString().trim())) return;
            List<BrowserDb.Entry> items = new ArrayList<>();
            if (!q.isEmpty()) items.add(new BrowserDb.Entry(null, q));  // "search for" / "go to" row
            if (list != null) items.addAll(list);
            suggestionAdapter.items = items;
            suggestionAdapter.notifyDataSetChanged();
        });
    }

    private final class SuggestionAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        List<BrowserDb.Entry> items = new ArrayList<>();

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_row, parent, false);
            return new RecyclerView.ViewHolder(v) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            BrowserDb.Entry e = items.get(position);
            View v = h.itemView;
            ImageView icon = v.findViewById(R.id.icon);
            TextView letter = v.findViewById(R.id.letter);
            TextView title = v.findViewById(R.id.title);
            TextView sub = v.findViewById(R.id.subtitle);
            ImageButton action = v.findViewById(R.id.action);
            if (e.url == null) {
                String target = UrlUtil.fixup(BrowserActivity.this, e.title);
                boolean search = target.equals(BrowserPrefs.searchUrl(BrowserActivity.this, e.title.trim()));
                letter.setVisibility(View.GONE);
                icon.setVisibility(View.VISIBLE);
                icon.setImageResource(search ? R.drawable.ic_search : R.drawable.ic_public);
                icon.setImageTintList(ColorStateList.valueOf(color(
                        com.google.android.material.R.attr.colorOnSurfaceVariant)));
                title.setText(e.title);
                sub.setText(search ? BrowserPrefs.searchEngineName(BrowserActivity.this) + " search"
                        : "Go to " + UrlUtil.display(target));
                action.setVisibility(View.GONE);
                v.setOnClickListener(x -> navigateFromOmnibox(e.title));
                return;
            }
            SiteIcons.bind(icon, letter, e.url, e.title);
            title.setText(UrlUtil.titleOr(e.title, e.url));
            sub.setText((e.bookmarked ? "★ " : "") + UrlUtil.display(e.url));
            action.setVisibility(View.VISIBLE);
            action.setImageResource(R.drawable.ic_north_west);
            action.setContentDescription("Edit this address");
            action.setOnClickListener(x -> {
                urlBar.setText(e.url);
                urlBar.setSelection(urlBar.length());
            });
            v.setOnClickListener(x -> {
                urlBar.clearFocus();
                loadInTab(current, e.url);
            });
        }
    }

    // ======================================================================== menu =====
    /** Chrome-style menu: icon row (forward, bookmark, page info, reload) then actions. */
    private void showMenu(View anchor) {
        Tab t = current;
        boolean hasPage = t != null && t.webView != null;
        boolean web = t != null && UrlUtil.isWeb(t.effectiveUrl());
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(6), 0, dp(8));
        PopupWindow pw = new PopupWindow(col, dp(264), ViewGroup.LayoutParams.WRAP_CONTENT, true);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), 0, dp(8), 0);
        addRowIcon(row, pw, R.drawable.ic_arrow_forward, "Forward",
                hasPage && t.webView.canGoForward(), false, () -> t.webView.goForward());
        addRowIcon(row, pw, currentBookmarked ? R.drawable.ic_star : R.drawable.ic_star_border,
                currentBookmarked ? "Edit bookmark" : "Bookmark this page", web, currentBookmarked,
                this::toggleBookmark);
        addRowIcon(row, pw, R.drawable.ic_info, "Page info", t != null && !t.isNewTabPage(), false,
                this::showPageInfo);
        addRowIcon(row, pw, t != null && t.loading ? R.drawable.ic_close : R.drawable.ic_refresh,
                t != null && t.loading ? "Stop" : "Reload", t != null, false, this::reloadOrStop);
        col.addView(row);
        View div = new View(this);
        div.setBackgroundColor(color(com.google.android.material.R.attr.colorOutlineVariant));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, dp(1));
        dlp.setMargins(0, dp(4), 0, dp(4));
        col.addView(div, dlp);

        addMenuItem(col, pw, R.drawable.ic_tab_add, "New tab", null, () -> newTab("", true, null));
        addMenuItem(col, pw, R.drawable.ic_history, "History", null,
                () -> openLibrary(LibraryActivity.MODE_HISTORY));
        addMenuItem(col, pw, R.drawable.ic_bookmarks, "Bookmarks", null,
                () -> openLibrary(LibraryActivity.MODE_BOOKMARKS));
        if (hasPage) addMenuItem(col, pw, R.drawable.ic_search, "Find in page", null, this::openFindBar);
        if (t != null && t.embeds.size() > 0) {
            addMenuItem(col, pw, R.drawable.ic_keyboard, "Keyboard for Flash", null, () -> {
                FlashView v = keyboardTarget(t);
                if (v != null) v.showKeyboard(true);
            });
        }
        if (web) addMenuItem(col, pw, R.drawable.ic_share, "Share…", null, this::sharePage);
        if (t != null) {
            addMenuItem(col, pw, R.drawable.ic_desktop, "Desktop site", t.desktop, () -> {
                t.desktop = !t.desktop;
                applyUserAgent(t);
                if (t.webView != null) t.webView.reload();
            });
        }
        addMenuItem(col, pw, R.drawable.ic_flash, "Open .swf file…", null, this::pickSwf);
        addMenuItem(col, pw, R.drawable.ic_settings, "Settings", null,
                () -> startActivity(new Intent(this, SettingsActivity.class)));

        MaterialShapeDrawable bg = MaterialShapeDrawable.createWithElevationOverlay(this, dp(6));
        bg.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(dp(16)).build());
        bg.setFillColor(ColorStateList.valueOf(color(com.google.android.material.R.attr.colorSurfaceContainer)));
        pw.setBackgroundDrawable(bg);
        pw.setElevation(dp(6));
        pw.setOutsideTouchable(true);
        pw.showAsDropDown(anchor, 0, -anchor.getHeight() + dp(4), Gravity.END);
    }

    private void addRowIcon(LinearLayout row, PopupWindow pw, int icon, String desc, boolean enabled,
                            boolean highlighted, Runnable action) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setContentDescription(desc);
        b.setBackgroundResource(resolveBorderlessBackground());
        if (highlighted) {
            b.setImageTintList(ColorStateList.valueOf(color(androidx.appcompat.R.attr.colorPrimary)));
        }
        setEnabledLook(b, enabled);
        b.setOnClickListener(v -> {
            pw.dismiss();
            action.run();
        });
        row.addView(b, new LinearLayout.LayoutParams(0, dp(48), 1));
    }

    private int resolveBorderlessBackground() {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        return tv.resourceId;
    }

    private void addMenuItem(LinearLayout col, PopupWindow pw, int icon, String label, Boolean checked,
                             Runnable action) {
        View item = LayoutInflater.from(this).inflate(R.layout.item_menu, col, false);
        ((ImageView) item.findViewById(R.id.icon)).setImageResource(icon);
        ((TextView) item.findViewById(R.id.label)).setText(label);
        MaterialCheckBox cb = item.findViewById(R.id.check);
        if (checked != null) {
            cb.setVisibility(View.VISIBLE);
            cb.setChecked(checked);
        }
        item.setOnClickListener(v -> {
            pw.dismiss();
            action.run();
        });
        col.addView(item);
    }

    private void openLibrary(String mode) {
        hideTabSwitcher(false);
        startActivity(new Intent(this, LibraryActivity.class).putExtra(LibraryActivity.EXTRA_MODE, mode));
    }

    private void toggleBookmark() {
        Tab t = current;
        if (t == null || !UrlUtil.isWeb(t.effectiveUrl())) return;
        String url = t.effectiveUrl();
        String title = UrlUtil.titleOr(t.title, url);
        if (currentBookmarked) {
            BrowserDb.query(() -> db.bookmark(url), e -> {
                if (e == null) return;
                BrowserDialogs.editBookmark(this, e.url, e.title, e.favorite, true, this::refreshStar);
            });
            return;
        }
        BrowserDb.query(() -> {
            db.saveBookmark(null, url, title, false);
            return 0;
        }, r -> {
            refreshStar();
            Snackbar.make(root, "Bookmarked", Snackbar.LENGTH_LONG)
                    .setAction("Edit", v -> BrowserDialogs.editBookmark(this, url, title, false, true,
                            this::refreshStar))
                    .show();
        });
    }

    private void refreshStar() {
        starUrl = null;
        updateToolbar();
        if (current != null && current.isNewTabPage()) refreshNewTabPage();
    }

    private void showPageInfo() {
        Tab t = current;
        if (t == null || t.isNewTabPage()) return;
        String url = t.effectiveUrl();
        String state = UrlUtil.isSecure(url) ? "Connection is secure"
                : url.startsWith("http://") ? "Connection is not secure"
                : "Local or generated page";
        int flash = t.embeds.size();
        new MaterialAlertDialogBuilder(this)
                .setIcon(UrlUtil.isSecure(url) ? R.drawable.ic_lock : R.drawable.ic_info)
                .setTitle(UrlUtil.host(url).isEmpty() ? UrlUtil.display(url) : UrlUtil.host(url))
                .setMessage(state + "\n\n" + url + (flash > 0
                        ? "\n\nFlash content on this page: " + flash : ""))
                .setNeutralButton("Copy link", (d, w) -> copyText(url))
                .setPositiveButton("OK", null)
                .show();
    }

    private void sharePage() {
        Tab t = current;
        if (t == null) return;
        shareUrl(t.effectiveUrl(), t.title);
    }

    private void shareUrl(String url, String title) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, url);
        if (!TextUtils.isEmpty(title)) send.putExtra(Intent.EXTRA_SUBJECT, title);
        startActivity(Intent.createChooser(send, "Share"));
    }

    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("URL", text));
        Snackbar.make(root, "Link copied", Snackbar.LENGTH_SHORT).show();
    }

    private void showPluginHelp(String error) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Flash Player could not start")
                .setMessage(error + "\n\nThis app normally bundles Flash Player 16.1.115. If this "
                        + "build was made without it, rebuild with "
                        + "flash-player-16.1.115-armeabi-v7a.apk next to the project.")
                .setPositiveButton("OK", null)
                .show();
    }

    // ================================================================= find in page =====
    private void setupFindBar() {
        findInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (current != null && current.webView != null) {
                    if (s.length() == 0) {
                        current.webView.clearMatches();
                        findCount.setText("");
                    } else {
                        current.webView.findAllAsync(s.toString());
                    }
                }
            }
        });
        findInput.setOnEditorActionListener((v, id, e) -> {
            if (current != null && current.webView != null) current.webView.findNext(true);
            return true;
        });
        findViewById(R.id.find_next).setOnClickListener(v -> {
            if (current != null && current.webView != null) current.webView.findNext(true);
        });
        findViewById(R.id.find_prev).setOnClickListener(v -> {
            if (current != null && current.webView != null) current.webView.findNext(false);
        });
        findViewById(R.id.find_close).setOnClickListener(v -> closeFindBar());
    }

    private void openFindBar() {
        if (current == null || current.webView == null) return;
        toolbar.setVisibility(View.GONE);
        findBar.setVisibility(View.VISIBLE);
        findInput.setText("");
        findCount.setText("");
        findInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.showSoftInput(findInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void closeFindBar() {
        if (findBar.getVisibility() != View.VISIBLE) return;
        findBar.setVisibility(View.GONE);
        toolbar.setVisibility(View.VISIBLE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(findInput.getWindowToken(), 0);
        for (Tab t : tabs) if (t.webView != null) t.webView.clearMatches();
    }

    // ======================================================================== WebView =====
    private void applyUserAgent(Tab t) {
        if (t.webView != null) t.webView.getSettings().setUserAgentString(t.desktop ? DESKTOP_UA : null);
    }

    private void applySettings(Tab t) {
        if (t.webView == null) return;
        WebSettings s = t.webView.getSettings();
        s.setJavaScriptEnabled(BrowserPrefs.bool(this, "javascript", true));
        s.setJavaScriptCanOpenWindowsAutomatically(BrowserPrefs.bool(this, "popups", true));
        s.setTextZoom(BrowserPrefs.textZoom(this));
    }

    private void applySettingsToTabs() {
        for (Tab t : tabs) applySettings(t);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void setupWebView(Tab t) {
        WebView wv = t.webView;
        WebSettings s = wv.getSettings();
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(true);
        s.setSupportMultipleWindows(true);
        applySettings(t);
        applyUserAgent(t);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);  // chrome://inspect from the PC

        wv.addJavascriptInterface(new JsBridge(this, t), "FlashBridge");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            // Asynchronous channel for per-frame embed positions: FlashBridge calls are synchronous
            // and block the page's main thread, once per frame while scrolling/zooming. That
            // coincided with a WebView compositor crash on Flash pages (64-bit renderer of a
            // 32-bit app); postMessage never blocks the page.
            WebViewCompat.addWebMessageListener(wv, "FlashBridgeAsync", Collections.singleton("*"),
                    (view, message, origin, isMainFrame, reply) -> onEmbedMessage(message.getData()));
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            // Runs before page scripts, so swfobject & co. see "Shockwave Flash" installed.
            WebViewCompat.addDocumentStartJavaScript(wv, embedScript, Collections.singleton("*"));
            t.documentStartScript = true;
        } else {
            Log.w(TAG, "WebView has no DOCUMENT_START_SCRIPT; Flash detection may fail on some pages");
        }
        wv.setFindListener((active, count, done) -> {
            if (t == current && findBar.getVisibility() == View.VISIBLE) {
                findCount.setText(count == 0 ? "0/0" : (active + 1) + "/" + count);
            }
        });
        wv.setOnLongClickListener(v -> onWebLongPress(t));
        wv.setDownloadListener((url, ua, disposition, mime, length) -> {
            if (isSwfUrl(url) || "application/x-shockwave-flash".equals(mime)) {
                openSwf(t, url);
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Snackbar.make(root, "No app can download this file", Snackbar.LENGTH_SHORT).show();
            }
        });

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("flashbrowser://open-swf")) {
                    pickSwf();
                    return true;
                }
                if (isSwfUrl(url) && request.isForMainFrame()) {
                    openSwf(t, url);
                    return true;
                }
                String scheme = request.getUrl().getScheme();
                if (scheme != null && !scheme.equals("http") && !scheme.equals("https")
                        && !scheme.equals("file") && !scheme.equals("about") && !scheme.equals("data")
                        && !scheme.equals("javascript") && !scheme.equals("blob")) {
                    // mailto:, tel:, market:, intent:// ... -> the matching app.
                    try {
                        Intent i = scheme.equals("intent") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                                : new Intent(Intent.ACTION_VIEW, request.getUrl());
                        i.addCategory(Intent.CATEGORY_BROWSABLE);
                        i.setComponent(null);
                        i.setSelector(null);
                        startActivity(i);
                    } catch (Exception e) {
                        Snackbar.make(root, "No app can open this link", Snackbar.LENGTH_SHORT).show();
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (t.webView != view) return;
                destroyAllEmbeds(t);
                if (!url.startsWith("data:")) t.url = url;
                t.loading = true;
                t.progress = 10;
                t.favicon = favicon;
                if (!t.documentStartScript) view.evaluateJavascript(embedScript, null);
                if (t == current) updateToolbar();
                stripAdapter.notifyDataSetChanged();
            }

            /**
             * The page's renderer process died (crash or killed for memory). Unhandled, Android
             * kills the whole app; instead rebuild the WebView and reload the page.
             */
            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.w(TAG, "WebView renderer gone (crashed=" + detail.didCrash() + "); recreating");
                if (t.webView == view) recreateWebView(t, view.getUrl());
                return true;
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                if (t.webView != view) return;
                if (!url.startsWith("data:")) t.url = url;
                if (t == current) updateToolbar();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (t.webView != view) return;
                if (!t.documentStartScript) view.evaluateJavascript(embedScript, null);
                view.evaluateJavascript("window.__fb && __fb.scan()", null);
                t.loading = false;
                t.progress = 100;
                if (BrowserPrefs.bool(BrowserActivity.this, "save_history", true) && UrlUtil.isWeb(url)) {
                    String title = view.getTitle();
                    BrowserDb.write(() -> db.recordVisit(url, title));
                }
                if (t == current) updateToolbar();
                notifyTabsChanged();
            }
        });
        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                t.progress = newProgress;
                if (t == current) updateProgress();
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                t.title = title;
                String url = view.getUrl();
                if (BrowserPrefs.bool(BrowserActivity.this, "save_history", true)) {
                    BrowserDb.write(() -> db.updateTitle(url, title));
                }
                notifyTabsChanged();
            }

            @Override
            public void onReceivedIcon(WebView view, Bitmap icon) {
                t.favicon = icon;
                String host = UrlUtil.host(view.getUrl());
                BrowserDb.write(() -> db.saveIcon(host, icon));
                stripAdapter.notifyDataSetChanged();
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                                          Message resultMsg) {
                if (!isUserGesture && !BrowserPrefs.bool(BrowserActivity.this, "popups", true)) {
                    Snackbar.make(root, "Pop-up blocked", Snackbar.LENGTH_SHORT).show();
                    return false;
                }
                Tab nt = newTab(null, false, t);
                ensureWebView(nt);
                nt.url = "about:blank";
                selectTab(nt);
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(nt.webView);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onCloseWindow(WebView window) {
                for (Tab x : tabs) {
                    if (x.webView == window) {
                        closeTab(x, false);
                        break;
                    }
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                showCustomView(view, callback);
            }

            @Override
            public void onHideCustomView() {
                hideCustomView();
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (BuildConfig.DEBUG) {
                    Log.d("FlashBrowserJS", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                }
                return true;
            }
        });
    }

    /** Long-press on a link: Chrome-style bottom sheet. */
    private boolean onWebLongPress(Tab t) {
        if (t.webView == null) return false;
        WebView.HitTestResult r = t.webView.getHitTestResult();
        int type = r.getType();
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE && r.getExtra() != null) {
            showLinkSheet(t, r.getExtra());
            return true;
        }
        if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            Handler h = new Handler(Looper.getMainLooper(), msg -> {
                String url = msg.getData().getString("url");
                if (url != null) showLinkSheet(t, url);
                return true;
            });
            t.webView.requestFocusNodeHref(h.obtainMessage());
            return true;
        }
        return false;
    }

    private void showLinkSheet(Tab t, String url) {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(4), 0, dp(16));
        TextView header = new TextView(this);
        header.setText(url);
        header.setMaxLines(2);
        header.setEllipsize(TextUtils.TruncateAt.END);
        header.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        header.setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant));
        header.setPadding(dp(24), dp(8), dp(24), dp(12));
        col.addView(header);
        addSheetItem(col, sheet, R.drawable.ic_tab_add, "Open in new tab", () -> {
            Tab nt = newTab(url, false, t);
            Snackbar.make(root, "Opened in new tab", Snackbar.LENGTH_LONG)
                    .setAction("Switch", v -> selectTab(nt)).show();
        });
        addSheetItem(col, sheet, R.drawable.ic_open_in_new, "Open in new tab and switch",
                () -> newTab(url, true, t));
        addSheetItem(col, sheet, R.drawable.ic_copy, "Copy link address", () -> copyText(url));
        addSheetItem(col, sheet, R.drawable.ic_share, "Share link", () -> shareUrl(url, null));
        addSheetItem(col, sheet, R.drawable.ic_star_border, "Bookmark link",
                () -> BrowserDialogs.editBookmark(this, url, UrlUtil.display(url), false, false,
                        this::refreshStar));
        sheet.setContentView(col);
        sheet.show();
    }

    private void addSheetItem(LinearLayout col, BottomSheetDialog sheet, int icon, String label,
                              Runnable action) {
        View item = LayoutInflater.from(this).inflate(R.layout.item_menu, col, false);
        ((ImageView) item.findViewById(R.id.icon)).setImageResource(icon);
        ((TextView) item.findViewById(R.id.label)).setText(label);
        item.setPadding(dp(24), 0, dp(16), 0);
        item.setOnClickListener(v -> {
            sheet.dismiss();
            action.run();
        });
        col.addView(item, new LinearLayout.LayoutParams(-1, dp(52)));
    }

    WebView webViewForInstance(int instanceId) {
        Tab t = embedOwner.get(instanceId);
        if (t == null) t = current;
        return t != null ? t.webView : null;
    }

    private void recreateWebView(Tab t, String url) {
        if (t != current) {
            // Background tab: reload it when it is shown again.
            destroyWebView(t);
            t.lazyUrl = TextUtils.isEmpty(url) ? null : url;
            return;
        }
        destroyWebView(t);
        String target = url != null ? url : t.url;
        long now = android.os.SystemClock.elapsedRealtime();
        boolean again = t.rendererGoneAt != 0 && now - t.rendererGoneAt < 30_000;
        t.rendererGoneAt = now;
        if (again) {
            // Crashed again right after the automatic reload: don't loop, let the user decide.
            t.lazyUrl = TextUtils.isEmpty(target) ? null : target;
            showCurrent();
            Snackbar.make(root, "This page keeps crashing.", Snackbar.LENGTH_INDEFINITE)
                    .setAction("Reload", v -> {
                        if (tabs.contains(t)) loadInTab(t, target);
                    })
                    .show();
            return;
        }
        Snackbar.make(root, "The page stopped working and was reloaded.", Snackbar.LENGTH_SHORT).show();
        loadInTab(t, target);
    }

    /** FlashBridgeAsync messages: "r,id,x,y,w,h,cssW,cssH" (embed moved) or "x,id" (removed). */
    private void onEmbedMessage(String data) {
        if (data == null) return;
        String[] f = data.split(",");
        try {
            if (f.length == 8 && f[0].equals("r")) {
                updateEmbedRect(Integer.parseInt(f[1]), Float.parseFloat(f[2]), Float.parseFloat(f[3]),
                        Float.parseFloat(f[4]), Float.parseFloat(f[5]), Float.parseFloat(f[6]),
                        Float.parseFloat(f[7]));
            } else if (f.length == 2 && f[0].equals("x")) {
                removeEmbed(Integer.parseInt(f[1]));
            }
        } catch (NumberFormatException ignored) {
        }
    }

    void evaluateAsync(int instanceId, String js) {
        WebView wv = webViewForInstance(instanceId);
        if (wv != null) wv.evaluateJavascript(js, null);
    }

    private static boolean isSwfUrl(String url) {
        String path = Uri.parse(url).getPath();
        return path != null && path.toLowerCase().endsWith(".swf");
    }

    /** Wraps a bare SWF URL in a full-window page so it goes through the normal embed path. */
    private void openSwf(Tab t, String url) {
        ensureWebView(t);
        String html = "<!DOCTYPE html><html><head>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,user-scalable=no'>"
                + "<style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}</style>"
                + "</head><body><embed type='application/x-shockwave-flash' src='"
                + TextUtils.htmlEncode(url) + "' width='100%' height='100%' allowscriptaccess='always'"
                + " allowfullscreen='true' quality='high'></body></html>";
        t.webView.loadDataWithBaseURL(url, html, "text/html", "utf-8", null);
        t.url = url;
        if (t == current) showCurrent();
    }

    @SuppressWarnings("deprecation")
    private void pickSwf() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/x-shockwave-flash",
                "application/vnd.adobe.flash.movie", "application/octet-stream"});
        startActivityForResult(i, REQ_PICK_SWF);
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_SWF && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
            }
            if (current == null) newTab("", true, null);
            openSwf(current, uri.toString());
        }
    }

    // ========================================================================= embeds =====
    void createEmbed(Tab t, int id, String[] names, String[] values, String src, String pageUrl, int jsId) {
        if (embedOwner.get(id) != null || t.webView == null || t.overlay == null) return;
        String absSrc = NetworkLoader.resolve(pageUrl, src);
        FlashView v = new FlashView(this, id, names, values, absSrc, pageUrl, jsId);
        t.embeds.put(id, v);
        embedOwner.put(id, t);
        // Real size arrives with the first rect() call from flash_embed.js. A FlashView in a
        // background tab gets no surface (hidden), so Flash only starts once the tab is shown.
        t.overlay.addView(v, new FrameLayout.LayoutParams(1, 1));
        updateKeepScreenOn();
        Log.i(TAG, "embed #" + id + " (tab " + t.id + ") " + absSrc);
    }

    void updateEmbedRect(int id, float x, float y, float w, float h, float cssW, float cssH) {
        Tab t = embedOwner.get(id);
        FlashView v = t != null ? t.embeds.get(id) : null;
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
        int cw = Math.max(1, Math.round(cssW)), ch = Math.max(1, Math.round(cssH));
        v.setContentSize(cw, ch);
        if (BuildConfig.DEBUG) Log.d(TAG, "embed #" + id + " rect " + Math.round(x) + "," + Math.round(y) + " " + wi + "x" + hi
                + " content " + cw + "x" + ch);
    }

    void removeEmbed(int id) {
        Tab t = embedOwner.get(id);
        if (t == null) return;
        FlashView v = t.embeds.get(id);
        embedOwner.remove(id);
        t.embeds.remove(id);
        if (fullScreenInstance == id) exitFullScreen(id);
        releaseVideoSurfaces(id);
        if (v != null) {
            v.destroy();
            if (t.overlay != null) t.overlay.removeView(v);
        }
        runtime.forgetInstance(id);
        updateKeepScreenOn();
    }

    private void destroyAllEmbeds(Tab t) {
        while (t.embeds.size() > 0) removeEmbed(t.embeds.keyAt(0));
    }

    private void updateKeepScreenOn() {
        boolean flashOnPage = current != null && current.embeds.size() > 0
                && BrowserPrefs.bool(this, "keep_screen_on", true);
        if (flashOnPage || flashKeepScreenOn) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ================================================================= video windows =====
    /** Hardware-video overlay windows Flash may ask for (ANPVideoInterfaceV1). */
    private static final class VideoWindow {
        int instanceId;
        SurfaceTexture texture;
        Surface surface;
        TextureView view;
        FrameLayout parent;
    }

    private final HashMap<Long, VideoWindow> videoWindows = new HashMap<>();

    void addVideoSurface(int instanceId, long key, SurfaceTexture st, Surface s) {
        VideoWindow w = new VideoWindow();
        w.instanceId = instanceId;
        w.texture = st;
        w.surface = s;
        videoWindows.put(key, w);
    }

    void setVideoRect(int instanceId, long key, float l, float t, float r, float b) {
        VideoWindow w = videoWindows.get(key);
        Tab tab = embedOwner.get(instanceId);
        FlashView host = tab != null ? tab.embeds.get(instanceId) : null;
        if (w == null || host == null || tab.overlay == null) return;
        if (w.view == null) {
            w.view = new TextureView(this);
            w.view.setSurfaceTexture(w.texture);
            w.parent = tab.overlay;
            w.parent.addView(w.view, new FrameLayout.LayoutParams(1, 1));
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) w.view.getLayoutParams();
        lp.width = Math.max(1, Math.round(r - l));
        lp.height = Math.max(1, Math.round(b - t));
        w.view.setLayoutParams(lp);
        w.view.setTranslationX(host.getTranslationX() + l);
        w.view.setTranslationY(host.getTranslationY() + t);
    }

    void releaseVideoSurface(long key) {
        VideoWindow w = videoWindows.remove(key);
        if (w == null) return;
        if (w.view != null && w.parent != null) w.parent.removeView(w.view);
        w.surface.release();
        w.texture.release();
    }

    private void releaseVideoSurfaces(int instanceId) {
        for (Long key : new ArrayList<>(videoWindows.keySet())) {
            if (videoWindows.get(key).instanceId == instanceId) releaseVideoSurface(key);
        }
    }

    // ================================================================= plugin requests =====
    void navigateFromPlugin(int instanceId, String url, String target) {
        Tab t = embedOwner.get(instanceId);
        if (t == null) t = current;
        if (t == null) return;
        String abs = NetworkLoader.resolve(runtime.pageUrl(instanceId), url);
        if (abs.regionMatches(true, 0, "javascript:", 0, 11)) {
            if (t.webView != null) t.webView.evaluateJavascript(abs.substring(11), null);
        } else if ("_blank".equalsIgnoreCase(target) || "_new".equalsIgnoreCase(target)) {
            newTab(abs, true, t);
        } else {
            loadInTab(t, abs);
        }
    }

    void showKeyboard(int id, boolean show) {
        Tab t = embedOwner.get(id);
        FlashView v = t != null ? t.embeds.get(id) : null;
        if (v != null) v.showKeyboard(show);
    }

    void setKeepScreenOn(boolean on) {
        flashKeepScreenOn = on;
        updateKeepScreenOn();
    }

    /** The Flash movie to type into: the focused one, else the largest visible one. */
    private FlashView keyboardTarget(Tab t) {
        FlashView best = null;
        long bestArea = -1;
        for (int i = 0; i < t.embeds.size(); i++) {
            FlashView v = t.embeds.valueAt(i);
            if (v.hasFocus()) return v;
            long area = v.getVisibility() == View.VISIBLE ? (long) v.getWidth() * v.getHeight() : 0;
            if (area > bestArea) {
                bestArea = area;
                best = v;
            }
        }
        return best;
    }

    void setContentInverted(int id, boolean inverted) {
        Tab t = embedOwner.get(id);
        FlashView v = t != null ? t.embeds.get(id) : null;
        if (v != null) v.setContentInverted(inverted);
    }

    void setFullScreenOrientation(int id, int anpOrientation) {
        switch (anpOrientation) {
            case 1: fullScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE; break;
            case 2: fullScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; break;
            case 3: fullScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; break;
            case 4: fullScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; break;
            default: fullScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; break;
        }
        if (fullScreenInstance == id) setRequestedOrientation(fullScreenOrientation);
    }

    private void enterImmersive() {
        hideTabSwitcher(false);
        urlBar.clearFocus();
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        if (Build.VERSION.SDK_INT >= 28) {
            // Notched 20:9 / 21:9 phones: let the black area cover the cutout too.
            WindowManager.LayoutParams a = getWindow().getAttributes();
            a.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(a);
        }
    }

    private void leaveImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams a = getWindow().getAttributes();
            a.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            getWindow().setAttributes(a);
        }
        applyWindowClass();
    }

    /** Flash asked for full screen; it hands us its own Java view (FlashPaintSurface). */
    void enterFullScreen(int id, View pluginView) {
        if (fullScreenInstance >= 0) return;
        fullScreenInstance = id;
        fullScreenView = pluginView;
        if (pluginView != null) {
            if (pluginView.getParent() instanceof ViewGroup)
                ((ViewGroup) pluginView.getParent()).removeView(pluginView);
            // The full-screen layer is still hidden (size 0): size the box from the window.
            View decor = getWindow().getDecorView();
            FrameLayout.LayoutParams lp = fullScreenParams(decor.getWidth(), decor.getHeight());
            fullScreenLayer.addView(pluginView, lp);
            fitFlashSurface(pluginView, lp.width > 0 ? lp.width : decor.getWidth(),
                    lp.height > 0 ? lp.height : decor.getHeight());
        }
        fullScreenLayer.setTapFirst(true);
        fullScreenLayer.setVisibility(View.VISIBLE);
        enterImmersive();
        setRequestedOrientation(fullScreenOrientation);
    }

    /**
     * Flash games are designed for 4:3 / 16:9 screens, not a tall phone or an ultra-wide 21:9
     * one. The shape is a setting: in portrait a centered box (4:3 by default) with black bars
     * above and below; in landscape the screen width is capped at 16:9 by default, so 20:9 and
     * 21:9 phones get bars at the sides. The black fullScreenLayer provides the bars.
     */
    private FrameLayout.LayoutParams fullScreenParams(int w, int h) {
        FrameLayout.LayoutParams fill = new FrameLayout.LayoutParams(-1, -1);
        if (w <= 0 || h <= 0) return fill;
        FrameLayout.LayoutParams lp;
        if (h > w) {
            float ratio;
            switch (BrowserPrefs.fullScreenPortrait(this)) {
                case "fill": return fill;
                case "1:1": ratio = 1f; break;
                case "16:9": ratio = 16f / 9f; break;
                default: ratio = 4f / 3f; break;
            }
            int boxH = Math.min(h, Math.round(w / ratio));
            lp = new FrameLayout.LayoutParams(w, boxH);
        } else {
            float ratio;
            switch (BrowserPrefs.fullScreenLandscape(this)) {
                case "fill": return fill;
                case "4:3": ratio = 4f / 3f; break;
                default: ratio = 16f / 9f; break;
            }
            if (w <= Math.round(h * ratio) + 2) return fill;  // already that shape or narrower
            lp = new FrameLayout.LayoutParams(Math.round(h * ratio), h);
        }
        lp.gravity = Gravity.CENTER;
        return lp;
    }

    /** Re-fit the full-screen view when the screen rotates while in full screen. */
    private void refitFullScreenView() {
        View v = fullScreenView;
        if (v == null || v.getParent() != fullScreenLayer) return;
        FrameLayout.LayoutParams want = fullScreenParams(fullScreenLayer.getWidth(),
                fullScreenLayer.getHeight());
        FrameLayout.LayoutParams have = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (have.width != want.width || have.height != want.height || have.gravity != want.gravity) {
            v.setLayoutParams(want);
        }
        fitFlashSurface(v, want.width > 0 ? want.width : fullScreenLayer.getWidth(),
                want.height > 0 ? want.height : fullScreenLayer.getHeight());
    }

    /**
     * Flash's full-screen view (com.adobe.flashplayer.FlashPaintSurface) only accepts a surface
     * whose size equals the "screen size" Flash was last told through nativeOrientationChanged,
     * and the view only reports that when it sees the orientation *change*. Entering full screen
     * without rotating therefore leaves Flash expecting 0x0, and its plugin thread waits forever
     * for a matching surface (frozen game; Firefox avoided it only by forcing landscape). Pin the
     * surface to the box we show and report exactly that size to Flash, marking the orientation
     * as seen so the view does not override it with the whole display's size.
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
            java.lang.reflect.Method changed = c.getDeclaredMethod("nativeOrientationChanged",
                    int.class, int.class, int.class, int.class);
            for (java.lang.reflect.AccessibleObject o : new java.lang.reflect.AccessibleObject[]{
                    npp, valid, lock, last, changed}) {
                o.setAccessible(true);
            }
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            synchronized (lock.get(v)) {
                if (valid.getBoolean(v)) changed.invoke(v, npp.getInt(v), rotation, w, h);
                last.setInt(v, rotation);
            }
            if (BuildConfig.DEBUG) Log.d(TAG, "Flash full-screen surface " + w + "x" + h);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "cannot size Flash's full-screen surface", e);
        }
    }

    void exitFullScreen(int id) {
        if (fullScreenInstance != id) return;
        if (fullScreenView != null) fullScreenLayer.removeView(fullScreenView);
        fullScreenView = null;
        fullScreenInstance = -1;
        fullScreenLayer.setTapFirst(false);
        if (customView == null) fullScreenLayer.setVisibility(View.GONE);
        leaveImmersive();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    private void exitAnyFullScreen() {
        if (customView != null) hideCustomView();
        if (fullScreenInstance >= 0) {
            int id = fullScreenInstance;
            FlashNative.nativeExitFullScreen(id);
            exitFullScreen(id);
        }
    }

    /** HTML5 video full screen (WebChromeClient.onShowCustomView). */
    private void showCustomView(View view, WebChromeClient.CustomViewCallback callback) {
        if (customView != null || fullScreenInstance >= 0) {
            callback.onCustomViewHidden();
            return;
        }
        customView = view;
        customViewCallback = callback;
        fullScreenLayer.addView(view, new FrameLayout.LayoutParams(-1, -1));
        fullScreenLayer.setVisibility(View.VISIBLE);
        enterImmersive();
    }

    private void hideCustomView() {
        if (customView == null) return;
        fullScreenLayer.removeView(customView);
        customView = null;
        if (fullScreenInstance < 0) fullScreenLayer.setVisibility(View.GONE);
        WebChromeClient.CustomViewCallback cb = customViewCallback;
        customViewCallback = null;
        leaveImmersive();
        if (cb != null) cb.onCustomViewHidden();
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
