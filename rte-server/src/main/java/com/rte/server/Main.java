package com.rte.server;

import com.rte.server.http.HttpServer;
import com.rte.server.store.SessionStore;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Launcher: {@code java com.rte.server.Main <gameDir> <dataDir> <port>}. */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: java com.rte.server.Main <gameDir> <dataDir> <port>");
            System.exit(2);
        }
        HttpServer s = start(args[0], args[1], Integer.parseInt(args[2]));
        System.out.println("RTE server listening on http://127.0.0.1:" + s.port() + "/mobile");
        Thread.currentThread().join();
    }

    private static volatile HttpServer running;

    /** The running server (null before start()). */
    public static HttpServer server() { return running; }

    /** Writes all pending save changes to disk now (the app calls this when it goes to the background). */
    public static void flushSaves() {
        HttpServer s = running;
        if (s != null) s.store().flushAll();
    }

    /** Starts the server (used by the Android app). Port 0 picks a free port; see {@link HttpServer#port()}. */
    public static HttpServer start(String gameDir, String dataDir, int port) {
        Ctx.gameDir = gameDir;
        initGameData();
        try {
            SessionStore store = new SessionStore(new File(dataDir));
            HttpServer s = new HttpServer(new File(gameDir), store, port);
            s.start();
            running = s;
            Runtime.getRuntime().addShutdownHook(new Thread(store::flushAll, "rte-flush"));
            return s;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot start server: " + e, e);
        }
    }

    /** Initialises the ported settings modules (static init + any public static init()/initialize()). */
    public static void initGameData() {
        String[] classes = {"GameSettings", "QuestSettings", "LanguageSettings", "SaveEngine", "StateMachine", "QuestEngine", "BattleEngine", "SaveMigration", "Server"};
        for (String cn : classes) {
            try {
                Class<?> c = Class.forName("com.rte.server.game." + cn, true, Main.class.getClassLoader());
                for (String mn : new String[]{"init", "initialize"}) {
                    try {
                        Method m = c.getMethod(mn);
                        if (Modifier.isStatic(m.getModifiers())) m.invoke(null);
                    } catch (NoSuchMethodException ignored) {
                    }
                }
            } catch (ClassNotFoundException ignored) {
            } catch (Throwable t) {
                Throwable c = t.getCause() != null ? t.getCause() : t;
                System.err.println("init " + cn + ": " + c);
            }
        }
    }
}
