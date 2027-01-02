package com.rte.shell;

import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The game menu (menu button or Back): save editor, Empire Points, settings, save import, multiplayer, reload. */
final class MenuPanel extends GamePanel {

    MenuPanel(GameActivity a) {
        super(a, "Menu", 0.52f, -1, false);
        LinearLayout grid = GameUi.column(c);
        String joined = a.joinedHost();
        if (joined != null) {
            TextView where = GameUi.text(c, "Playing on " + joined, 13, GameUi.LABEL, true);
            where.setGravity(Gravity.CENTER);
            grid.addView(where, GameUi.margins(GameUi.lp(-1, -2), 0, 0, 0, GameUi.dp(c, 6)));
        }
        addRow(grid, GameUi.button(c, "Resume", GameUi.Kind.GREEN, v -> close()),
                GameUi.button(c, "Save editor", GameUi.Kind.BLUE, v -> { close(); a.openSaveEditor(); }));
        addRow(grid, GameUi.button(c, "Get Empire Points", GameUi.Kind.GREEN, v -> { close(); a.getEmpirePoints(); }),
                GameUi.button(c, "Settings", GameUi.Kind.BLUE, v -> { close(); a.openSettings(); }));
        addRow(grid, GameUi.button(c, "Import save.db", GameUi.Kind.BLUE, v -> { close(); a.openImport(); }),
                GameUi.button(c, "Multiplayer", GameUi.Kind.ORANGE, v -> { close(); a.openMultiplayer(); }));
        addRow(grid, GameUi.button(c, "Reload game", GameUi.Kind.DARK, v -> { close(); a.reloadGame(); }),
                GameUi.button(c, "Exit", GameUi.Kind.RED, v -> {
                    close();
                    a.moveTaskToBack(true);
                }));
        content.addView(grid);
    }

    private void addRow(LinearLayout grid, TextView left, TextView right) {
        LinearLayout r = GameUi.row(c);
        int m = GameUi.dp(c, 5);
        r.addView(left, GameUi.margins(GameUi.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1), m, m, m, m));
        if (right != null) r.addView(right, GameUi.margins(GameUi.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1), m, m, m, m));
        else r.addView(new android.view.View(c), GameUi.lp(0, 1, 1));
        grid.addView(r);
    }
}
