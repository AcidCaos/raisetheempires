package app.flashbrowser;

import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * window.FlashBridge, used by assets/flash_embed.js. Methods run on WebView's "JavaBridge"
 * thread, never on the UI thread, so blocking here (waiting for the plugin thread) is allowed.
 */
final class JsBridge {
    private static final AtomicInteger sNextId = new AtomicInteger(1);
    private final BrowserActivity activity;
    /** The tab whose WebView this bridge belongs to (each tab has its own bridge). */
    private final Tab tab;

    JsBridge(BrowserActivity activity, Tab tab) {
        this.activity = activity;
        this.tab = tab;
    }

    /** A placeholder for an SWF was created. Returns the instance id. */
    @JavascriptInterface
    public int register(String json) {
        try {
            // Settings > Flash Player > Run Flash content: off -> leave the placeholder empty.
            if (!BrowserPrefs.bool(activity, "flash_enabled", true)) return 0;
            JSONObject o = new JSONObject(json);
            JSONArray n = o.getJSONArray("names");
            JSONArray v = o.getJSONArray("values");
            String[] names = new String[n.length()];
            String[] values = new String[n.length()];
            for (int i = 0; i < names.length; i++) {
                names[i] = n.getString(i);
                values[i] = v.optString(i, "");
            }
            int id = sNextId.getAndIncrement();
            String src = o.optString("src", "");
            String base = o.optString("base", "");
            int jsId = o.optInt("jsId", -1);
            FlashRuntime.get().setPageUrl(id, base);
            activity.runOnUiThread(() -> activity.createEmbed(tab, id, names, values, src, base, jsId));
            return id;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Placeholder position/size in physical pixels relative to the WebView's top-left corner,
     * plus its layout size in CSS pixels (the size Flash renders at).
     */
    @JavascriptInterface
    public void rect(int id, float x, float y, float w, float h, float cssW, float cssH) {
        activity.runOnUiThread(() -> activity.updateEmbedRect(id, x, y, w, h, cssW, cssH));
    }

    @JavascriptInterface
    public void remove(int id) {
        activity.runOnUiThread(() -> activity.removeEmbed(id));
    }

    @JavascriptInterface
    public boolean hasMethod(int id, String name) {
        if (!FlashRuntime.get().isLoaded()) return false;
        AtomicInteger blocked = FlashRuntime.get().jsThreadBlocked;
        blocked.incrementAndGet();
        try {
            boolean r = FlashNative.nativeHasMethod(id, name);
            if (BuildConfig.DEBUG) android.util.Log.d(FlashNative.TAG, "JS hasMethod(" + name + ") => " + r);
            return r;
        } finally {
            blocked.decrementAndGet();
        }
    }

    /** JS -> Flash (ExternalInterface.addCallback functions). Returns a {t,v} JSON string. */
    @JavascriptInterface
    public String invoke(int id, String name, String argsJson) {
        JsValue result;
        try {
            JSONArray a = new JSONArray(argsJson);
            JsValue[] args = new JsValue[a.length()];
            for (int i = 0; i < args.length; i++) args[i] = JsValue.fromJson(a.getJSONObject(i));
            AtomicInteger blocked = FlashRuntime.get().jsThreadBlocked;
            blocked.incrementAndGet();
            try {
                result = FlashNative.nativeInvoke(id, name, args);
            } finally {
                blocked.decrementAndGet();
            }
        } catch (Exception e) {
            result = JsValue.error(String.valueOf(e));
        }
        String json = (result != null ? result : new JsValue()).toJson().toString();
        if (BuildConfig.DEBUG) android.util.Log.d(FlashNative.TAG, "JS->Flash " + name + argsJson + " => " + json);
        return json;
    }
}
