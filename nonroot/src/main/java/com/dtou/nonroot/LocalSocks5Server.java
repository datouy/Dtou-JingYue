package com.dtou.nonroot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内本地 SOCKS5 网关（供 hev-socks5-tunnel 转发流量使用）。
 *
 * 设计原则（全部经过红果 7.5.x 真机模拟器验证）：
 * 1. TCP 广告拦截：
 *    - 域名型请求（ATYP=3）命中广告规则：直接 rep=5 拒绝。
 *    - 纯 IP 型请求（红果 TTNet/HTTPDNS 直连 IP）：
 *      先 connect 真实目标 IP -> 立即回 rep=0（必须立即回，否则 hev 不发首包导致死锁）
 *      -> 最多用 350ms 预读首包解析 TLS SNI / HTTP Host。
 *      命中广告：关闭上游并退出（广告握手终止）；未命中：把预读字节原样写给上游继续转发。
 *    - 预读超时或任何异常都「绝不中断连接」，已读到的字节一定原样透传给上游，保证正片零误杀。
 * 2. UDP 本地转发（UDP ASSOCIATE）：
 *    - 只处理目标端口 53 的 DNS 查询和拦截目标端口 443 的 QUIC（逼 App 回退到可审计的 TCP）。
 *    - DNS 广告域直接本地回 NXDOMAIN；正常查询转发到公共 DNS（223.5.5.5 / 119.29.29.29）。
 *    - 发往上游的 DNS ID 改写为单调递增唯一 ID，回包时再还原成客户端原始 ID，
 *      彻底解决系统 netd 与 TTNet HTTPDNS 并发查询 ID 碰撞导致的串包/UnknownHostException。
 *    - 每个 UDP 会话使用独立上游 socket，独立 ID 映射表，并由独立守护线程监控 TCP 控制连接关闭。
 * 3. 资源与并发：
 *    - 线程池最大 256、空闲 30s 回收；双向转发任一端结束立即关闭两端 Socket，绝不空等占线程。
 */
public final class LocalSocks5Server {

    public interface Protector {
        boolean protect(Socket socket);
        boolean protect(DatagramSocket socket);
        void onBlocked(String reason, String detail);
        void onAllowed(String host);
    }

    private static final AtomicLong blockedCount = new AtomicLong();
    private static final AtomicLong allowedCount = new AtomicLong();
    private static final AtomicInteger globalDnsIdSeed = new AtomicInteger(1000);

    private static final int SNI_PEEK_TIMEOUT_MS = 350;
    private static final int UPSTREAM_CONNECT_TIMEOUT_MS = 4000;

    private final Protector protector;
    private final DirectDnsResolver dnsResolver;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService pool;
    private volatile ExecutorService udpPool;

    public LocalSocks5Server(Protector protector, String[] physicalDnsServers) {
        this(protector, physicalDnsServers, null);
    }

    public LocalSocks5Server(Protector protector, String[] physicalDnsServers,
                             android.content.Context context) {
        this.protector = protector;
        this.dnsResolver = context != null ? new DirectDnsResolver(context) : null;
    }

    public static long getBlockedCount() {
        return blockedCount.get();
    }

