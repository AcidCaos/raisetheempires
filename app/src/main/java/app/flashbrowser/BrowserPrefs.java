package app.flashbrowser;

import android.content.Context;
import android.content.SharedPreferences;

/** The Flash Player settings of FlashBrowser that the game still uses: how touches reach Flash. */
public final class BrowserPrefs {
    private BrowserPrefs() {}

    public static final String KEY_TOUCH = "touch_input";

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences("flash_prefs", Context.MODE_PRIVATE);
    }

    /** FlashNative.TOUCH_MODE_* from the "touch_input" preference ("desktop" = tap-first, the default). */
    public static int touchMode(Context c) {
        switch (get(c).getString(KEY_TOUCH, "desktop")) {
            case "mouse": return FlashNative.TOUCH_MODE_MOUSE;
            case "touch": return FlashNative.TOUCH_MODE_TOUCH;
            default: return FlashNative.TOUCH_MODE_DESKTOP;
        }
    }
}
