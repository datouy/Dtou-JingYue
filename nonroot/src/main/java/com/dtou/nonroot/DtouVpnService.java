package com.dtou.nonroot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** A DNS-only split-tunnel VPN. Other traffic is not routed through this app. */
public final class DtouVpnService extends VpnService {

    private static final String TAG = "DtouNoRoot";
    private static final String CHANNEL_ID = "dtou_filter";
    private static final int NOTIFICATION_ID = 101;

    public static final String ACTION_STOP = "com.dtou.nonroot.action.STOP";
    public static final String ACTION_RELOAD = "com.dtou.nonroot.action.RELOAD";
    public static final String PREFS_NAME = "dtou_noroot";
    public static final String PREF_ENHANCED = "enhanced_filter";
    private static final int RECENT_BLOCKED_LIMIT = 8;

    private static final String VPN_CLIENT_ADDRESS = "10.111.222.1";
    private static final String VPN_DNS_ADDRESS = "10.111.222.2";
    private static final int VPN_DNS_IP = ipv4(VPN_DNS_ADDRESS);
    private static final int DNS_PORT = 53;
    private static final int TUN_MTU = 4096;
    private static final String[] UPSTREAM_DNS = {"223.5.5.5", "119.29.29.29"};
    private static final int UPSTREAM_TIMEOUT_MS = 1500;

    private static volatile boolean active;
    private static volatile int activeRuleCount;
    private static final AtomicLong totalQueries = new AtomicLong();
    private static final AtomicLong blockedQueries = new AtomicLong();
    private static final ArrayDeque<String> recentBlocked = new ArrayDeque<>();
    private static final Object statsLock = new Object();

    private volatile boolean stopping;
    private volatile ParcelFileDescriptor tunDescriptor;
    private volatile FileInputStream tunInput;
    private volatile FileOutputStream tunOutput;
    private volatile Thread readerThread;
    private volatile ExecutorService workers;
    private volatile DomainFilter filter;

    private final Object writeLock = new Object();
    private final AtomicInteger ipId = new AtomicInteger(1);

    public static boolean isRunning() {
        return active;
    }

    public static int getActiveRuleCount() {
        return activeRuleCount;
    }

    public static long getTotalQueries() {
        return totalQueries.get();
    }

