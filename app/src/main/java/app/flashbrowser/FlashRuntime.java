package app.flashbrowser;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Process-wide Flash state: the installed Flash Player package, the plugin thread and the
 * currently attached browser activity.
 */
public final class FlashRuntime {
    static final String TAG = FlashNative.TAG;
    static final String PLUGIN_PACKAGE = "com.adobe.flashplayer";
    private static final int JS_TIMEOUT_MS = 5000;
    private static final int JS_TIMEOUT_SLOW_MS = 1000;
    /** Until this uptime, the page is treated as unresponsive (short JS waits). */
    private volatile long jsSlowUntil;

    private static FlashRuntime sInstance;

    interface LoadCallback {
        void onResult(String errorOrNull);
    }

    private final Context appContext;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread pluginThread;
    private final Handler pluginHandler;
    private final NetworkLoader network;
    private final Map<Integer, String> pageUrls = new ConcurrentHashMap<>();
    /** >0 while the WebView's JS thread is blocked inside a FlashBridge call. */
    final AtomicInteger jsThreadBlocked = new AtomicInteger();

    private volatile FlashHost host;
    private volatile ClassLoader pluginClassLoader;
    private volatile boolean loaded;
    private volatile String loadError;
    private boolean loading;
    private final List<LoadCallback> waiting = new ArrayList<>();

    public static synchronized FlashRuntime init(Context context) {
        if (sInstance == null) sInstance = new FlashRuntime(context.getApplicationContext());
        return sInstance;
    }

    public static FlashRuntime get() {
        return sInstance;
    }

    private FlashRuntime(Context appContext) {
        this.appContext = appContext;
        this.network = new NetworkLoader(this);
        // Flash runs ActionScript and renders every frame on this thread (it renames it
        // "FP_DoPlay"), so give it display priority like a UI/render thread.
        pluginThread = new HandlerThread("FlashPlugin", android.os.Process.THREAD_PRIORITY_DISPLAY);
        pluginThread.start();
        pluginHandler = new Handler(pluginThread.getLooper());
    }

