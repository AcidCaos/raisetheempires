package app.flashbrowser;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.HapticFeedbackConstants;
import android.view.TextureView;
import android.view.ViewConfiguration;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

/**
 * One Flash instance. Flash 11.1+ for Android uses the OpenGL drawing model: it creates its
 * own EGL surface on the ANativeWindow we pass it, so this view only provides the window and
 * forwards input. The SurfaceTexture is kept alive across detach/attach because Flash keeps
 * using the window it acquired.
 */
@SuppressLint("ViewConstructor")
final class FlashView extends TextureView implements TextureView.SurfaceTextureListener {
    final int instanceId;
    private final String[] names;
    private final String[] values;
    private final String src;
    private final String pageUrl;
    private final int elementJsId;

    private SurfaceTexture texture;
    private Surface surface;
    private boolean created;
    private boolean destroyed;
    private boolean inverted;
    private boolean keyboardWanted;
    /** Size Flash renders at (the embed's CSS layout size); 0 = the view's own size. */
    private int contentW, contentH;

    FlashView(Context context, int instanceId, String[] names, String[] values, String src,
              String pageUrl, int elementJsId) {
        super(context);
        this.instanceId = instanceId;
        this.names = names;
        this.values = values;
        this.src = src;
        this.pageUrl = pageUrl;
        this.elementJsId = elementJsId;
        setOpaque(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setSurfaceTextureListener(this);
    }

    // ------------------------------------------------------------------ surface ---------
    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        if (destroyed) return;
        texture = st;
        surface = new Surface(st);
        maybeCreate(width, height);
    }

    private int contentWidth() { return contentW > 0 ? contentW : getWidth(); }
    private int contentHeight() { return contentH > 0 ? contentH : getHeight(); }

    /**
     * Flash renders at the embed's CSS size, like desktop Flash at 100% zoom; the TextureView
     * stretches those frames to the on-screen rect (the page is usually zoomed out on phones).
     */
    void setContentSize(int w, int h) {
        if (BuildConfig.DEBUG && FlashRuntime.debugFlag("FLASHHOST_VIEWSIZE")) {
            w = getWidth();  // debug: render at the on-screen size
            h = getHeight();
        }
        if (w == contentW && h == contentH) return;
        contentW = w;
        contentH = h;
        if (created && !destroyed && surface != null) {
            FlashNative.nativeSurfaceChanged(instanceId, surface, w, h);
        } else {
            maybeCreate(getWidth(), getHeight());
        }
    }

    /** Create the plugin instance once the placeholder's real size is known. */
    private void maybeCreate(int width, int height) {
        // Wait for the first rect from the page too: it carries the CSS size Flash renders at.
        if (created || destroyed || surface == null || width <= 1 || height <= 1 || contentW <= 1
                || contentH <= 1) {
            return;
        }
        FlashRuntime.get().ensureLoaded(error -> {
            if (destroyed || error != null || created) return;
            created = true;
            if (BuildConfig.DEBUG) {
                // Diagnostic: paint the window red before Flash takes over.
                try {
                    android.graphics.Canvas c = surface.lockCanvas(null);
                    c.drawColor(android.graphics.Color.RED);
                    surface.unlockCanvasAndPost(c);
                } catch (Exception e) {
                    android.util.Log.w(FlashNative.TAG, "test fill failed", e);
                }
            }
            if (new java.io.File("/data/local/tmp/fb_nocreate").exists()) return;
            FlashNative.nativeCreateInstance(instanceId, names, values, src, pageUrl,
                    elementJsId, surface, contentWidth(), contentHeight());
            applyInversion();
        });
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        if (created && !destroyed) {
            FlashNative.nativeSurfaceChanged(instanceId, surface, contentWidth(), contentHeight());
        } else {
            maybeCreate(width, height);
        }
        applyInversion();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        // Keep it: Flash still owns an EGL surface on this window. Released in destroy().
        return destroyed;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (texture != null && !destroyed && getSurfaceTexture() != texture) {
            setSurfaceTexture(texture);
        }
    }

    void destroy() {
        if (destroyed) return;
        destroyed = true;
        if (created) FlashNative.nativeDestroyInstance(instanceId);
        FlashRuntime.get().forgetInstance(instanceId);
        final SurfaceTexture st = texture;
        final Surface s = surface;
        // Give the plugin thread time to run NPP_Destroy before the window goes away.
        postDelayed(() -> {
            if (s != null) s.release();
            if (st != null) st.release();
        }, 1500);
    }

    void setContentInverted(boolean inv) {
        inverted = inv;
        applyInversion();
    }

