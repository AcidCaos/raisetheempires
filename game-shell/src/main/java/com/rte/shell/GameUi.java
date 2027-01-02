package com.rte.shell;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * The look of every screen the app adds on top of the game: framed navy panels with a gold border and a title
 * ribbon, beveled colored buttons, tabs and cards, like Empires &amp; Allies' own popups, plus the game's button
 * and window sounds. All views are built in code (no XML layouts) so both apps share them unchanged.
 */
public final class GameUi {
    private GameUi() {}

    // Colors taken from the game's popups
    public static final int NAVY_TOP = 0xFF2C4F80, NAVY_BOTTOM = 0xFF132645, NAVY_DEEP = 0xFF0C1A30;
    public static final int GOLD = 0xFFD9A93E, GOLD_LIGHT = 0xFFF6D77A, GOLD_DARK = 0xFF7A5414;
    public static final int TEXT = 0xFFE9EFFC, TEXT_DIM = 0xFFA9B8D6, LABEL = 0xFFF3D27A, BROWN = 0xFF3B2205;
    public static final int CARD = 0xFF10223D, CARD_LINE = 0xFF3C5F8F;

    public enum Kind {
        GREEN(0xFF86D446, 0xFF3E8D19, 0xFF24560C),
        BLUE(0xFF5AA6EE, 0xFF2B62A8, 0xFF183B6A),
        ORANGE(0xFFF8BE45, 0xFFD4781A, 0xFF7C4106),
        RED(0xFFEA5A43, 0xFFA52714, 0xFF5E1206),
        DARK(0xFF3B5583, 0xFF1D3157, 0xFF0E1C36);
        final int top, bottom, edge;
        Kind(int top, int bottom, int edge) { this.top = top; this.bottom = bottom; this.edge = edge; }
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    // ------------------------------------------------------------------ sounds

    private static SoundPool sounds;
    private static int clickId, closeId, successId;

    static synchronized void initSounds(Context c) {
        if (sounds != null) return;
        sounds = new SoundPool.Builder().setMaxStreams(3).setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
        clickId = sounds.load(c, R.raw.ui_click, 1);
        closeId = sounds.load(c, R.raw.ui_close, 1);
        successId = sounds.load(c, R.raw.ui_success, 1);
    }

    public static void click() { play(clickId, 0.8f); }
    public static void close() { play(closeId, 0.8f); }
    public static void success() { play(successId, 0.7f); }

    private static void play(int id, float volume) {
        SoundPool s = sounds;
        if (s != null && id != 0) s.play(id, volume, volume, 1, 0, 1f);
    }

    // ------------------------------------------------------------------ drawables

    static GradientDrawable gradient(int top, int bottom, float radius, int strokePx, int stroke) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        g.setCornerRadius(radius);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        return g;
    }

