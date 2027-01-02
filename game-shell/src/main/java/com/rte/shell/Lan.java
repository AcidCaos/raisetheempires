package com.rte.shell;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.util.Log;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Local network helpers for multiplayer: this phone's Wi-Fi address, and announcing / finding games on the same
 * network with Android's network service discovery (mDNS service type _rte._tcp, like Minecraft's LAN games).
 */
public final class Lan {
    public static final String SERVICE_TYPE = "_rte._tcp.";
    private static final java.util.concurrent.ExecutorService RESOLVER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rte-nsd");
        t.setDaemon(true);
        return t;
    });
    private static final String TAG = "EmpiresLan";

    private Lan() {}

    /** This phone's address on the local network (Wi-Fi, or its own hotspot), or null when there is none. */
    public static String localAddress() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
                    String name = ni.getName();
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("eth"))
                        return a.getHostAddress();
                    if (a.isSiteLocalAddress() && fallback == null && !name.startsWith("rmnet")) fallback = a.getHostAddress();
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ announcing (host)

    private static NsdManager.RegistrationListener registration;

    public static synchronized void announce(Context c, String name, int port, String appKind, String build) {
        stopAnnouncing(c);
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name);
        info.setServiceType(SERVICE_TYPE);
        info.setPort(port);
        info.setAttribute("app", appKind);
        info.setAttribute("build", build);
        NsdManager nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        registration = new NsdManager.RegistrationListener() {
            public void onRegistrationFailed(NsdServiceInfo s, int err) { Log.w(TAG, "announce failed " + err); }
            public void onUnregistrationFailed(NsdServiceInfo s, int err) { }
            public void onServiceRegistered(NsdServiceInfo s) { Log.i(TAG, "announced as " + s.getServiceName()); }
            public void onServiceUnregistered(NsdServiceInfo s) { }
        };
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration);
        } catch (RuntimeException e) {
            Log.w(TAG, "announce", e);
            registration = null;
        }
    }

    public static synchronized void stopAnnouncing(Context c) {
        if (registration == null) return;
        NsdManager nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        try {
            nsd.unregisterService(registration);
        } catch (RuntimeException ignored) {
        }
        registration = null;
    }

    // ------------------------------------------------------------------ finding games (join)

    /** A game found on the network. */
    public static final class Game {
        public final String name, host, app, build;
        public final int port;
        Game(String name, String host, int port, String app, String build) {
            this.name = name; this.host = host; this.port = port; this.app = app; this.build = build;
        }
        public String address() { return host + ":" + port; }
    }

    public interface Listener { void onGames(List<Game> games); }

    /** Looks for games until stop() is called; the listener gets the full list after every change (UI thread). */
    public static final class Finder {
        private final NsdManager nsd;
        private final Listener listener;
        private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
        private final Map<String, Game> games = new LinkedHashMap<>();
        private final Deque<NsdServiceInfo> toResolve = new ArrayDeque<>();
        private boolean resolving, stopped;
        private NsdManager.DiscoveryListener discovery;

        public Finder(Context c, Listener listener) {
            this.nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
            this.listener = listener;
        }

        public void start() {
            discovery = new NsdManager.DiscoveryListener() {
                public void onStartDiscoveryFailed(String t, int err) { Log.w(TAG, "discovery failed " + err); }
                public void onStopDiscoveryFailed(String t, int err) { }
                public void onDiscoveryStarted(String t) { }
                public void onDiscoveryStopped(String t) { }
                public void onServiceFound(NsdServiceInfo s) {
                    synchronized (Finder.this) {
                        if (stopped) return;
                        toResolve.add(s);
                    }
                    resolveNext();
                }
                public void onServiceLost(NsdServiceInfo s) {
                    synchronized (Finder.this) { games.remove(s.getServiceName()); }
                    publish();
                }
            };
            try {
                nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
            } catch (RuntimeException e) {
                Log.w(TAG, "discover", e);
            }
        }

        @SuppressWarnings("deprecation")
        private void resolveNext() {
            NsdServiceInfo next;
            synchronized (this) {
                if (resolving || stopped || toResolve.isEmpty()) return;
                resolving = true;
                next = toResolve.poll();
            }
            try {
                nsd.resolveService(next, new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo s, int err) { done(); }
                    public void onServiceResolved(NsdServiceInfo s) {
                        InetAddress a = Build.VERSION.SDK_INT >= 34 && !s.getHostAddresses().isEmpty() ? s.getHostAddresses().get(0) : s.getHost();
                        if (a instanceof Inet4Address) {
                            synchronized (Finder.this) {
                                games.put(s.getServiceName(), new Game(s.getServiceName(), a.getHostAddress(), s.getPort(),
                                        attr(s, "app"), attr(s, "build")));
                            }
                            publish();
                        }
                        done();
                    }
                });
            } catch (RuntimeException e) {
                done();
            }
        }

        private void done() {
            synchronized (this) { resolving = false; }
            RESOLVER.execute(this::resolveNext);
        }

        private static String attr(NsdServiceInfo s, String key) {
            byte[] v = s.getAttributes().get(key);
            return v == null ? "" : new String(v, StandardCharsets.UTF_8);
        }

        private void publish() {
            List<Game> list;
            synchronized (this) { list = new ArrayList<>(games.values()); }
            ui.post(() -> { if (!stopped) listener.onGames(list); });
        }

        public void stop() {
            synchronized (this) { stopped = true; }
            try {
                if (discovery != null) nsd.stopServiceDiscovery(discovery);
            } catch (RuntimeException ignored) {
            }
        }
    }
}