    /**
     * Flash asks for inverted content because the WebView/Firefox compositors sampled its surface
     * as a GL texture without the SurfaceTexture transform. TextureView already applies that
     * transform, so the frames are upright as-is: flipping again turns them upside down.
     */
    private void applyInversion() {
        setTransform(new Matrix());
    }

    // ------------------------------------------------------------------ input -----------
    private int touchMode = FlashNative.TOUCH_MODE_DESKTOP;
    /**
     * Flash 16 never asks for the soft keyboard (no ANP showKeyboard call when a TextField gets
     * focus), so a long press opens it: the press still reaches Flash as a click (focusing the
     * text field) and the keyboard comes up when the finger lifts.
     */
    private boolean longPressed;
    private float downX, downY;
    private final Runnable longPress = () -> {
        longPressed = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    };

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!created) return true;
        int action;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!hasFocus()) requestFocus();
                touchMode = BrowserPrefs.touchMode(getContext());  // fixed for the whole gesture
                action = FlashNative.TOUCH_DOWN;
                longPressed = false;
                downX = e.getX();
                downY = e.getY();
                removeCallbacks(longPress);
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE: {
                action = FlashNative.TOUCH_MOVE;
                int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop) {
                    removeCallbacks(longPress);
                }
                break;
            }
            case MotionEvent.ACTION_UP:
                action = FlashNative.TOUCH_UP;
                removeCallbacks(longPress);
                // After Flash has handled the click (it runs on the plugin thread).
                if (longPressed) postDelayed(() -> showKeyboard(true), 150);
                break;
            case MotionEvent.ACTION_CANCEL:
                action = FlashNative.TOUCH_CANCEL;
                removeCallbacks(longPress);
                break;
            default: return true;  // multi-touch: Flash for Android only tracks one pointer
        }
        // View pixels -> Flash content pixels (content is scaled to fit the view).
        float sx = getWidth() > 0 ? (float) contentWidth() / getWidth() : 1f;
        float sy = getHeight() > 0 ? (float) contentHeight() / getHeight() : 1f;
        FlashNative.nativeTouch(instanceId, action, Math.round(e.getX() * sx),
                Math.round(e.getY() * sy), touchMode);
        // Stop the WebView/ScrollView parents from stealing the gesture (dragging in games).
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(gainFocus, direction, previous);
        // Keyboard focus only; Flash keeps playing without it (Firefox sent these on DOM focus).
        if (created && gainFocus) {
            FlashNative.nativeLifecycle(instanceId, FlashNative.LIFECYCLE_GAIN_FOCUS);
        }
    }

    private boolean sendKey(int action, KeyEvent e) {
        if (!created || e.getKeyCode() == KeyEvent.KEYCODE_BACK) return false;
        int mods = (e.isAltPressed() ? FlashNative.MOD_ALT : 0)
                | (e.isShiftPressed() ? FlashNative.MOD_SHIFT : 0);
        FlashNative.nativeKey(instanceId, action, e.getKeyCode(), e.getUnicodeChar(), mods,
                e.getRepeatCount());
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        return sendKey(FlashNative.KEY_DOWN, e) || super.onKeyDown(keyCode, e);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent e) {
        return sendKey(FlashNative.KEY_UP, e) || super.onKeyUp(keyCode, e);
    }

    void showKeyboard(boolean show) {
        keyboardWanted = show;
        InputMethodManager imm =
                (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        if (show) {
            requestFocus();
            imm.restartInput(this);
            imm.showSoftInput(this, 0);
        } else {
            imm.hideSoftInputFromWindow(getWindowToken(), 0);
        }
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return keyboardWanted;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo out) {
        out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN;
        return new BaseInputConnection(this, false) {
            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                // Soft keyboards send text, Flash wants key events with a unicode char.
                for (int i = 0; i < text.length(); ) {
                    int cp = Character.codePointAt(text, i);
                    FlashNative.nativeKey(instanceId, FlashNative.KEY_DOWN, 0, cp, 0, 0);
                    FlashNative.nativeKey(instanceId, FlashNative.KEY_UP, 0, cp, 0, 0);
                    i += Character.charCount(cp);
                }
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int before, int after) {
                for (int i = 0; i < Math.max(1, before); i++) {
                    FlashNative.nativeKey(instanceId, FlashNative.KEY_DOWN, KeyEvent.KEYCODE_DEL, 8, 0, 0);
                    FlashNative.nativeKey(instanceId, FlashNative.KEY_UP, KeyEvent.KEYCODE_DEL, 8, 0, 0);
                }
                return true;
            }
        };
    }
}
