package ru.sticks3.remote;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import java.util.LinkedList;

/** Поиск StickS3 в домашней Wi‑Fi сети по mDNS (служба _sticks3._tcp). */
public final class Discover {
    public interface Cb { void found(String host, String name); }

    private final NsdManager nsd;
    private final Cb cb;
    private NsdManager.DiscoveryListener listener;
    private final LinkedList<NsdServiceInfo> queue = new LinkedList<NsdServiceInfo>();
    private boolean resolving = false, running = false;

    public Discover(Context c, Cb cb) {
        this.nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        this.cb = cb;
    }

    public synchronized void start() {
        if (running || nsd == null) return;
        running = true;
        listener = new NsdManager.DiscoveryListener() {
            public void onStartDiscoveryFailed(String t, int e) { running = false; }
            public void onStopDiscoveryFailed(String t, int e) { }
            public void onDiscoveryStarted(String t) { }
            public void onDiscoveryStopped(String t) { }
            public void onServiceFound(NsdServiceInfo info) { enqueue(info); }
            public void onServiceLost(NsdServiceInfo info) { }
        };
        try {
            nsd.discoverServices("_sticks3._tcp.", NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (Exception e) {
            running = false;
        }
    }

    public synchronized void stop() {
        if (!running) return;
        running = false;
        try { nsd.stopServiceDiscovery(listener); } catch (Exception e) { /* ignore */ }
    }

    private synchronized void enqueue(NsdServiceInfo i) {
        queue.add(i);
        next();
    }

    private synchronized void next() {
        if (resolving || queue.isEmpty()) return;
        resolving = true;
        NsdServiceInfo i = queue.removeFirst();
        try {
            nsd.resolveService(i, new NsdManager.ResolveListener() {
                public void onResolveFailed(NsdServiceInfo s, int e) { done(); }
                public void onServiceResolved(NsdServiceInfo s) {
                    try {
                        if (s.getHost() != null) cb.found(s.getHost().getHostAddress(), s.getServiceName());
                    } finally {
                        done();
                    }
                }
            });
        } catch (Exception e) {
            resolving = false;
        }
    }

    private synchronized void done() {
        resolving = false;
        next();
    }
}
