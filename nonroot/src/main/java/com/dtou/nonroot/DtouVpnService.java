package com.dtou.nonroot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 免 Root 深度过滤 VPN（v2 架构）。
 *
 * 与旧版“只改 DNS 服务器、其他流量全放行”不同，本服务：
 * 1. 只把番茄/红果系目标 App 的流量接入 VPN（addAllowedApplication），
 *    微信、支付宝、浏览器及手机系统联网检测完全不受 VPN 影响，绝不导致整机断网。
 * 2. 使用原生 hev-socks5-tunnel (lwIP) 处理 TCP/UDP，性能强、高清视频流全速转发。
 * 3. 启用 mapdns：App 发 DNS 查询时直接拿到带域名映射的虚拟 IP，hev 会把域名原样传给本地 SOCKS5 网关；
 *    若 App 走 HTTPDNS 直连 IP，本地网关会预读首包嗅探 TLS SNI（HTTPS 明文域名）兜底。
 * 4. 命中广告域名的连接直接秒拒（rep=5 Connection refused），红果广告 SDK 立即判定无广告可播，
 *    配合无障碍秒滑兜底，实现“看剧过程不卡广告”。
 */
public final class DtouVpnService extends VpnService {

    private static final String TAG = "DtouNoRoot";
    private static final String CHANNEL_ID = "dtou_filter";
    private static final int NOTIFICATION_ID = 101;

    public static final String ACTION_STOP = "com.dtou.nonroot.action.STOP";
    public static final String ACTION_RELOAD = "com.dtou.nonroot.action.RELOAD";
    public static final String PREFS_NAME = "dtou_noroot";
    public static final String PREF_ENHANCED = "enhanced_filter";
    private static final int RECENT_BLOCKED_LIMIT = 8;

    /** VPN 内网地址段（只在虚拟接口内使用，外部流量一律经 protect() 直连真实网关）。 */
    private static final String VPN_CLIENT_ADDRESS = "198.18.0.1";
    private static final String MAP_DNS_ADDRESS = "198.18.0.2";
    private static final int MTU = 8500;

    /** 默认接入过滤的宿主包名。 */
    public static final String[] TARGET_PACKAGES = {
            "com.phoenix.read",
            "com.kylin.read",
            "com.dragon.read",
            "com.xs.fm",
    };

    private static volatile boolean active;
    private static volatile int activeRuleCount;
    private static final ArrayDeque<String> recentBlocked = new ArrayDeque<>();
    private static final Object statsLock = new Object();

    private volatile boolean stopping;
    private volatile ParcelFileDescriptor tunDescriptor;
    private volatile LocalSocks5Server socksServer;

    public static boolean isRunning() {
        if (!active) return false;
        try {
            return TProxyBridge.isRunning();
        } catch (Throwable unsupportedOrUnloaded) {
            return false;
        }
    }

    public static int getActiveRuleCount() {
        return activeRuleCount;
    }

    public static long getTotalQueries() {
        return LocalSocks5Server.getAllowedCount() + LocalSocks5Server.getBlockedCount();
    }

    public static long getAllowedQueries() {
        return LocalSocks5Server.getAllowedCount();
    }

    public static long getBlockedQueries() {
        return LocalSocks5Server.getBlockedCount();
    }

    public static List<String> getRecentBlocked() {
        synchronized (statsLock) {
            return new ArrayList<>(recentBlocked);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopFiltering();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent != null && ACTION_RELOAD.equals(intent.getAction())) {
            if (active) {
                stopFiltering();
                startInternalWithGuard();
            }
            return START_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification("正在启动广告深度过滤…"));
        if (active && isRunning()) return START_STICKY;
        if (active) stopFiltering();
        startInternalWithGuard();
        return START_STICKY;
    }

    private void startInternalWithGuard() {
        try {
            startFiltering();
            startForeground(NOTIFICATION_ID,
                    buildNotification("已加载 " + activeRuleCount + " 条规则 · 正片白名单保护中"));
        } catch (Throwable t) {
            Log.e(TAG, "start filter failed", t);
            stopFiltering();
            stopSelf();
        }
    }

    @Override
    public void onRevoke() {
        stopFiltering();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopFiltering();
        super.onDestroy();
    }

