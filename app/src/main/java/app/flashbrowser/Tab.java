package app.flashbrowser;

import android.graphics.Bitmap;
import android.util.SparseArray;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * One browser tab: a WebView with its own overlay of Flash views. A tab showing the new tab
 * page has no WebView at all. Background tabs keep their page (Flash paused); a tab restored
 * from the last session only loads when it is first shown ({@link #lazyUrl}).
 */
final class Tab {
    private static int sNextId = 1;

    final int id = sNextId++;
    /** WebView + overlay container in R.id.tab_host; null while on the new tab page. */
    FrameLayout root;
    WebView webView;
    /** FlashViews (and video windows) positioned over their placeholders. */
    FrameLayout overlay;
    final SparseArray<FlashView> embeds = new SparseArray<>();

    String url = "";
    String title = "";
    Bitmap favicon;
    Bitmap thumbnail;
    int progress = 100;
    boolean loading;
    boolean desktop;
    boolean documentStartScript;
    /** Restored from the previous session but not loaded yet. */
    String lazyUrl;
    /** Tab that opened this one (back from its first page returns there, like Chrome). */
    Tab opener;
    /** The new tab page has been shown in this tab (back from its first page returns to it). */
    boolean ntpShown;
    boolean backToNtp;
    /** Flash/WebView currently resumed (only the visible tab, while the app is in front). */
    boolean active;
    /** When the page's renderer last died (crash-loop guard), SystemClock.elapsedRealtime(). */
    long rendererGoneAt;

    boolean isNewTabPage() {
        return webView == null && lazyUrl == null;
    }

    /** URL to show/persist: the page, a not-yet-loaded restored URL, or "" for the NTP. */
    String effectiveUrl() {
        if (lazyUrl != null) return lazyUrl;
        return url == null ? "" : url;
    }

    String displayTitle() {
        if (isNewTabPage()) return "New tab";
        if (title != null && !title.isEmpty() && !title.equals(url)) return title;
        String u = effectiveUrl();
        return u.isEmpty() ? "New tab" : UrlUtil.display(u);
    }
}
