package com.dtou.nonroot;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 Android 物理网络绑定的直连 DNS 解析器（带 TTL 缓存）。
 *
 * 官方标准做法：临时调用 ConnectivityManager.bindProcessToNetwork(physicalNetwork)，
 * 让 netd 为当前进程指定物理网络的 netId 解析域名，查询包自然走物理路由表，解析完再恢复原绑定。
 */
public final class DirectDnsResolver {

    private static final class CacheEntry {
        final InetAddress[] addrs;
        final long expireAt;

        CacheEntry(InetAddress[] addrs) {
            this.addrs = addrs;
            this.expireAt = System.currentTimeMillis() + 180_000L;
        }
    }

    private final Context context;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private volatile Network cachedPhysicalNetwork;
    private volatile long cachedNetworkCheckedAt;
    private final Object bindLock = new Object();

    public DirectDnsResolver(Context context) {
        this.context = context.getApplicationContext();
    }

    public InetAddress[] resolve(String host) {
        if (host == null || host.isEmpty()) return null;
        try {
            if (host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$") || host.indexOf(':') >= 0) {
                return new InetAddress[]{InetAddress.getByName(host)};
            }
        } catch (Throwable ignored) {
        }

        String key = host.toLowerCase(Locale.ROOT);
        CacheEntry ce = cache.get(key);
        if (ce != null && ce.expireAt > System.currentTimeMillis()) return ce.addrs;

        Network physical = findPhysicalNetwork();
        synchronized (bindLock) {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network previous = cm != null ? cm.getBoundNetworkForProcess() : null;
            boolean boundHere = false;
            try {
                if (cm != null && physical != null && previous != physical) {
                    boundHere = cm.bindProcessToNetwork(physical);
                }
                InetAddress[] all = InetAddress.getAllByName(host);
                List<InetAddress> v4 = new ArrayList<>();
                for (InetAddress a : all) {
                    if (a instanceof Inet4Address) v4.add(a);
                }
                InetAddress[] result = v4.isEmpty() ? all : v4.toArray(new InetAddress[0]);
                if (result.length > 0) {
                    if (cache.size() >= 512) pruneExpiredCache();
                    cache.put(key, new CacheEntry(result));
                    return result;
                }
                return null;
            } catch (Throwable t) {
                android.util.Log.w("JingYueNet", "resolve failed host=" + host + " err=" + t + " physical=" + physical);
                return null;
            } finally {
                if (boundHere && cm != null) {
                    try {
                        cm.bindProcessToNetwork(previous);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private Network findPhysicalNetwork() {
        long now = System.currentTimeMillis();
        if (cachedPhysicalNetwork != null && now - cachedNetworkCheckedAt < 30_000L) {
            return cachedPhysicalNetwork;
        }
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            Network best = null;
            int bestScore = -1;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null) continue;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null && !lp.getDnsServers().isEmpty()) {
                    // A captive/unvalidated Wi-Fi network can be listed before a working
                    // cellular network. Prefer Android's validated connectivity, then wired /
                    // Wi-Fi links, so DNS does not get pinned to a dead portal for 30 seconds.
                    int score = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? 4 : 0;
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                        score += 3;
                    } else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        score += 2;
                    } else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        score += 1;
                    }
                    if (score > bestScore) {
                        bestScore = score;
                        best = n;
                    }
                }
            }
            cachedPhysicalNetwork = best;
            cachedNetworkCheckedAt = now;
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    private void pruneExpiredCache() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, CacheEntry> entry : cache.entrySet()) {
            if (entry.getValue().expireAt <= now) cache.remove(entry.getKey(), entry.getValue());
        }
    }
}