    private void startFiltering() throws Exception {
        stopping = false;
        // Load domain rules BEFORE native traffic forwarding starts so no early ad request slips through.
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean enhanced = prefs.getBoolean(PREF_ENHANCED, true);
        AdBlockRules.init(this, enhanced);
        activeRuleCount = AdBlockRules.getLoadedRuleCount();

        PendingIntent configureIntent = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Builder builder = new Builder()
                .setSession("Dtou 静阅")
                .setMtu(MTU)
                .addAddress(VPN_CLIENT_ADDRESS, 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(MAP_DNS_ADDRESS)
                .setConfigureIntent(configureIntent);
        if (Build.VERSION.SDK_INT >= 29) {
            Boolean physicalMetered = isPhysicalNetworkMetered();
            if (physicalMetered != null) builder.setMetered(physicalMetered);
        }
        builder.allowBypass();

        int added = 0;
        for (String pkg : TARGET_PACKAGES) {
            try {
                builder.addAllowedApplication(pkg);
                added++;
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        if (added == 0) {
            builder.addAllowedApplication(getPackageName());
        }

        ParcelFileDescriptor descriptor = builder.establish();
        if (descriptor == null) throw new IOException("establish() returned null");
        tunDescriptor = descriptor;

        LocalSocks5Server server = new LocalSocks5Server(new LocalSocks5Server.Protector() {
            @Override
            public boolean protect(Socket socket) {
                return DtouVpnService.this.protect(socket);
            }

            @Override
            public boolean protect(DatagramSocket socket) {
                return DtouVpnService.this.protect(socket);
            }

            @Override
            public void onBlocked(String reason, String detail) {
                synchronized (statsLock) {
                    String entry = reason + ": " + detail;
                    recentBlocked.remove(entry);
                    recentBlocked.addFirst(entry);
                    while (recentBlocked.size() > RECENT_BLOCKED_LIMIT) recentBlocked.removeLast();
                }
            }

            @Override
            public void onAllowed(String host) {
            }
        }, findPhysicalDnsServers(), this);
        server.start();
        socksServer = server;
        int socksPort = server.getPort();

        String yaml = buildYaml(socksPort);
        int fd = descriptor.getFd();
        boolean ok = TProxyBridge.start(yaml, fd);
        if (!ok) {
            throw new IOException("TProxyBridge.start failed");
        }

        active = true;
        Log.i(TAG, "deep filter active on " + added + " target packages, rules=" + activeRuleCount
                + " (enhanced=" + enhanced + "), socksPort=" + socksPort);
    }

    private String buildYaml(int socksPort) {
        return "tunnel:\n"
                + "  name: tun0\n"
                + "  mtu: " + MTU + "\n"
                + "  multi-queue: false\n"
                + "  ipv4: " + VPN_CLIENT_ADDRESS + "\n"
                + "  icmp: 'reply'\n"
                + "  offload:\n"
                + "    tso: false\n"
                + "    uso: false\n"
                + "    jumbo: false\n"
                + "socks5:\n"
                + "  port: " + socksPort + "\n"
                + "  address: 127.0.0.1\n"
                + "  domain-address-type: ipv4\n"
                + "  udp: 'udp'\n"
                + "mapdns:\n"
                + "  address: " + MAP_DNS_ADDRESS + "\n"
                + "  port: 53\n"
                + "  network: 100.64.0.0\n"
                + "  netmask: 255.192.0.0\n"
                + "  cache-size: 8192\n"
                + "misc:\n"
                + "  task-stack-size: 86016\n"
                + "  tcp-buffer-size: 65536\n"
                + "  udp-recv-buffer-size: 524288\n"
                + "  udp-copy-buffer-nums: 10\n"
                + "  max-session-count: 512\n"
                + "  connect-timeout: 6000\n"
                + "  tcp-read-write-timeout: 300000\n"
                + "  udp-new-timeout: 10000\n"
                + "  udp-read-write-timeout: 60000\n"
                + "  log-file: stderr\n"
                + "  log-level: warn\n";
    }

    /** 获取当前物理网络（WiFi/移动数据，非 VPN）下发的 DNS 服务器地址。 */
    private String[] findPhysicalDnsServers() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            java.util.List<String> dns = new ArrayList<>();
            android.net.Network[] networks = cm.getAllNetworks();
            // Prefer validated networks before captive/unvalidated Wi-Fi entries.
            for (int pass = 0; pass < 2; pass++) {
                boolean wantValidated = pass == 0;
                for (android.net.Network n : networks) {
                    android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc == null || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
                    if (!nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                    boolean validated = nc.hasCapability(
                            android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    if (validated != wantValidated) continue;
                    android.net.LinkProperties lp = cm.getLinkProperties(n);
                    if (lp != null) {
                        for (java.net.InetAddress addr : lp.getDnsServers()) {
                            if (addr instanceof java.net.Inet4Address) {
                                String s = addr.getHostAddress();
                                if (s != null && !dns.contains(s)) dns.add(s);
                            }
                        }
                    }
                }
            }
            Log.i(TAG, "physical dns servers: " + dns);
            return dns.toArray(new String[0]);
        } catch (Throwable t) {
            Log.w(TAG, "findPhysicalDnsServers failed: " + t);
            return null;
        }
    }

    /** Reports the transport's real metered state instead of mislabeling cellular as Wi-Fi-like. */
    private Boolean isPhysicalNetworkMetered() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(
                            android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            android.net.Network[] networks = cm.getAllNetworks();
            for (int pass = 0; pass < 2; pass++) {
                boolean wantValidated = pass == 0;
                for (android.net.Network network : networks) {
                    android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                    if (caps == null
                            || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
                            || !caps.hasCapability(
                            android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        continue;
                    }
                    boolean validated = caps.hasCapability(
                            android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    if (validated != wantValidated) continue;
                    return !caps.hasCapability(
                            android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private synchronized void stopFiltering() {
        stopping = true;
        active = false;
        try {
            TProxyBridge.stop();
        } catch (Throwable t) {
            Log.w(TAG, "stop native tunnel warning", t);
        }
        LocalSocks5Server server = socksServer;
        if (server != null) server.stop();
        socksServer = null;
        ParcelFileDescriptor fd = tunDescriptor;
        tunDescriptor = null;
        if (fd != null) {
            try {
                fd.close();
            } catch (IOException ignored) {
            }
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
    }

    private void createNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "本地广告深度过滤", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("显示 Dtou 静阅免 Root 过滤的运行状态");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, DtouVpnService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action stopAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stat_filter), "停止", stopIntent).build();

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_filter)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(openIntent)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(stopAction)
                .build();
    }
}
