package com.rte.shell;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

/**
 * The loading screen: one of the game's "message of the day" pictures, the title, a gold progress bar and what is
 * happening (unpacking, starting the server, loading the empire). It stays up until the game page reports that
 * the game has loaded, so there is no web-page loading screen in between.
 */
public final class SplashView extends FrameLayout {
    private static final String[] TIPS = {
            "Tip: tap a unit twice in battle to attack with it.",
            "Tip: pinch to zoom the island, drag to look around.",
            "Tip: the menu button opens the save editor, multiplayer and settings.",
            "Tip: allies' power-ups can turn a battle around.",
            "Tip: higher tier units hit lower tiers much harder.",
            "Tip: you can pause a battle and continue it later, even after closing the app.",
    };

    private final View fill;
    private final View shine;
    private final FrameLayout track;
    private final TextView status;
    private ValueAnimator indeterminate;
    private int percent = -1;

    public SplashView(Context c, String subtitle) {
        super(c);
        setBackgroundColor(Color.BLACK);
        setClickable(true);

        ImageView bg = new ImageView(c);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap motd = randomMotd(c);
        if (motd != null) bg.setImageBitmap(motd);
        addView(bg, GameUi.fill());

        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x30000000, 0x10000000, 0xC0000000, 0xF0050B16}));
        addView(shade, GameUi.fill());

        LinearLayout col = GameUi.column(c);
        col.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        col.setPadding(GameUi.dp(c, 24), 0, GameUi.dp(c, 24), GameUi.dp(c, 22));
        addView(col, GameUi.fill());

        TextView title = GameUi.text(c, "EMPIRES & ALLIES", 34, GameUi.GOLD_LIGHT, true);
        title.setShadowLayer(GameUi.dp(c, 4), 0, GameUi.dp(c, 2), 0xFF000000);
        title.setLetterSpacing(0.06f);
        col.addView(title);
        TextView sub = GameUi.text(c, subtitle, 14, GameUi.TEXT, true);
        col.addView(sub, GameUi.margins(GameUi.lp(-2, -2), 0, 0, 0, GameUi.dp(c, 14)));

        track = new FrameLayout(c);
        GradientDrawable trackBg = GameUi.gradient(0xFF2A1A0A, 0xFF4A3216, GameUi.dp(c, 9), GameUi.dp(c, 2), GameUi.GOLD);
        track.setBackground(trackBg);
        int pad = GameUi.dp(c, 3);
        track.setPadding(pad, pad, pad, pad);
        fill = new View(c);
        fill.setBackground(GameUi.gradient(0xFFFFE58A, 0xFFE0A21E, GameUi.dp(c, 6), 0, 0));
        track.addView(fill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        shine = new View(c);
        shine.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x00FFFFFF, 0x90FFF3C0, 0x00FFFFFF}));
        track.addView(shine, new FrameLayout.LayoutParams(GameUi.dp(c, 70), ViewGroup.LayoutParams.MATCH_PARENT));
        track.setClipChildren(true);
        col.addView(track, new LinearLayout.LayoutParams(GameUi.dp(c, 420), GameUi.dp(c, 22)));

        status = GameUi.text(c, "Loading\u2026", 14, Color.WHITE, true);
        status.setGravity(Gravity.CENTER);
        col.addView(status, GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 8), 0, 0));
        TextView tip = GameUi.text(c, TIPS[new Random().nextInt(TIPS.length)], 12, GameUi.TEXT_DIM, false);
        tip.setGravity(Gravity.CENTER);
        col.addView(tip, GameUi.margins(GameUi.lp(-2, -2), 0, GameUi.dp(c, 4), 0, 0));

        setProgress(-1);
    }

    private static Bitmap randomMotd(Context c) {
        try {
            String[] names = c.getAssets().list("game/templates/img/motds");
            if (names == null || names.length == 0) return null;
            for (int tries = 0; tries < 5; tries++) {
                String n = names[new Random().nextInt(names.length)];
                if (!n.endsWith(".png") && !n.endsWith(".jpg")) continue;
                Bitmap b = GameUi.gameImage(c, "templates/img/motds/" + n);
                if (b != null) return b;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public void setStatus(String text) { status.setText(text); }

    /** 0..100, or -1 for "busy" (a light sweeps over the bar). */
    public void setProgress(int pct) {
        if (pct == percent) return;
        percent = pct;
        int inner = track.getWidth() - track.getPaddingLeft() - track.getPaddingRight();
        if (pct < 0) {
            fill.setVisibility(GONE);
            shine.setVisibility(VISIBLE);
            if (indeterminate == null) {
                indeterminate = ValueAnimator.ofFloat(-0.3f, 1.1f);
                indeterminate.setDuration(1400);
                indeterminate.setRepeatCount(ValueAnimator.INFINITE);
                indeterminate.setInterpolator(new LinearInterpolator());
                indeterminate.addUpdateListener(a -> {
                    int w = track.getWidth();
                    shine.setTranslationX((float) a.getAnimatedValue() * w);
                });
            }
            if (!indeterminate.isRunning()) indeterminate.start();
        } else {
            if (indeterminate != null) indeterminate.cancel();
            shine.setVisibility(GONE);
            fill.setVisibility(VISIBLE);
            if (inner <= 0) {
                post(() -> { int p = percent; percent = -2; setProgress(p); });
                return;
            }
            ViewGroup.LayoutParams lp = fill.getLayoutParams();
            lp.width = Math.max(GameUi.dp(getContext(), 8), inner * Math.min(100, pct) / 100);
            fill.setLayoutParams(lp);
        }
    }

    /** Fades out and removes itself. */
    public void dismiss() {
        if (indeterminate != null) indeterminate.cancel();
        animate().alpha(0f).setDuration(350).withEndAction(() -> {
            ViewGroup parent = (ViewGroup) getParent();
            if (parent != null) parent.removeView(this);
        }).start();
    }
}
