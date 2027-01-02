package app.flashbrowser;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.os.Build;
import android.util.Log;
import android.view.Surface;
import android.view.View;
import android.webkit.CookieManager;

/**
 * JNI surface of libflashhost.so. "native*" methods go Java -> C++; the static methods below
 * them are called by C++ (mostly from the plugin thread) and must keep their signatures in sync
 * with jni_bridge.cpp.
 */
public final class FlashNative {
    static final String TAG = "FlashHost";

    // ANP constants (android_npapi.h)
    static final int TOUCH_DOWN = 0, TOUCH_UP = 1, TOUCH_MOVE = 2, TOUCH_CANCEL = 3;
    /** Desktop mouse: taps become mouse clicks, drags stay drags (default). */
    static final int TOUCH_MODE_DESKTOP = 0;
    /** Mouse clicks only (Firefox for Android): no dragging. */
    static final int TOUCH_MODE_MOUSE = 1;
    /** Raw Flash touch events (Flash's own mobile handling). */
    static final int TOUCH_MODE_TOUCH = 2;
    static final int KEY_DOWN = 0, KEY_UP = 1;
    static final int MOD_ALT = 1, MOD_SHIFT = 2;
    static final int LIFECYCLE_PAUSE = 0, LIFECYCLE_RESUME = 1, LIFECYCLE_GAIN_FOCUS = 2,
            LIFECYCLE_LOSE_FOCUS = 3, LIFECYCLE_FREE_MEMORY = 4, LIFECYCLE_ON_SCREEN = 8,
            LIFECYCLE_OFF_SCREEN = 9;
    // NPReason
    static final int NPRES_DONE = 0, NPRES_NETWORK_ERR = 1, NPRES_USER_BREAK = 2;

    static {
        System.loadLibrary("flashhost");
    }

    private FlashNative() {}

    // ------------------------------------------------------------------ Java -> native ----
    static native void nativeAttachPluginThread();
    /** @return null on success, otherwise an error message. Must run on the plugin thread. */
    static native String nativeLoadPlugin(String libPath, String dataDir, String userAgent);
    static native void nativeCreateInstance(int id, String[] names, String[] values, String src,
                                            String pageUrl, int elementJsId, Surface surface,
                                            int width, int height);
    static native void nativeSurfaceChanged(int id, Surface surface, int width, int height);
    static native void nativeDestroyInstance(int id);
    /** @param mode TOUCH_MODE_* (how touches are turned into Flash input). */
    static native void nativeTouch(int id, int action, int x, int y, int mode);
    static native void nativeKey(int id, int action, int keyCode, int unichar, int modifiers,
                                 int repeat);
    static native void nativeLifecycle(int id, int action);
    static native void nativeExitFullScreen(int id);
    static native void nativeStreamStart(long token, String url, String mime, long length,
                                         long lastModified, String headers);
    static native long nativeStreamData(long token, byte[] data, int length);
    static native long nativePendingBytes();
    static native void nativeStreamEnd(long token, int reason);
    static native boolean nativeHasMethod(int id, String name);
    static native JsValue nativeInvoke(int id, String name, JsValue[] args);

    // ------------------------------------------------------------------ native -> Java ----
    static Class<?> loadPluginClass(String className) {
        try {
            return FlashRuntime.get().pluginClassLoader().loadClass(className);
        } catch (Throwable t) {
            Log.w(TAG, "loadPluginClass(" + className + ") failed", t);
            return null;
        }
    }

    static Context getContext() {
        return FlashRuntime.get().flashContext();
    }

    static void startRequest(int instanceId, long token, String url, String method,
                             String headers, byte[] body) {
        FlashRuntime.get().network().start(instanceId, token, url, method, headers, body);
    }

    static void cancelRequest(long token) {
        FlashRuntime.get().network().cancel(token);
    }

    static void navigate(int instanceId, String url, String target) {
        FlashRuntime.get().onUi(host -> host.navigateFromPlugin(instanceId, url, target));
    }

    static JsValue jsEval(int instanceId, String expr) {
        return FlashRuntime.get().evaluateJs(instanceId, expr);
    }

    static void jsRelease(int instanceId, int objId) {
        FlashRuntime.get().onUi(host -> host.evaluateAsync(instanceId, "__fb.unref(" + objId + ")"));
    }

    static void showKeyboard(int instanceId, boolean show) {
        FlashRuntime.get().onUi(host -> host.showKeyboard(instanceId, show));
    }

    static void setKeepScreenOn(boolean on) {
        FlashRuntime.get().onUi(host -> host.setKeepScreenOn(on));
    }

    static void setContentInverted(int instanceId, boolean inverted) {
        FlashRuntime.get().onUi(host -> host.setContentInverted(instanceId, inverted));
    }

    static void enterFullScreen(int instanceId, Object view) {
        FlashRuntime.get().onUi(host ->
                host.enterFullScreen(instanceId, view instanceof View ? (View) view : null));
    }

    static void exitFullScreen(int instanceId) {
        FlashRuntime.get().onUi(host -> host.exitFullScreen(instanceId));
    }

    static void setFullScreenOrientation(int instanceId, int orientation) {
        FlashRuntime.get().onUi(host -> host.setFullScreenOrientation(instanceId, orientation));
    }

    static String getCookie(String url) {
        String c = CookieManager.getInstance().getCookie(url);
        return c == null ? "" : c;
    }

    static void setCookie(String url, String value) {
        CookieManager.getInstance().setCookie(url, value);
    }

    /** ANPVideoInterfaceV1.acquireNativeWindow: a SurfaceTexture-backed video window. */
    static Surface createVideoSurface(int instanceId, long key) {
        SurfaceTexture st;
        if (Build.VERSION.SDK_INT >= 26) {
            st = new SurfaceTexture(false);
        } else {
            st = new SurfaceTexture(0);
            try {
                st.detachFromGLContext();
            } catch (RuntimeException ignored) {
            }
        }
        Surface s = new Surface(st);
        FlashRuntime.get().onUi(host -> host.addVideoSurface(instanceId, key, st, s));
        return s;
    }

    static void setVideoRect(int instanceId, long key, float l, float t, float r, float b) {
        FlashRuntime.get().onUi(host -> host.setVideoRect(instanceId, key, l, t, r, b));
    }

    static void releaseVideoSurface(int instanceId, long key) {
        FlashRuntime.get().onUi(host -> host.releaseVideoSurface(key));
    }

    static void pluginStatus(String message) {
        Log.i(TAG, "plugin status: " + message);
    }
}
