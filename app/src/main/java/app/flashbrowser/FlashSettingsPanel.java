package app.flashbrowser;

import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rte.shell.GamePanel;
import com.rte.shell.GameUi;

/** Settings of Empires &amp; Allies Flash: how touches reach Flash Player, the UI size and the game's language. */
final class FlashSettingsPanel extends GamePanel {
    private final MainActivity a;
    private boolean needsReload;

    FlashSettingsPanel(MainActivity a) {
        super(a, "Settings", 0.78f, 0.9f, true);
        this.a = a;
        render();
        setOnClosed(() -> { if (needsReload) a.reloadGame(); });
    }

    private void render() {
        content.removeAllViews();
        String touch = BrowserPrefs.get(a).getString(BrowserPrefs.KEY_TOUCH, "desktop");
        group("Touch controls", new String[][]{{"desktop", "Tap first"}, {"touch", "Touch"}, {"mouse", "Mouse"}}, touch,
                v -> BrowserPrefs.get(a).edit().putString(BrowserPrefs.KEY_TOUCH, v).apply(), false,
                "Tap first: a tap is a mouse click, dragging moves the map (best for this game). Touch: Flash gets raw touches.");
        group("UI size", new String[][]{{"normal", "Normal"}, {"large", "Large"}, {"xlarge", "Extra large"}},
                a.pageSetting("ui", "normal"), v -> a.setPageSetting("ui", v), true,
                "Bigger buttons and text, a bit less map on screen.");
        group("Language", new String[][]{{"en", "English"}, {"id", "Bahasa Indonesia"}, {"es", "Español"}, {"it", "Italiano"}, {"pt", "Português"}, {"nl", "Nederlands"}, {"de", "Deutsch"}, {"fr", "Français"}, {"tr", "Türkçe"}},
                a.pageSetting("lang", "en"), v -> a.setPageSetting("lang", v), true,
                "English is the game's original text.");
        if (needsReload) {
            TextView t = GameUi.text(c, "The game reloads when you close the settings.", 12, GameUi.LABEL, true);
            t.setGravity(Gravity.CENTER);
            content.addView(t, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 8), 0, 0));
        }
    }

    private interface Choice { void set(String value); }

    private void group(String title, String[][] options, String current, Choice choice, boolean reload, String note) {
        LinearLayout card = GameUi.card(c, true);
        card.addView(GameUi.label(c, title));
        int perRow = options.length > 4 ? 3 : options.length;
        LinearLayout row = null;
        for (int k = 0; k < options.length; k++) {
            String[] o = options[k];
            if (k % perRow == 0) {
                row = GameUi.row(c);
                card.addView(row);
            }
            boolean on = o[0].equals(current);
            TextView b = GameUi.button(c, o[1], on ? GameUi.Kind.ORANGE : GameUi.Kind.BLUE, v -> {
                if (o[0].equals(current)) return;
                choice.set(o[0]);
                if (reload) needsReload = true;
                render();
            });
            row.addView(b, GameUi.margins(GameUi.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1), GameUi.dp(c, 3), GameUi.dp(c, 6), GameUi.dp(c, 3), GameUi.dp(c, 4)));
        }
        card.addView(GameUi.text(c, note, 12, GameUi.TEXT_DIM, false));
        content.addView(card, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 4), 0, GameUi.dp(c, 4)));
    }
}
