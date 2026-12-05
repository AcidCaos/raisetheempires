package app.flashbrowser;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.PreferenceManager;

/** Typed access to the user's settings (res/xml/preferences.xml). */
final class BrowserPrefs {
    /** Bumped when a setting needs the browser screen rebuilt (theme, wallpaper colors). */
    static final String KEY_UI_STAMP = "ui_stamp";

    private BrowserPrefs() {}

    static SharedPreferences get(Context c) {
        return PreferenceManager.getDefaultSharedPreferences(c);
    }

    static void initDefaults(Context c) {
        PreferenceManager.setDefaultValues(c, R.xml.preferences, false);
    }

    static String searchUrl(Context c, String query) {
        String q = Uri.encode(query);
        switch (get(c).getString("search_engine", "google")) {
            case "bing": return "https://www.bing.com/search?q=" + q;
            case "duckduckgo": return "https://duckduckgo.com/?q=" + q;
            case "yahoo": return "https://search.yahoo.com/search?p=" + q;
            case "ecosia": return "https://www.ecosia.org/search?q=" + q;
            default: return "https://www.google.com/search?q=" + q;
        }
    }

    static String searchEngineName(Context c) {
        switch (get(c).getString("search_engine", "google")) {
            case "bing": return "Bing";
            case "duckduckgo": return "DuckDuckGo";
            case "yahoo": return "Yahoo";
            case "ecosia": return "Ecosia";
            default: return "Google";
        }
    }

    /** Home page URL, or "" for the new tab page. */
    static String homeUrl(Context c) {
        String s = get(c).getString("home_url", "");
        return s == null ? "" : s.trim();
    }

    static boolean bool(Context c, String key, boolean def) {
        return get(c).getBoolean(key, def);
    }

    static int textZoom(Context c) {
        try {
            return Integer.parseInt(get(c).getString("text_zoom", "100"));
        } catch (NumberFormatException e) {
            return 100;
        }
    }

    /** "auto", "phone" or "tablet". */
    static String layoutMode(Context c) {
        return get(c).getString("layout_mode", "auto");
    }

    static String fullScreenPortrait(Context c) {
        return get(c).getString("fs_portrait", "4:3");
    }

    static String fullScreenLandscape(Context c) {
        return get(c).getString("fs_landscape", "16:9");
    }

    /** FlashNative.TOUCH_MODE_* from the "touch_input" preference. */
    static int touchMode(Context c) {
        switch (get(c).getString("touch_input", "desktop")) {
            case "mouse": return FlashNative.TOUCH_MODE_MOUSE;
            case "touch": return FlashNative.TOUCH_MODE_TOUCH;
            default: return FlashNative.TOUCH_MODE_DESKTOP;
        }
    }

    static int nightMode(Context c) {
        switch (get(c).getString("theme", "system")) {
            case "light": return AppCompatDelegate.MODE_NIGHT_NO;
            case "dark": return AppCompatDelegate.MODE_NIGHT_YES;
            default: return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }

    static int uiStamp(Context c) {
        return get(c).getInt(KEY_UI_STAMP, 0);
    }

    static void bumpUiStamp(Context c) {
        get(c).edit().putInt(KEY_UI_STAMP, uiStamp(c) + 1).apply();
    }
}