    public static long getBlockedQueries() {
        return blockedQueries.get();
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
                try {
                    startFiltering();
                    startForeground(NOTIFICATION_ID,
                            buildNotification("规则已刷新：" + activeRuleCount + " 条域名"));
                } catch (Throwable t) {
                    Log.e(TAG, "reload failed", t);
                    stopSelf();
                }
            }
            return START_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification("正在启动本地过滤…"));
        if (active) return START_STICKY;

        try {
            startFiltering();
            startForeground(NOTIFICATION_ID,
                    buildNotification("正在过滤 " + filter.size() + " 条广告域名"));
        } catch (Throwable t) {
            Log.e(TAG, "start failed", t);
            stopFiltering();
            stopSelf();
        }
        return START_STICKY;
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
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean enhanced = prefs.getBoolean(PREF_ENHANCED, true);
        filter = DomainFilter.fromLines(readBlocklists(enhanced));
        activeRuleCount = filter.size();
        resetStats();

        Intent configure = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent configureIntent = PendingIntent.getActivity(this, 0, configure,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        VpnService.Builder builder = new Builder()
                .setSession(getString(R.string.app_name))
                .setMtu(TUN_MTU)
                .addAddress(VPN_CLIENT_ADDRESS, 30)
                .addRoute("10.111.222.0", 30)
                .addDnsServer(VPN_DNS_ADDRESS)
                .setConfigureIntent(configureIntent);
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false);

        ParcelFileDescriptor descriptor = builder.establish();
        if (descriptor == null) throw new IOException("VpnService.establish returned null");
        tunDescriptor = descriptor;
        tunInput = new FileInputStream(descriptor.getFileDescriptor());
        tunOutput = new FileOutputStream(descriptor.getFileDescriptor());

        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "dtou-dns-query");
            thread.setDaemon(true);
            return thread;
        };
        workers = Executors.newFixedThreadPool(6, factory);
        active = true;
        readerThread = new Thread(this::readLoop, "dtou-vpn-reader");
        readerThread.setDaemon(true);
        readerThread.start();
        Log.i(TAG, "filter active, domains=" + filter.size());
    }

    private List<String> readBlocklists(boolean enhanced) throws IOException {
        List<String> lines = new ArrayList<>();
        readAssetLines("blocklist-base.txt", lines);
        if (enhanced) readAssetLines("blocklist-extended.txt", lines);
        return lines;
    }

    private void readAssetLines(String name, List<String> lines) throws IOException {
        try (InputStream raw = getAssets().open(name);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) lines.add(line);
        }
    }

    private void readLoop() {
        byte[] packet = new byte[TUN_MTU];
        FileInputStream input = tunInput;
        if (input == null) return;
        while (active && !stopping) {
            int length;
            try {
                length = input.read(packet);
            } catch (IOException e) {
                if (active && !stopping) Log.w(TAG, "tun read ended", e);
                break;
            }
            if (length <= 0) continue;
            try {
                handleTunPacket(packet, length);
            } catch (Throwable t) {
                Log.w(TAG, "ignored malformed packet", t);
            }
        }
        if (active && !stopping) {
            stopFiltering();
            stopSelf();
        }
    }

    private void handleTunPacket(byte[] packet, int length) {
        if (length < 28 || (packet[0] & 0xf0) != 0x40) return;
        int ipHeaderLength = (packet[0] & 0x0f) * 4;
        if (ipHeaderLength < 20 || ipHeaderLength + 8 > length || (packet[9] & 0xff) != 17) return;

        int declaredLength = u16(packet, 2);
        int packetLength = Math.min(length, declaredLength > 0 ? declaredLength : length);
        int sourceIp = i32(packet, 12);
        int destinationIp = i32(packet, 16);
        if (destinationIp != VPN_DNS_IP) return;

        int sourcePort = u16(packet, ipHeaderLength);
        int destinationPort = u16(packet, ipHeaderLength + 2);
        int udpLength = u16(packet, ipHeaderLength + 4);
        if (destinationPort != DNS_PORT || udpLength < 8) return;
        int payloadLength = udpLength - 8;
        int payloadOffset = ipHeaderLength + 8;
        if (payloadLength <= 0 || payloadOffset + payloadLength > packetLength) return;

        byte[] query = Arrays.copyOfRange(packet, payloadOffset, payloadOffset + payloadLength);
        DnsPacket.Query parsed = DnsPacket.parseQuery(query, 0, query.length);
        DomainFilter currentFilter = filter;
        if (parsed != null) {
            totalQueries.incrementAndGet();
            if (currentFilter != null && currentFilter.isBlocked(parsed.name)) {
                blockedQueries.incrementAndGet();
                recordBlocked(parsed.name);
                byte[] blocked = DnsPacket.blockedResponse(query, 0, query.length, parsed);
                if (blocked.length > 0) writeDnsResponse(sourceIp, sourcePort, blocked);
                return;
            }
        }

        ExecutorService pool = workers;
        if (pool == null || pool.isShutdown()) return;
        try {
            pool.execute(() -> forwardQuery(query, sourceIp, sourcePort));
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void forwardQuery(byte[] query, int clientIp, int clientPort) {
        for (String upstream : UPSTREAM_DNS) {
            if (!active) return;
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                if (!protect(socket)) return;
                socket.setSoTimeout(UPSTREAM_TIMEOUT_MS);
                socket.connect(new InetSocketAddress(upstream, DNS_PORT));
                socket.send(new DatagramPacket(query, query.length));

                byte[] responseBuffer = new byte[TUN_MTU];
                DatagramPacket response = new DatagramPacket(responseBuffer, responseBuffer.length);
                socket.receive(response);
                int responseLength = response.getLength();
                if (responseLength >= 12 && responseLength <= TUN_MTU
                        && responseBuffer[0] == query[0] && responseBuffer[1] == query[1]) {
                    writeDnsResponse(clientIp, clientPort,
                            Arrays.copyOf(responseBuffer, responseLength));
                    return;
                }
            } catch (SocketTimeoutException ignored) {
                // Try the next domestic recursive resolver.
            } catch (Throwable t) {
                Log.d(TAG, "upstream " + upstream + " failed: " + t.getClass().getSimpleName());
            } finally {
                if (socket != null) socket.close();
            }
        }
    }

    private void writeDnsResponse(int clientIp, int clientPort, byte[] dnsPayload) {
        FileOutputStream output = tunOutput;
        if (!active || output == null || dnsPayload.length == 0) return;
        byte[] packet = UdpResponse.build(VPN_DNS_IP, clientIp, DNS_PORT, clientPort,
                dnsPayload, ipId.getAndIncrement());
        try {
            synchronized (writeLock) {
                output.write(packet);
            }
        } catch (IOException e) {
            if (active && !stopping) Log.w(TAG, "tun write failed", e);
        }
    }

    private static void resetStats() {
        totalQueries.set(0L);
        blockedQueries.set(0L);
        synchronized (statsLock) {
            recentBlocked.clear();
        }
    }

    private static void recordBlocked(String domain) {
        synchronized (statsLock) {
            recentBlocked.remove(domain);
            recentBlocked.addFirst(domain);
            while (recentBlocked.size() > RECENT_BLOCKED_LIMIT) {
                recentBlocked.removeLast();
            }
        }
    }

    private void stopFiltering() {
        stopping = true;
        active = false;
        synchronized (writeLock) {
            closeQuietly(tunInput);
            closeQuietly(tunOutput);
            closeQuietly(tunDescriptor);
            tunInput = null;
            tunOutput = null;
            tunDescriptor = null;
        }
        Thread reader = readerThread;
        if (reader != null && reader != Thread.currentThread()) reader.interrupt();
        readerThread = null;
        ExecutorService pool = workers;
        if (pool != null) pool.shutdownNow();
        workers = null;
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
    }

    private void createNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "本地域名过滤", NotificationManager.IMPORTANCE_LOW);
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

    private static int ipv4(String text) {
        String[] parts = text.split("\\.");
        int value = 0;
        for (int i = 0; i < 4; i++) value = (value << 8) | (Integer.parseInt(parts[i]) & 0xff);
        return value;
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static int i32(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 24)
                | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8)
                | (data[offset + 3] & 0xff);
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Throwable ignored) {
        }
    }
}