    // ---------------------------------------------------------------- plugin package -----
    static ApplicationInfo findPlugin(Context c) {
        try {
            return c.getPackageManager().getApplicationInfo(PLUGIN_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static File crashReportFile(Context c) {
        return new File(c.getFilesDir(), "flash_crash.txt");
    }

    /** One-line report left by the native crash handler if Flash crashed the last session. */
    static String takeCrashReport(Context c) {
        File f = crashReportFile(c);
        if (!f.exists()) return null;
        String text = null;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            text = r.readLine();
        } catch (java.io.IOException ignored) {
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        return text != null ? text.trim() : "unknown error";
    }

    ClassLoader pluginClassLoader() {
        ClassLoader cl = pluginClassLoader;
        return cl != null ? cl : getClass().getClassLoader();
    }

    /**
     * Adobe's Java helper classes (com.adobe.flashplayer.*) from the bundled classes.dex.
     * The dex is copied out of the APK assets once per app update into a read-only file
     * (required for dynamic code loading on newer Android) and loaded with our class loader
     * as parent.
     */
    private ClassLoader loadBundledFlashClasses() {
        File dir = new File(appContext.getCodeCacheDir(), "flashplayer");
        File dex = new File(dir, "classes-" + appVersionStamp() + ".dex");
        try {
            if (!dex.exists()) {
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) deleteRecursively(f);
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File tmp = new File(dir, "classes.tmp");
                try (java.io.InputStream in = appContext.getAssets().open("flashplayer/classes.dex");
                     java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.setReadOnly();
                if (!tmp.renameTo(dex)) throw new java.io.IOException("rename failed");
            }
            return new dalvik.system.DexClassLoader(dex.getAbsolutePath(), dir.getAbsolutePath(),
                    null, getClass().getClassLoader());
        } catch (java.io.IOException e) {
            Log.w(TAG, "bundled Flash classes unavailable", e);
            return null;
        }
    }

    private String appVersionStamp() {
        try {
            return Long.toHexString(appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0).lastUpdateTime);
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    private static void deleteRecursively(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursively(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** The Context handed to Flash (kJavaContext_ANPGetValue). */
    Context flashContext() {
        FlashHost h = host;
        return h != null ? h.activity() : appContext;
    }

    NetworkLoader network() {
        return network;
    }

    String userAgent() {
        return userAgent;
    }

    private volatile String userAgent = "";

    /** Loads libflashplayer.so once. The callback runs on the UI thread. */
    void ensureLoaded(LoadCallback cb) {
        if (loaded || loadError != null) {
            cb.onResult(loadError);
            return;
        }
        waiting.add(cb);
        if (loading) return;
        loading = true;

        // Prefer the Flash Player bundled in this APK (lib + classes extracted from Adobe's
        // Flash Player APK at build time); fall back to an installed com.adobe.flashplayer.
        String libPath = new File(appContext.getApplicationInfo().nativeLibraryDir,
                "libflashplayer.so").getAbsolutePath();
        ClassLoader bundled = new File(libPath).canRead() ? loadBundledFlashClasses() : null;
        if (bundled != null) {
            pluginClassLoader = bundled;
            Log.i(TAG, "using bundled Flash Player");
        } else {
            ApplicationInfo ai = findPlugin(appContext);
            if (ai == null) {
                finishLoad("Flash Player is missing: this build has no bundled Flash Player and "
                        + PLUGIN_PACKAGE + " is not installed.");
                return;
            }
            try {
                pluginClassLoader = appContext.createPackageContext(PLUGIN_PACKAGE,
                        Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY)
                        .getClassLoader();
            } catch (PackageManager.NameNotFoundException e) {
                finishLoad("Cannot open the Flash Player package: " + e);
                return;
            }
            libPath = ai.nativeLibraryDir + "/libflashplayer.so";
            Log.i(TAG, "using installed Flash Player package");
        }
        final String flashLib = libPath;
        File dataDir = new File(appContext.getDir("plugins", Context.MODE_PRIVATE), PLUGIN_PACKAGE);
        //noinspection ResultOfMethodCallIgnored
        dataDir.mkdirs();
        {
            // Flash reads $HOME/mm.cfg; 16.1.115 uses <data dir>/mobi.browser.flashfox as $HOME.
            String cfg = buildMmCfg(appContext);
            writeMmCfg(dataDir, cfg);
            File home = new File(dataDir, "mobi.browser.flashfox");
            //noinspection ResultOfMethodCallIgnored
            home.mkdirs();
            writeMmCfg(home, cfg);
        }
        userAgent = WebSettings.getDefaultUserAgent(appContext);
        final String ua = userAgent;

        final String trap = BuildConfig.DEBUG ? readDebugTrap() : null;
        final java.util.List<String> debugEnv =
                BuildConfig.DEBUG ? readDebugEnv() : java.util.Collections.emptyList();
        pluginHandler.post(() -> {
            if (trap != null) {
                try {
                    android.system.Os.setenv("FLASHHOST_TRAP", trap, true);
                } catch (Exception ignored) {
                }
            }
            for (String kv : debugEnv) {
                int eq = kv.indexOf('=');
                if (eq <= 0) continue;
                try {
                    android.system.Os.setenv(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim(), true);
                    Log.i(TAG, "debug env " + kv);
                } catch (Exception ignored) {
                }
            }
            try {
                android.system.Os.setenv("FLASHHOST_CRASH_FILE", crashReportFile(appContext).getAbsolutePath(), true);
            } catch (Exception ignored) {
            }
            FlashNative.nativeAttachPluginThread();
            String err;
            if (!new File(flashLib).canRead()) {
                err = "Cannot read " + flashLib;
            } else {
                Log.i(TAG, "loading " + flashLib);
                err = FlashNative.nativeLoadPlugin(flashLib, dataDir.getAbsolutePath(), ua);
            }
            final String e = err;
            ui.post(() -> finishLoad(e));
        });
    }

    /** Debug builds: hex code offset from /data/local/tmp/flashhost_trap (see elf_loader.cpp). */
    private static String readDebugTrap() {
        File f = new File("/data/local/tmp/flashhost_trap");
        if (!f.canRead()) return null;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String line = r.readLine();
            return line == null ? null : line.trim();
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /** Debug builds: true if /data/local/tmp/flashhost_env sets name=1. */
    static boolean debugFlag(String name) {
        if (!BuildConfig.DEBUG) return false;
        for (String kv : readDebugEnv()) if (kv.equals(name + "=1")) return true;
        return false;
    }

    /** Debug builds: KEY=VALUE lines from /data/local/tmp/flashhost_env (e.g. FLASHHOST_NOPATCH). */
    private static java.util.List<String> readDebugEnv() {
        java.util.List<String> out = new java.util.ArrayList<>();
        File f = new File("/data/local/tmp/flashhost_env");
        if (!f.canRead()) return out;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) out.add(line);
            }
        } catch (java.io.IOException ignored) {
        }
        return out;
    }

    /**
     * Flash Player configuration (mm.cfg). Only debug builds need one (trace/error logging).
     * Flash's mobile heap limits are not read from here; see RaiseFlashHeapLimits() in
     * flash_patches.cpp.
     */
    private static String buildMmCfg(Context context) {
        if (!BuildConfig.DEBUG) return "";
        return "TraceOutputFileEnable=1\nErrorReportingEnable=1\nMaxWarnings=0\n"
                + "PolicyFileLog=1\nPolicyFileLogAppend=1\n";
    }

    private static void writeMmCfg(File dir, String text) {
        writeCfg(new File(dir, "mm.cfg"), text);
    }

    private static void writeCfg(File cfg, String text) {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(cfg)) {
            out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            Log.w(TAG, "cannot write mm.cfg", e);
        }
    }

    private void finishLoad(String error) {
        loading = false;
        loadError = error;
        loaded = error == null;
        if (error != null) Log.e(TAG, "Flash load failed: " + error);
        List<LoadCallback> cbs = new ArrayList<>(waiting);
        waiting.clear();
        for (LoadCallback c : cbs) c.onResult(error);
    }

    boolean isLoaded() {
        return loaded;
    }

    // ---------------------------------------------------------------- host activity ------
    public void attach(FlashHost activity) {
        host = activity;
    }

    public void detach(FlashHost activity) {
        if (host == activity) host = null;
    }

    void onUi(Consumer<FlashHost> action) {
        ui.post(() -> {
            FlashHost h = host;
            if (h != null) action.accept(h);
        });
    }

    void setPageUrl(int instanceId, String url) {
        pageUrls.put(instanceId, url);
    }

    public void forgetInstance(int instanceId) {
        pageUrls.remove(instanceId);
    }

    public String pageUrl(int instanceId) {
        return pageUrls.get(instanceId);
    }

    /**
     * Runs a __fb.* expression in the page and waits for the result. Called on the plugin
     * thread (NPN_Evaluate / NPObject calls from Flash's ExternalInterface).
     */
    JsValue evaluateJs(int instanceId, String expr) {
        FlashHost h = host;
        if (h == null) return JsValue.error("no page");
        if (jsThreadBlocked.get() > 0) {
            // The page's JS thread is blocked inside FlashBridge.invoke() waiting for Flash;
            // evaluateJavascript() could never complete. Fail fast instead of deadlocking.
            Log.w(TAG, "Flash->JS call while JS->Flash call in progress; failing: " + abbreviate(expr));
            return JsValue.error("re-entrant call");
        }
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<JsValue> out = new AtomicReference<>();
        ui.post(() -> {
            WebView wv = h.webViewForInstance(instanceId);
            if (wv == null) {
                done.countDown();
                return;
            }
            wv.evaluateJavascript(expr, json -> {
                try {
                    if (json == null || json.equals("null")) out.set(new JsValue());
                    else out.set(JsValue.fromJson(new JSONObject(json)));
                } catch (Exception e) {
                    out.set(JsValue.error("bad JS result: " + json));
                }
                done.countDown();
            });
        });
        try {
            // Flash's thread is blocked while it waits, so the game freezes for that long. After
            // a timeout the page is probably busy or stuck: use a much shorter wait for a while
            // so repeated ExternalInterface calls cannot stall gameplay over and over.
            long now = android.os.SystemClock.uptimeMillis();
            long timeout = now < jsSlowUntil ? JS_TIMEOUT_SLOW_MS : JS_TIMEOUT_MS;
            if (!done.await(timeout, TimeUnit.MILLISECONDS)) {
                Log.w(TAG, "JS evaluation timed out after " + timeout + " ms: " + abbreviate(expr));
                jsSlowUntil = android.os.SystemClock.uptimeMillis() + 30000;
                return JsValue.error("timeout");
            }
            jsSlowUntil = 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return JsValue.error("interrupted");
        }
        JsValue v = out.get();
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Flash->JS " + abbreviate(expr) + " => type " + (v == null ? -1 : v.type)
                    + (v != null && v.s != null ? " " + abbreviate(v.s) : ""));
        }
        return v != null ? v : JsValue.error("no WebView");
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }
}