    /** Panel frame: dark outer line, gold border, navy body. */
    public static Drawable panelBackground(Context c) {
        float r = dp(c, 16);
        GradientDrawable outer = gradient(0xFF05101F, 0xFF05101F, r + dp(c, 2), 0, 0);
        GradientDrawable gold = gradient(GOLD_LIGHT, GOLD_DARK, r + dp(c, 1), 0, 0);
        GradientDrawable body = gradient(NAVY_TOP, NAVY_BOTTOM, r - dp(c, 2), dp(c, 1), 0x40FFFFFF);
        LayerDrawable l = new LayerDrawable(new Drawable[]{outer, gold, body});
        l.setLayerInset(1, dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
        l.setLayerInset(2, dp(c, 5), dp(c, 5), dp(c, 5), dp(c, 5));
        return l;
    }

    static Drawable buttonFace(Context c, Kind k, boolean pressed) {
        float r = dp(c, 11);
        int top = pressed ? darker(k.top) : k.top, bottom = pressed ? darker(k.bottom) : k.bottom;
        GradientDrawable edge = gradient(k.edge, k.edge, r, 0, 0);
        GradientDrawable face = gradient(top, bottom, r - dp(c, 1), dp(c, 1), 0x55FFFFFF);
        GradientDrawable shine = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x50FFFFFF, 0x00FFFFFF});
        shine.setCornerRadius(r - dp(c, 2));
        LayerDrawable l = new LayerDrawable(new Drawable[]{edge, face, shine});
        l.setLayerInset(1, dp(c, 2), dp(c, 2), dp(c, 2), dp(c, pressed ? 2 : 4));
        l.setLayerInset(2, dp(c, 4), dp(c, 3), dp(c, 4), dp(c, 18));
        return l;
    }

    static int darker(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] *= 0.78f;
        return Color.HSVToColor(Color.alpha(color), hsv);
    }

    static Drawable buttonBackground(Context c, Kind k) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, buttonFace(c, k, true));
        s.addState(new int[]{-android.R.attr.state_enabled}, buttonFace(c, Kind.DARK, false));
        s.addState(new int[]{}, buttonFace(c, k, false));
        return s;
    }

    // ------------------------------------------------------------------ views

    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(dp(c, 1.5f), 0, dp(c, 1), 0xC0000000);
        return t;
    }

    public static TextView label(Context c, CharSequence s) { return text(c, s, 13, LABEL, true); }

    public static TextView body(Context c, CharSequence s) { return text(c, s, 14, TEXT, false); }

    /** A beveled game button; plays the game's click sound. */
    public static TextView button(Context c, CharSequence s, Kind k, View.OnClickListener onClick) {
        TextView b = text(c, s, 15, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(buttonBackground(c, k));
        b.setPadding(dp(c, 18), dp(c, 9), dp(c, 18), dp(c, 12));
        b.setMinHeight(dp(c, 46));
        b.setMinWidth(dp(c, 96));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(v -> {
            click();
            if (onClick != null) onClick.onClick(v);
        });
        return b;
    }

    /** Card: a darker inset box inside a panel. */
    public static LinearLayout card(Context c, boolean vertical) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setBackground(gradient(CARD, NAVY_DEEP, dp(c, 10), dp(c, 1), CARD_LINE));
        l.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        return l;
    }

    public static EditText input(Context c, CharSequence hint, boolean number) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(TEXT_DIM);
        e.setTextColor(TEXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setSingleLine(true);
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setBackground(gradient(0xFF07111F, 0xFF0B1A2E, dp(c, 8), dp(c, 1), GOLD_DARK));
        e.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        return e;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    public static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.setMargins(l, t, r, b);
        return p;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Round red close button with a white X. */
    public static TextView closeButton(Context c, View.OnClickListener onClick) {
        TextView x = text(c, "\u2715", 18, Color.WHITE, true);
        x.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFEF6A50, 0xFFA52714});
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(dp(c, 2), GOLD_LIGHT);
        x.setBackground(g);
        x.setClickable(true);
        x.setOnClickListener(v -> { close(); onClick.onClick(v); });
        return x;
    }

    /** Title ribbon at the top of a panel. */
    public static TextView ribbon(Context c, CharSequence title) {
        TextView t = text(c, title, 19, BROWN, true);
        t.setShadowLayer(dp(c, 1), 0, dp(c, 1), 0x80FFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 34), dp(c, 5), dp(c, 34), dp(c, 7));
        LayerDrawable l = new LayerDrawable(new Drawable[]{gradient(GOLD_DARK, GOLD_DARK, dp(c, 10), 0, 0),
                gradient(0xFFFFE9A6, 0xFFD59A2C, dp(c, 9), 0, 0)});
        l.setLayerInset(1, dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 3));
        t.setBackground(l);
        return t;
    }

    /** Tab buttons: the selected one is orange. */
    public static LinearLayout tabs(Context c, String[] names, int selected, TabListener listener) {
        LinearLayout bar = row(c);
        TextView[] views = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView b = button(c, names[i], i == selected ? Kind.ORANGE : Kind.DARK, null);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            b.setMinWidth(0);
            b.setMinHeight(dp(c, 38));
            b.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 9));
            b.setOnClickListener(v -> {
                click();
                for (int j = 0; j < views.length; j++) views[j].setBackground(buttonBackground(c, j == idx ? Kind.ORANGE : Kind.DARK));
                listener.onTab(idx);
            });
            views[i] = b;
            bar.addView(b, margins(lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1), dp(c, 2), 0, dp(c, 2), 0));
        }
        return bar;
    }

    public interface TabListener { void onTab(int index); }

    /** Pop-in like the game's dialogs. */
    public static void popIn(View v) {
        v.setScaleX(0.82f);
        v.setScaleY(0.82f);
        v.setAlpha(0f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setInterpolator(new OvershootInterpolator(1.6f)).start();
    }

    // ------------------------------------------------------------------ game images (packed in the APK)

    private static final Map<String, Bitmap> imageCache = new HashMap<>();

    /** An image of the game's web templates (templates/img/...), read from the APK; null if missing. */
    public static synchronized Bitmap gameImage(Context c, String path) {
        if (imageCache.containsKey(path)) return imageCache.get(path);
        Bitmap b = null;
        AssetManager am = c.getAssets();
        try (InputStream in = am.open("game/" + path)) {
            b = BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
        }
        imageCache.put(path, b);
        return b;
    }

    public static ImageView icon(Context c, String path, int sizeDp) {
        ImageView v = new ImageView(c);
        Bitmap b = gameImage(c, path);
        if (b != null) v.setImageBitmap(b);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** A FrameLayout that fills its parent. */
    public static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
