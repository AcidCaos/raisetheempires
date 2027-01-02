package app.flashbrowser;

import android.app.Activity;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import android.view.View;
import android.webkit.WebView;

/**
 * What the Flash runtime needs from the screen that shows Flash content: in FlashBrowser this was the browser
 * activity; in Empires &amp; Allies Flash it is the game activity. All methods run on the UI thread.
 */
public interface FlashHost {
    Activity activity();

    /** An &lt;embed&gt; for an SWF appeared in the page (flash_embed.js, via JsBridge). */
    void createEmbed(int id, String[] names, String[] values, String src, String pageUrl, int jsId);

    void updateEmbedRect(int id, float x, float y, float w, float h, float cssW, float cssH);

    void removeEmbed(int id);

    /** The WebView of the page that holds Flash instance id (for Flash -&gt; JS calls). */
    WebView webViewForInstance(int instanceId);

    void evaluateAsync(int instanceId, String js);

    void navigateFromPlugin(int instanceId, String url, String target);

    void showKeyboard(int id, boolean show);

    void setKeepScreenOn(boolean on);

    void setContentInverted(int id, boolean inverted);

    void enterFullScreen(int id, View pluginView);

    void exitFullScreen(int id);

    void setFullScreenOrientation(int id, int anpOrientation);

    void addVideoSurface(int instanceId, long key, SurfaceTexture st, Surface s);

    void setVideoRect(int instanceId, long key, float l, float t, float r, float b);

    void releaseVideoSurface(long key);
}
