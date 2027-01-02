package com.rte.shell;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.rte.server.http.Avatars;

import java.util.function.Consumer;

/** The avatar pictures of the desktop version's "Create New Empire" page (new.html), to tap one. */
public final class AvatarGrid {
    private AvatarGrid() {}

    /** current: the file name that is framed, or null. */
    public static View create(GameActivity a, String current, Consumer<String> onPick) {
        LinearLayout grid = GameUi.column(a);
        LinearLayout row = null;
        int m = GameUi.dp(a, 3);
        // both panels that show it are at least 0.78 of the screen wide; 72 dp: their borders
        int perRow = Math.max(4, Math.min(8, (int) (a.screenWidth() * 0.78f - GameUi.dp(a, 72)) / GameUi.dp(a, 62)));
        for (int i = 0; i < Avatars.LIST.size(); i++) {
            if (i % perRow == 0) grid.addView(row = GameUi.row(a));
            String name = Avatars.LIST.get(i);
            ImageView picture = GameUi.icon(a, "templates/img/avatars/" + name, 50);
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout frame = new FrameLayout(a);
            frame.setPadding(m, m, m, m);
            frame.setBackgroundColor(name.equals(current) ? GameUi.GOLD_LIGHT : GameUi.CARD_LINE);
            frame.addView(picture);
            frame.setContentDescription("Avatar " + (i + 1));
            frame.setOnClickListener(v -> {
                GameUi.click();
                onPick.accept(name);
            });
            row.addView(frame, GameUi.margins(GameUi.lp(-2, -2), m, m, m, m));
        }
        return grid;
    }
}
