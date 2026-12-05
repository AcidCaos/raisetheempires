package app.flashbrowser;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/**
 * Host layer for Flash's own full-screen view (FlashPaintSurface), which feeds touches to Flash
 * through its own listener. Flash 16 only turns a touch into a click when the down and up arrive
 * before it runs a frame; a real finger holds for 50-150 ms, so taps were ignored. While
 * {@link #setTapFirst} is on, the down is held back until the gesture is known: a tap is
 * delivered as down+up together at lift, a drag releases the held down as soon as the finger
 * moves past the touch slop and then streams moves as usual (so dragging still works).
 */
public class TapFirstFrameLayout extends FrameLayout {
    private final int slop;
    private boolean tapFirst;
    private MotionEvent pendingDown;
    private boolean passing;

    public TapFirstFrameLayout(Context c, AttributeSet attrs) {
        super(c, attrs);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    void setTapFirst(boolean on) {
        tapFirst = on;
        clear();
        passing = false;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (!tapFirst || BrowserPrefs.touchMode(getContext()) == FlashNative.TOUCH_MODE_TOUCH) {
            return super.dispatchTouchEvent(e);
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                clear();
                pendingDown = MotionEvent.obtain(e);
                passing = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (passing) return super.dispatchTouchEvent(e);
                if (pendingDown != null && (Math.abs(e.getX() - pendingDown.getX()) > slop
                        || Math.abs(e.getY() - pendingDown.getY()) > slop)) {
                    passing = true;
                    super.dispatchTouchEvent(pendingDown);
                    clear();
                    return super.dispatchTouchEvent(e);
                }
                return true;
            case MotionEvent.ACTION_UP: {
                if (passing) {
                    passing = false;
                    return super.dispatchTouchEvent(e);
                }
                if (pendingDown == null) return true;
                // Tap: down at the lift position, immediately followed by the up.
                MotionEvent down = MotionEvent.obtain(e);
                down.setAction(MotionEvent.ACTION_DOWN);
                super.dispatchTouchEvent(down);
                down.recycle();
                clear();
                return super.dispatchTouchEvent(e);
            }
            case MotionEvent.ACTION_CANCEL:
                clear();
                if (passing) {
                    passing = false;
                    return super.dispatchTouchEvent(e);
                }
                return true;
            default:  // extra fingers: only while a drag is in progress
                return passing ? super.dispatchTouchEvent(e) : true;
        }
    }

    private void clear() {
        if (pendingDown != null) {
            pendingDown.recycle();
            pendingDown = null;
        }
    }
}
