package com.rte.shell;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * A game-styled popup: dimmed backdrop, framed panel with a title ribbon and a close button. Panels stack in a
 * {@link Host} (the menu opens the save editor on top of it, ...); Back or X closes the top one.
 */
public class GamePanel {
    protected final GameActivity activity;
    protected final Context c;
    private final FrameLayout backdrop;
    private final LinearLayout panel;
    protected final LinearLayout content;
    private final TextView ribbon;
    private Runnable onClosed;

    /** widthFraction/heightFraction: of the screen; scroll: wrap the content in a ScrollView. */
    public GamePanel(GameActivity activity, String title, float widthFraction, float heightFraction, boolean scroll) {
        this.activity = activity;
        this.c = activity;
        backdrop = new FrameLayout(c);
        backdrop.setBackgroundColor(0xA0000000);
        backdrop.setClickable(true); // the game below gets no touches
        backdrop.setOnClickListener(v -> { /* swallow */ });

        int w = (int) (activity.screenWidth() * widthFraction), h = (int) (activity.screenHeight() * heightFraction);
        FrameLayout frame = new FrameLayout(c);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(w, heightFraction > 0 ? h : ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        backdrop.addView(frame, fp);

        panel = GameUi.column(c);
        panel.setBackground(GameUi.panelBackground(c));
        int pad = GameUi.dp(c, 16);
        panel.setPadding(pad, GameUi.dp(c, 30), pad, pad);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                heightFraction > 0 ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.topMargin = GameUi.dp(c, 16);
        frame.addView(panel, pp);

        content = GameUi.column(c);
        if (scroll) {
            ScrollView sv = new ScrollView(c);
            sv.setFillViewport(true);
            sv.setVerticalScrollBarEnabled(true);
            sv.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            panel.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    heightFraction > 0 ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        } else {
            panel.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    heightFraction > 0 ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }

        ribbon = GameUi.ribbon(c, title);
        frame.addView(ribbon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        TextView x = GameUi.closeButton(c, v -> close());
        int xs = GameUi.dp(c, 38);
        FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(xs, xs, Gravity.TOP | Gravity.END);
        xp.topMargin = GameUi.dp(c, 2);
        xp.rightMargin = -GameUi.dp(c, 4);
        frame.addView(x, xp);
        frame.setClipChildren(false);
        backdrop.setClipChildren(false);
    }

    public void setTitle(String title) { ribbon.setText(title); }

    public void setOnClosed(Runnable r) { onClosed = r; }

    public void show() {
        activity.panels().push(this);
        GameUi.popIn(backdrop.getChildAt(0));
        onShown();
    }

    protected void onShown() {}

    public void close() {
        activity.panels().remove(this);
        if (onClosed != null) onClosed.run();
    }

    View root() { return backdrop; }

    /** A short game-style message popup on top of everything ("Saved!", errors...). */
    public static GamePanel message(GameActivity activity, String title, String text) {
        GamePanel p = new GamePanel(activity, title, 0.55f, -1, false);
        TextView t = GameUi.body(activity, text);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, GameUi.dp(activity, 6), 0, GameUi.dp(activity, 12));
        p.content.addView(t);
        TextView ok = GameUi.button(activity, "OK", GameUi.Kind.GREEN, v -> p.close());
        LinearLayout r = GameUi.row(activity);
        r.setGravity(Gravity.CENTER);
        r.addView(ok);
        p.content.addView(r);
        p.show();
        return p;
    }

    /** Yes/no question popup. */
    public static void confirm(GameActivity activity, String title, String text, String yes, Runnable onYes) {
        GamePanel p = new GamePanel(activity, title, 0.6f, -1, false);
        TextView t = GameUi.body(activity, text);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, GameUi.dp(activity, 6), 0, GameUi.dp(activity, 12));
        p.content.addView(t);
        LinearLayout r = GameUi.row(activity);
        r.setGravity(Gravity.CENTER);
        r.addView(GameUi.button(activity, "Cancel", GameUi.Kind.DARK, v -> p.close()),
                GameUi.margins(GameUi.lp(-2, -2), 0, 0, GameUi.dp(activity, 12), 0));
        r.addView(GameUi.button(activity, yes, GameUi.Kind.GREEN, v -> { p.close(); onYes.run(); }));
        p.content.addView(r);
        p.show();
    }

    /** The stack of open panels, drawn above the game. */
    public static final class Host {
        private final FrameLayout layer;
        private final List<GamePanel> stack = new ArrayList<>();
        private Runnable onEmpty;

        Host(FrameLayout layer) { this.layer = layer; }

        void setOnEmpty(Runnable r) { onEmpty = r; }

        void push(GamePanel p) {
            stack.add(p);
            layer.addView(p.root(), GameUi.fill());
            layer.setVisibility(View.VISIBLE);
        }

        void remove(GamePanel p) {
            if (!stack.remove(p)) return;
            layer.removeView(p.root());
            if (stack.isEmpty()) {
                layer.setVisibility(View.GONE);
                if (onEmpty != null) onEmpty.run();
            }
        }

        public boolean isEmpty() { return stack.isEmpty(); }

        /** Back button: closes the top panel; false if none is open. */
        public boolean back() {
            if (stack.isEmpty()) return false;
            GameUi.close();
            stack.get(stack.size() - 1).close();
            return true;
        }

        public void closeAll() {
            while (!stack.isEmpty()) stack.get(stack.size() - 1).close();
        }

        static FrameLayout newLayer(Context c) {
            FrameLayout f = new FrameLayout(c);
            f.setVisibility(View.GONE);
            f.setBackgroundColor(Color.TRANSPARENT);
            return f;
        }
    }
}
