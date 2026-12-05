package app.flashbrowser;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;

import java.io.File;
import java.util.HashMap;

/**
 * Device-text rendering for Flash's ANP canvas/paint interfaces (anp_graphics.cpp). Flash draws
 * text in editable / device-font TextFields ("Name your Empire") through ANP drawText and lays it
 * out with ANP measureText/getTextWidths, so both must use the same real font engine.
 * Called only from the plugin thread.
 */
@SuppressWarnings("unused")  // called from native code
final class AnpText {
    private AnpText() {}

    private static final HashMap<String, Typeface> FACES = new HashMap<>();
    private static final Paint PAINT = new Paint();
    private static final Canvas CANVAS = new Canvas();
    private static final Rect RECT = new Rect();
    private static final Paint.FontMetrics FM = new Paint.FontMetrics();

    // ANP paint flags / styles / aligns (android_npapi.h)
    private static final int FLAG_ANTI_ALIAS = 1, FLAG_UNDERLINE = 1 << 3, FLAG_STRIKE = 1 << 4,
            FLAG_FAKE_BOLD = 1 << 5;
    private static final int TF_BOLD = 1, TF_ITALIC = 2;

    private static Typeface face(String path, int style) {
        String key = path + '#' + style;
        Typeface t = FACES.get(key);
        if (t != null) return t;
        try {
            if (path != null && !path.isEmpty() && new File(path).canRead()) {
                t = Typeface.createFromFile(path);
            }
        } catch (RuntimeException ignored) {
        }
        int s = ((style & TF_BOLD) != 0 ? Typeface.BOLD : 0) | ((style & TF_ITALIC) != 0 ? Typeface.ITALIC : 0);
        t = t == null ? Typeface.defaultFromStyle(s) : Typeface.create(t, s);
        FACES.put(key, t);
        return t;
    }

    private static Paint paint(String path, int tfStyle, float size, float scaleX, float skewX,
                               int flags, int color, int style, float strokeWidth, int align) {
        Paint p = PAINT;
        p.reset();
        p.setAntiAlias((flags & FLAG_ANTI_ALIAS) != 0);
        p.setSubpixelText(true);
        p.setTypeface(face(path, tfStyle));
        p.setTextSize(size);
        p.setTextScaleX(scaleX == 0 ? 1 : scaleX);
        p.setTextSkewX(skewX);
        p.setFakeBoldText((flags & FLAG_FAKE_BOLD) != 0);
        p.setUnderlineText((flags & FLAG_UNDERLINE) != 0);
        p.setStrikeThruText((flags & FLAG_STRIKE) != 0);
        p.setColor(color);
        p.setStyle(style == 1 ? Paint.Style.STROKE : style == 2 ? Paint.Style.FILL_AND_STROKE : Paint.Style.FILL);
        p.setStrokeWidth(strokeWidth);
        p.setTextAlign(align == 1 ? Paint.Align.CENTER : align == 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
        return p;
    }

    /** Returns the advance width; bounds (left, top, right, bottom) go to out[0..3]. */
    static float measure(String s, String path, int tfStyle, float size, float scaleX, float skewX,
                         int flags, float[] out) {
        Paint p = paint(path, tfStyle, size, scaleX, skewX, flags, 0xFF000000, 0, 0, 0);
        float w = p.measureText(s);
        if (out != null && out.length >= 4) {
            p.getTextBounds(s, 0, s.length(), RECT);
            out[0] = RECT.left;
            out[1] = RECT.top;
            out[2] = RECT.right;
            out[3] = RECT.bottom;
        }
        return w;
    }

    /** Per-UTF-16-unit advance widths; returns how many were written. */
    static int widths(String s, String path, int tfStyle, float size, float scaleX, float skewX,
                      int flags, float[] out) {
        Paint p = paint(path, tfStyle, size, scaleX, skewX, flags, 0xFF000000, 0, 0, 0);
        return p.getTextWidths(s, out);
    }

    /** out = top, ascent, descent, bottom, leading; returns the recommended line spacing. */
    static float metrics(String path, int tfStyle, float size, float scaleX, int flags, float[] out) {
        Paint p = paint(path, tfStyle, size, scaleX, 0, flags, 0xFF000000, 0, 0, 0);
        float spacing = p.getFontMetrics(FM);
        out[0] = FM.top;
        out[1] = FM.ascent;
        out[2] = FM.descent;
        out[3] = FM.bottom;
        out[4] = FM.leading;
        return spacing;
    }

    static Bitmap bitmap(int w, int h, boolean rgb565) {
        return Bitmap.createBitmap(w, h, rgb565 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
    }

    static void drawText(Bitmap bm, String s, float x, float y, String path, int tfStyle, float size,
                         float scaleX, float skewX, int flags, int color, int style, float strokeWidth,
                         int align) {
        CANVAS.setBitmap(bm);
        CANVAS.drawText(s, x, y,
                paint(path, tfStyle, size, scaleX, skewX, flags, color, style, strokeWidth, align));
        CANVAS.setBitmap(null);
    }

    /** One position (x, y pairs, already offset) per UTF-16 unit of s. */
    static void drawPosText(Bitmap bm, String s, float[] pos, String path, int tfStyle, float size,
                            float scaleX, float skewX, int flags, int color, int style,
                            float strokeWidth) {
        Paint p = paint(path, tfStyle, size, scaleX, skewX, flags, color, style, strokeWidth, 0);
        CANVAS.setBitmap(bm);
        for (int i = 0; i < s.length() && 2 * i + 1 < pos.length; ) {
            int n = Character.charCount(s.codePointAt(i));
            CANVAS.drawText(s, i, i + n, pos[2 * i], pos[2 * i + 1], p);
            i += n;
        }
        CANVAS.setBitmap(null);
    }

    static void drawLine(Bitmap bm, float x0, float y0, float x1, float y1, int flags, int color,
                         float strokeWidth, int cap) {
        Paint p = paint(null, 0, 12, 1, 0, flags, color, 1, strokeWidth, 0);
        p.setStrokeCap(cap == 1 ? Paint.Cap.ROUND : cap == 2 ? Paint.Cap.SQUARE : Paint.Cap.BUTT);
        CANVAS.setBitmap(bm);
        CANVAS.drawLine(x0, y0, x1, y1, p);
        CANVAS.setBitmap(null);
    }
}