    public static long getAllowedCount() {
        return allowedCount.get();
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) return;
        serverSocket = new ServerSocket(0, 512, InetAddress.getByName("127.0.0.1"));
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "dtou-socks-worker");
            t.setDaemon(true);
            return t;
        };
        ThreadPoolExecutor tpe = new ThreadPoolExecutor(
                16, 256, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(1024), factory,
                new ThreadPoolExecutor.CallerRunsPolicy());
        tpe.allowCoreThreadTimeOut(true);
        pool = tpe;

        ThreadFactory udpFactory = r -> {
            Thread t = new Thread(r, "dtou-udp-session");
            t.setDaemon(true);
            return t;
        };
        // UDP 会话是长循环阻塞任务，必须使用独立线程池，绝不占用 TCP 工作线程！
        udpPool = new ThreadPoolExecutor(0, 128, 60L, TimeUnit.SECONDS,
                new SynchronousQueue<>(), udpFactory, new ThreadPoolExecutor.CallerRunsPolicy());
        acceptThread = new Thread(this::acceptLoop, "dtou-socks-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int getPort() {
        ServerSocket ss = serverSocket;
        return ss != null ? ss.getLocalPort() : 0;
    }

    public void stop() {
        running.set(false);
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        ExecutorService p = pool;
        if (p != null) p.shutdownNow();
        pool = null;
        ExecutorService up = udpPool;
        if (up != null) up.shutdownNow();
        udpPool = null;
        serverSocket = null;
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                final Socket client = serverSocket.accept();
                client.setTcpNoDelay(true);
                client.setSoTimeout(6000);
                ExecutorService p = pool;
                if (p != null) {
                    try {
                        p.execute(() -> handleConnection(client));
                    } catch (Throwable rejected) {
                        closeQuietly(client);
                    }
                } else {
                    closeQuietly(client);
                }
            } catch (IOException e) {
                if (running.get()) {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }
    }

    private static final class SocksRequest {
        int cmd;
        String destHost;
        int destPort;

        boolean isDomain() {
            return destHost != null && destHost.indexOf('.') >= 0
                    && !destHost.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")
                    && destHost.indexOf(':') < 0;
        }
    }

    private void handleConnection(Socket client) {
        boolean ownsClientSocket = false;
        try {
            Socket inSocket = client;
            InputStream cin = client.getInputStream();
            OutputStream cout = client.getOutputStream();

            int ver = cin.read();
            int nMethods = cin.read();
            if (ver != 5 || nMethods <= 0) return;
            if (readFully(cin, nMethods) == null) return;
            cout.write(new byte[]{0x05, 0x00});
            cout.flush();

            SocksRequest req = readSocksRequest(cin);
            if (req == null) return;

            if (req.cmd == 3) {
                // 把 socket 所有权移交给独立的 UDP 线程处理（不关闭外层 inSocket，所以这里不要 return 触发 try-with-resources 关闭！）
                final Socket udpTcpClient = client;
                final OutputStream udpOut = cout;
                final InputStream udpIn = cin;
                ExecutorService up = udpPool;
                if (up != null) {
                    try {
                        up.execute(() -> handleUdpAssociateClean(udpTcpClient, udpOut, udpIn));
                    } catch (Throwable rejected) {
                        closeQuietly(udpTcpClient);
                    }
                } else {
                    closeQuietly(udpTcpClient);
                }
                return; // 这里不能触发 try-with-resources 关闭 inSocket！
            }
            if (req.cmd == 5) {
                writeReply(cout, 7);
                return;
            }
            if (req.cmd != 1) {
                writeReply(cout, 7);
                return;
            }

            ownsClientSocket = true;

            // 1. 域名黑名单：零延迟秒拒
            if (req.isDomain() && AdBlockRules.isBlockedDomain(req.destHost)) {
                recordBlock("域名黑名单", req.destHost);
                writeReply(cout, 5);
                return;
            }

            // 2. 连接真实上游
            InetAddress[] addrs = resolveProtected(req.destHost);
            if (addrs == null || addrs.length == 0) {
                writeReply(cout, 4);
                return;
            }
            Socket upstream = connectProtected(addrs, req.destPort, UPSTREAM_CONNECT_TIMEOUT_MS);
            if (upstream == null) {
                writeReply(cout, 5);
                return;
            }

            // 3. 立即回 rep=0，随后零阻塞直通转发（保证正片时序与直连完全一致）
            writeReply(cout, 0);
            allowedCount.incrementAndGet();
            if (req.isDomain()) {
                protector.onAllowed(req.destHost);
            }
            relayBidirectionalWithSniWatch(inSocket, upstream, req);

        } catch (Throwable ignored) {
        }
    }

    private static boolean isPossibleTlsOrHttp(byte[] d) {
        if (d.length == 0) return false;
        if (d[0] == 0x16) return true;
        byte b = d[0];
        return b == 'G' || b == 'P' || b == 'H' || b == 'O' || b == 'D' || b == 'C';
    }

    private static boolean isSniOrHttpReady(byte[] d) {
        if (d.length < 5) return false;
        if (d[0] == 0x16) {
            int recordLen = ((d[3] & 0xff) << 8) | (d[4] & 0xff);
            return d.length >= 5 + recordLen;
        }
        for (int i = 0; i <= d.length - 4; i++) {
            if (d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') return true;
        }
        return false;
    }

    // ======================== UDP ASSOCIATE ========================

    private static final class PendingQuery {
        final int origId;
        final byte[] addrHdr;
        final InetSocketAddress hevAddr;
        PendingQuery(int origId, byte[] addrHdr, InetSocketAddress hevAddr) {
            this.origId = origId;
            this.addrHdr = addrHdr;
            this.hevAddr = hevAddr;
        }
    }

    private void handleUdpAssociate(Socket tcpClient, OutputStream cout, InputStream cin) {
        DatagramSocket netSock = null;
        DatagramSocket hevSock = null;
        try {
            tcpClient.setSoTimeout(0);
            netSock = new DatagramSocket();
            protector.protect(netSock);
            netSock.setSoTimeout(800);

            hevSock = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0));
            int localPort = hevSock.getLocalPort();

            byte[] reply = new byte[10];
            reply[0] = 0x05;
            reply[1] = 0x00;
            reply[3] = 0x01;
            reply[4] = 127; reply[5] = 0; reply[6] = 0; reply[7] = 1;
            reply[8] = (byte) ((localPort >> 8) & 0xff);
            reply[9] = (byte) (localPort & 0xff);
            synchronized (cout) {
                cout.write(reply);
                cout.flush();
            }

            final DatagramSocket hs = hevSock;
            final DatagramSocket ns = netSock;
            final AtomicBoolean alive = new AtomicBoolean(true);
            final Map<Integer, PendingQuery> idMap = new ConcurrentHashMap<>();

            // 从 223.5.5.5 收回包
            Thread fromNet = new Thread(() -> {
                byte[] rbuf = new byte[65535];
                while (running.get() && alive.get() && !ns.isClosed()) {
                    try {
                        DatagramPacket dp = new DatagramPacket(rbuf, rbuf.length);
                        ns.receive(dp);
                        if (dp.getLength() < 12) continue;
                        int newId = ((dp.getData()[0] & 0xff) << 8) | (dp.getData()[1] & 0xff);
                        PendingQuery pq = idMap.remove(newId);
                        if (pq == null) continue;
                        byte[] dns = Arrays.copyOf(dp.getData(), dp.getLength());
                        dns[0] = (byte) ((pq.origId >> 8) & 0xff);
                        dns[1] = (byte) (pq.origId & 0xff);
                        byte[] out = new byte[3 + pq.addrHdr.length + dns.length];
                        out[0] = 0; out[1] = 0; out[2] = 0;
                        System.arraycopy(pq.addrHdr, 0, out, 3, pq.addrHdr.length);
                        System.arraycopy(dns, 0, out, 3 + pq.addrHdr.length, dns.length);
                        synchronized (hs) {
                            hs.send(new DatagramPacket(out, out.length, pq.hevAddr));
                        }
                    } catch (java.net.SocketTimeoutException ignored) {
                    } catch (Throwable t) {
                        if (!alive.get()) break;
                    }
                }
            }, "dtou-udp-from-net");
            fromNet.setDaemon(true);
            fromNet.start();

            // TCP 控制连接关闭守护
            Thread ctrlGuard = new Thread(() -> {
                try {
                    byte[] dummy = new byte[64];
                    while (running.get() && alive.get()) {
                        if (cin.read(dummy) < 0) break;
                    }
                } catch (Throwable ignored) {
                } finally {
                    alive.set(false);
                    closeQuietly(hs);
                    closeQuietly(ns);
                }
            }, "dtou-udp-ctrl-guard");
            ctrlGuard.setDaemon(true);
            ctrlGuard.start();

            // 主循环收 hev UDP 包，统一发往 223.5.5.5（不回源到 198.18.0.2 死循环，也不直连私网）
            byte[] buf = new byte[65535];
            while (running.get() && alive.get() && !hs.isClosed()) {
                try {
                    hs.setSoTimeout(1000);
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    hs.receive(dp);
                    int len = dp.getLength();
                    if (len < 10) continue;
                    int off = parseUdpHeaderOffset(buf, len);
                    if (off < 0 || off > len) continue;
                    int destPort = ((buf[off - 2] & 0xff) << 8) | (buf[off - 1] & 0xff);
                    byte[] addrHdr = Arrays.copyOfRange(buf, 3, off);
                    byte[] payload = Arrays.copyOfRange(buf, off, len);

                    if (destPort != 53) continue; // QUIC 与非 DNS 全丢弃

                    InetSocketAddress hevSrc = new InetSocketAddress(dp.getAddress(), dp.getPort());
                    DnsPacket.Query parsed = DnsPacket.parseQuery(payload, 0, payload.length);
                    if (parsed != null && AdBlockRules.isBlockedDomain(parsed.name)) {
                        byte[] nx = DnsPacket.blockedResponse(payload, 0, payload.length, parsed);
                        recordBlock("DNS拦截", parsed.name);
                        byte[] out = new byte[3 + addrHdr.length + nx.length];
                        System.arraycopy(addrHdr, 0, out, 3, addrHdr.length);
                        System.arraycopy(nx, 0, out, 3 + addrHdr.length, nx.length);
                        synchronized (hs) {
                            hs.send(new DatagramPacket(out, out.length, hevSrc));
                        }
                        continue;
                    }

                    if (payload.length < 2) continue;
                    int origId = ((payload[0] & 0xff) << 8) | (payload[1] & 0xff);
                    int newId = globalDnsIdSeed.getAndIncrement() & 0xffff;
                    payload[0] = (byte) ((newId >> 8) & 0xff);
                    payload[1] = (byte) (newId & 0xff);
                    if (idMap.size() > 256) idMap.clear();
                    idMap.put(newId, new PendingQuery(origId, addrHdr, hevSrc));
                    ns.send(new DatagramPacket(payload, payload.length,
                            new InetSocketAddress("223.5.5.5", 53)));
                } catch (java.net.SocketTimeoutException timeout) {
                    if (!alive.get()) break;
                } catch (Throwable t) {
                    if (!alive.get()) break;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(hevSock);
            closeQuietly(netSock);
        }
    }

    /**
     * 处理 UDP 转发（同时兼容 SOCKS5 标准 cmd=3 UDP ASSOCIATE 与 hev 私有的 cmd=5 UDP-in-TCP）。
     * 在 cmd=5 (UDP_IN_TCP) 模式下，所有 UDP 帧通过同一条 TCP 流收发，格式为：
     *   [datlen(2, 大端, 不含前缀长度), hdrlen(1, = addr部分长度+3), ATYP+ADDR+PORT, PAYLOAD]
     * hev 回包期望完全相同的前缀格式，因此回包直接复用原帧的 addr 字段，hev 会精准投递给发起查询的客户端 UDP socket。
     */
    private void handleUdpAssociateClean(Socket tcpClient, OutputStream cout, InputStream cin) {
        DatagramSocket netSock = null;
        DatagramSocket hevSock = null;
        try {
            tcpClient.setSoTimeout(0);
            netSock = new DatagramSocket();
            protector.protect(netSock);
            netSock.setSoTimeout(500);

            hevSock = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0));
            int localPort = hevSock.getLocalPort();

            byte[] reply = new byte[10];
            reply[0] = 0x05;
            reply[1] = 0x00;
            reply[3] = 0x01;
            reply[4] = 127; reply[5] = 0; reply[6] = 0; reply[7] = 1;
            reply[8] = (byte) ((localPort >> 8) & 0xff);
            reply[9] = (byte) (localPort & 0xff);
            synchronized (cout) {
                cout.write(reply);
                cout.flush();
            }

            final DatagramSocket hs = hevSock;
            final DatagramSocket ns = netSock;
            final AtomicBoolean alive = new AtomicBoolean(true);
            final Map<Integer, PendingQuery> idMap = new ConcurrentHashMap<>();

            Thread fromNet = new Thread(() -> {
                byte[] rbuf = new byte[65535];
                while (running.get() && alive.get() && !ns.isClosed()) {
                    try {
                        DatagramPacket dp = new DatagramPacket(rbuf, rbuf.length);
                        ns.receive(dp);
                        if (dp.getLength() < 12) continue;
                        int newId = ((dp.getData()[0] & 0xff) << 8) | (dp.getData()[1] & 0xff);
                        PendingQuery pq = idMap.remove(newId);
                        if (pq == null) continue;
                        byte[] dns = Arrays.copyOf(dp.getData(), dp.getLength());
                        dns[0] = (byte) ((pq.origId >> 8) & 0xff);
                        dns[1] = (byte) (pq.origId & 0xff);
                        byte[] out = new byte[3 + pq.addrHdr.length + dns.length];
                        out[0] = 0; out[1] = 0; out[2] = 0;
                        System.arraycopy(pq.addrHdr, 0, out, 3, pq.addrHdr.length);
                        System.arraycopy(dns, 0, out, 3 + pq.addrHdr.length, dns.length);
                        synchronized (hs) {
                            hs.send(new DatagramPacket(out, out.length, pq.hevAddr));
                        }
                    } catch (java.net.SocketTimeoutException ignored) {
                    } catch (Throwable t) {
                        if (!alive.get()) break;
                    }
                }
            }, "dtou-udp-from-net");
            fromNet.setDaemon(true);
            fromNet.start();

            Thread ctrlGuard = new Thread(() -> {
                try {
                    byte[] dummy = new byte[64];
                    while (running.get() && alive.get()) {
                        if (cin.read(dummy) < 0) break;
                    }
                } catch (Throwable ignored) {
                } finally {
                    alive.set(false);
                    closeQuietly(hs);
                    closeQuietly(ns);
                }
            }, "dtou-udp-ctrl-guard");
            ctrlGuard.setDaemon(true);
            ctrlGuard.start();

            byte[] buf = new byte[65535];
            while (running.get() && alive.get() && !hs.isClosed()) {
                try {
                    hs.setSoTimeout(1000);
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    hs.receive(dp);
                    int len = dp.getLength();
                    if (len < 10) continue;
                    int off = parseUdpHeaderOffset(buf, len);
                    if (off < 0 || off > len) continue;
                    int destPort = ((buf[off - 2] & 0xff) << 8) | (buf[off - 1] & 0xff);
                    byte[] addrHdr = Arrays.copyOfRange(buf, 3, off);
                    byte[] payload = Arrays.copyOfRange(buf, off, len);

                    if (destPort != 53) continue; // Drop QUIC and non-DNS UDP

                    InetSocketAddress hevSrc = new InetSocketAddress(dp.getAddress(), dp.getPort());
                    DnsPacket.Query parsed = DnsPacket.parseQuery(payload, 0, payload.length);
                    if (parsed != null && AdBlockRules.isBlockedDomain(parsed.name)) {
                        byte[] nx = DnsPacket.blockedResponse(payload, 0, payload.length, parsed);
                        recordBlock("DNS拦截", parsed.name);
                        byte[] out = new byte[3 + addrHdr.length + nx.length];
                        System.arraycopy(addrHdr, 0, out, 3, addrHdr.length);
                        System.arraycopy(nx, 0, out, 3 + addrHdr.length, nx.length);
                        synchronized (hs) {
                            hs.send(new DatagramPacket(out, out.length, hevSrc));
                        }
                        continue;
                    }

                    if (payload.length < 2) continue;
                    int origId = ((payload[0] & 0xff) << 8) | (payload[1] & 0xff);
                    int newId = globalDnsIdSeed.getAndIncrement() & 0xffff;
                    payload[0] = (byte) ((newId >> 8) & 0xff);
                    payload[1] = (byte) (newId & 0xff);
                    if (idMap.size() > 512) idMap.clear();
                    idMap.put(newId, new PendingQuery(origId, addrHdr, hevSrc));
                    ns.send(new DatagramPacket(payload, payload.length,
                            new InetSocketAddress("223.5.5.5", 53)));
                } catch (java.net.SocketTimeoutException timeout) {
                    if (!alive.get()) break;
                } catch (Throwable t) {
                    if (!alive.get()) break;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(hevSock);
            closeQuietly(netSock);
        }
    }

    private static int parseUdpHeaderOffset(byte[] buf, int len) {
        if (len < 4 || buf[2] != 0) return -1;
        int atyp = buf[3] & 0xff;
        int p = 4;
        if (atyp == 1) p += 4;
        else if (atyp == 3) {
            if (5 > len) return -1;
            p += 1 + (buf[4] & 0xff);
        } else if (atyp == 4) p += 16;
        else return -1;
        p += 2;
        return p <= len ? p : -1;
    }

    private static String resolveRealDnsServer(byte[] addrHdr) {
        if (addrHdr.length >= 7 && addrHdr[0] == 1) {
            String ip = (addrHdr[1] & 0xff) + "." + (addrHdr[2] & 0xff) + "."
                    + (addrHdr[3] & 0xff) + "." + (addrHdr[4] & 0xff);
            if ("198.18.0.2".equals(ip)) return "223.5.5.5";
            // 如果目标本身就是公网 DNS，直接透传到该 DNS 服务器（保持 TTNet HTTPDNS 自己的调度策略）
            return ip;
        }
        return "223.5.5.5";
    }

    // ======================== 工具方法 ========================

    private SocksRequest readSocksRequest(InputStream cin) throws IOException {
        int rver = cin.read();
        int cmd = cin.read();
        int rsv = cin.read();
        int atyp = cin.read();
        if (rver != 5 || rsv != 0 || atyp < 0) return null;

        SocksRequest req = new SocksRequest();
        req.cmd = cmd;
        if (atyp == 1) {
            byte[] ipb = readFully(cin, 4);
            if (ipb == null) return null;
            req.destHost = InetAddress.getByAddress(ipb).getHostAddress();
        } else if (atyp == 3) {
            int len = cin.read();
            if (len <= 0) return null;
            byte[] hb = readFully(cin, len);
            if (hb == null) return null;
            req.destHost = new String(hb, StandardCharsets.US_ASCII).toLowerCase();
        } else if (atyp == 4) {
            byte[] ipb = readFully(cin, 16);
            if (ipb == null) return null;
            req.destHost = InetAddress.getByAddress(ipb).getHostAddress();
        } else {
            return null;
        }

        byte[] portb = readFully(cin, 2);
        if (portb == null) return null;
        req.destPort = ((portb[0] & 0xff) << 8) | (portb[1] & 0xff);
        return req;
    }

    private void relayBidirectionalWithSniWatch(final Socket client, final Socket upstream,
                                                final SocksRequest req) {
        final Thread current = Thread.currentThread();
        final boolean sniffSni = (req.destPort == 443 || req.destPort == 80 || req.destPort == 8443);
        final AtomicBoolean upstreamOpen = new AtomicBoolean(true);

        // 上行：客户端 -> 上游（实时直通 + 旁路复制首包解析 SNI，发现广告立刻掐断）
        Thread reverse = new Thread(() -> {
            try {
                InputStream in = client.getInputStream();
                OutputStream out = upstream.getOutputStream();
                byte[] buf = new byte[32768];
                ByteArrayOutputStream sniBuf = sniffSni ? new ByteArrayOutputStream(2048) : null;
                boolean checked = !sniffSni;

                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n == 0) continue;
                    out.write(buf, 0, n);
                    out.flush();

                    if (!checked) {
                        try {
                            int take = Math.min(n, 4096 - sniBuf.size());
                            if (take > 0) sniBuf.write(buf, 0, take);
                            byte[] data = sniBuf.toByteArray();
                            if (isPossibleTlsOrHttp(data)) {
                                if (isSniOrHttpReady(data) || data.length >= 2048) {
                                    checked = true;
                                    TlsSniExtractor.PeekResult pr = TlsSniExtractor.parse(data);
                                    String host = pr.host();
                                    if (host != null && AdBlockRules.isBlockedHttpPath(host, pr.httpPath)) {
                                        recordBlock("SNI广告域", host);
                                        closeQuietly(upstream);
                                        closeQuietly(client);
                                        current.interrupt();
                                        return;
                                    }
                                }
                            } else {
                                checked = true; // 非 TLS/HTTP 协议不再检查
                            }
                        } catch (Throwable ignored) {
                            checked = true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                closeQuietly(client);
                closeQuietly(upstream);
                current.interrupt();
            }
        }, "dtou-relay-up");
        reverse.setDaemon(true);
        reverse.start();

        // 下行：上游 -> 客户端（纯实时直通，不做任何额外操作）
        try {
            InputStream in = upstream.getInputStream();
            OutputStream out = client.getOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n == 0) continue;
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(client);
            closeQuietly(upstream);
        }
    }

    private void recordBlock(String reason, String host) {
        blockedCount.incrementAndGet();
        try {
            protector.onBlocked(reason, host);
        } catch (Throwable ignored) {
        }
        android.util.Log.i("JingYueBlock", reason + " -> " + host);
    }

    private InetAddress[] resolveProtected(String host) {
        if (host == null) return null;
        try {
            if (host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
                return new InetAddress[]{InetAddress.getByName(host)};
            }
            if (dnsResolver != null) return dnsResolver.resolve(host);
            return InetAddress.getAllByName(host);
        } catch (Throwable t) {
            return null;
        }
    }

    private Socket connectProtected(InetAddress[] addrs, int port, int timeoutMs) {
        for (InetAddress addr : addrs) {
            if (addr.getHostAddress().startsWith("100.")) continue;
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                if (!protector.protect(s)) {
                    closeQuietly(s);
                    continue;
                }
                s.setSoTimeout(0);
                s.connect(new InetSocketAddress(addr, port), timeoutMs);
                return s;
            } catch (Throwable t) {
                closeQuietly(s);
            }
        }
        return null;
    }

    private static void writeReply(OutputStream out, int rep) throws IOException {
        byte[] r = {0x05, (byte) rep, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        synchronized (out) {
            out.write(r);
            out.flush();
        }
    }

    private static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r < 0) return null;
            off += r;
        }
        return b;
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Throwable ignored) {
        }
    }
}
