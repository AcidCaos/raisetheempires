package app.flashbrowser;

import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rte.server.py.Json;
import com.rte.server.py.Py;
import com.rte.shell.AvatarGrid;
import com.rte.shell.GamePanel;
import com.rte.shell.GameUi;

/** Settings of Empires &amp; Allies Flash: the player's avatar, how touches reach Flash Player, the UI size and
 * the game's language. */
final class FlashSettingsPanel extends GamePanel {
    private final MainActivity a;
    private boolean needsReload;
    private String avatar;

    FlashSettingsPanel(MainActivity a) {
        super(a, "Settings", 0.78f, 0.9f, true);
        this.a = a;
        render();
        new Thread(() -> {
            try {
                Object current = Py.get(Json.parse(a.callServer("GET", "/rte/profile")), "avatar", null);
                a.runOnUiThread(() -> {
                    avatar = current != null ? Py.str(current) : null;
                    render();
                });
            } catch (Exception e) {
                android.util.Log.w("EmpiresApp", "no avatar: " + e);
            }
        }, "rte-avatar").start();
        setOnClosed(() -> { if (needsReload) a.reloadGame(); });
    }

    private void pickAvatar(String name) {
        if (name.equals(avatar)) return;
        new Thread(() -> {
            try {
                a.callServer("POST", "/rte/avatar?name=" + name);
                a.runOnUiThread(() -> {
                    avatar = name;
                    needsReload = true;
                    render();
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> GamePanel.message(a, "Avatar", "Could not change the avatar: " + e.getMessage()));
            }
        }, "rte-avatar").start();
    }

    private void render() {
        content.removeAllViews();
        LinearLayout avatars = GameUi.card(c, true);
        avatars.addView(GameUi.label(c, "Avatar"));
        avatars.addView(AvatarGrid.create(a, avatar, this::pickAvatar));
        avatars.addView(GameUi.text(c, "Your picture, also for the players you play with.", 12, GameUi.TEXT_DIM, false));
        content.addView(avatars, GameUi.margins(GameUi.lp(-1, -2), 0, GameUi.dp(c, 4), 0, GameUi.dp(c, 4)));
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
