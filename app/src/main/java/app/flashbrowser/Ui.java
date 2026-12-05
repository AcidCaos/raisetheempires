package app.flashbrowser;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/** Small UI helpers (dp, theme colors, system bars, responsive widths). */
final class Ui {
    private Ui() {}

    static int dp(Context c, float dp) {
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }

    static int attrColor(Context c, int attr) {
        TypedValue tv = new TypedValue();
        c.getTheme().resolveAttribute(attr, tv, true);
        return tv.resourceId != 0 ? c.getColor(tv.resourceId) : tv.data;
    }

    static boolean isNight(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Status/navigation bar color plus matching (dark or light) icons. */
    static void styleSystemBars(Activity a, int statusColor, int navColor) {
        Window w = a.getWindow();
        w.setStatusBarColor(statusColor);
        w.setNavigationBarColor(navColor);
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(w, w.getDecorView());
        boolean light = !isNight(a);
        c.setAppearanceLightStatusBars(light);
        c.setAppearanceLightNavigationBars(light);
    }

    /**
     * On tablets and wide landscape screens, keep reading content (lists, settings, the new tab
     * page) at a comfortable width instead of stretching it edge to edge.
     */
    static void limitWidth(View v, int maxDp) {
        Context c = v.getContext();
        int screenDp = c.getResources().getConfiguration().screenWidthDp;
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        int want = screenDp > maxDp ? dp(c, maxDp) : ViewGroup.LayoutParams.MATCH_PARENT;
        if (lp.width != want) {
            lp.width = want;
            v.setLayoutParams(lp);
        }
    }
}
