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
import java.util.Collections;
import java.util.LinkedHashMap;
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
import java.util.concurrent.atomic.AtomicReferenceArray;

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
    private static final long DNS_RETRY_AFTER_MS = 650L;
    private static final String[] PUBLIC_DNS_SERVERS = {"223.5.5.5", "119.29.29.29"};

    private final Protector protector;
    private final DirectDnsResolver dnsResolver;
    private final InetSocketAddress[] dnsUpstreams;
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
        String[] servers = buildDnsServerList(physicalDnsServers);
        dnsUpstreams = new InetSocketAddress[servers.length];
        for (int i = 0; i < servers.length; i++) {
            dnsUpstreams[i] = new InetSocketAddress(servers[i], 53);
        }
    }

    static String[] buildDnsServerList(String[] preferred) {
        java.util.LinkedHashSet<String> servers = new java.util.LinkedHashSet<>();
        if (preferred != null) {
            for (String server : preferred) {
                if (server != null && isIpv4Literal(server.trim())) servers.add(server.trim());
            }
        }
        servers.addAll(Arrays.asList(PUBLIC_DNS_SERVERS));
        return servers.toArray(new String[0]);
    }

    public static long getBlockedCount() {
        return blockedCount.get();
    }

    public static long getAllowedCount() {
        return allowedCount.get();
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) return;
        try {
            serverSocket = new ServerSocket(0, 512, InetAddress.getByName("127.0.0.1"));
            ThreadFactory factory = r -> {
                Thread t = new Thread(r, "dtou-socks-worker");
                t.setDaemon(true);
                return t;
            };
            ThreadPoolExecutor tpe = new ThreadPoolExecutor(
                    16, 256, 30L, TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(1024), factory,
                    new ThreadPoolExecutor.AbortPolicy());
            tpe.allowCoreThreadTimeOut(true);
            pool = tpe;

            ThreadFactory udpFactory = r -> {
                Thread t = new Thread(r, "dtou-udp-session");
                t.setDaemon(true);
                return t;
            };
            // UDP sessions block in receive loops, so they need their own executor.
            udpPool = new ThreadPoolExecutor(0, 128, 60L, TimeUnit.SECONDS,
                    new SynchronousQueue<>(), udpFactory, new ThreadPoolExecutor.AbortPolicy());
            acceptThread = new Thread(this::acceptLoop, "dtou-socks-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        } catch (IOException | RuntimeException | Error failure) {
            // The owner only receives this instance after start() succeeds. Roll back locally so
            // a failed bind or thread-pool setup cannot leave an orphaned listener or "running" flag.
            stop();
            throw failure;
        }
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
                    && !isIpv4Literal(destHost)
                    && destHost.indexOf(':') < 0;
        }
    }

    static boolean isIpv4Literal(String s) {
        if (s == null || s.isEmpty()) return false;
        int dots = 0;
        int digitsInSegment = 0;
        int segmentValue = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                if (++digitsInSegment > 3) return false;
                segmentValue = segmentValue * 10 + (c - '0');
                if (segmentValue > 255) return false;
            } else if (c == '.') {
                if (digitsInSegment == 0) return false;
                dots++;
                if (dots > 3) return false;
                digitsInSegment = 0;
                segmentValue = 0;
            } else {
                return false;
            }
        }
        return dots == 3 && digitsInSegment > 0;
    }

    static String normalizeHostFast(String host) {
        if (host == null) return null;
        int len = host.length();
        for (int i = 0; i < len; i++) {
            char c = host.charAt(i);
            if (c >= 'A' && c <= 'Z') return host.toLowerCase(java.util.Locale.ROOT);
        }
        return host;
    }

    private void handleConnection(Socket client) {
        Socket upstream = null;
        boolean handedOff = false;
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
                        handedOff = true;
                    } catch (Throwable rejected) {
                        closeQuietly(udpTcpClient);
                    }
                } else {
                    closeQuietly(udpTcpClient);
                }
                return; // handedOff=true 时 finally 不会关闭已移交的 TCP 控制连接
            }
            if (req.cmd == 5) {
                writeReply(cout, 7);
                return;
            }
            if (req.cmd != 1) {
                writeReply(cout, 7);
                return;
            }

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
            upstream = connectProtected(addrs, req.destPort, UPSTREAM_CONNECT_TIMEOUT_MS);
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
            relayBidirectionalWithSniWatch(inSocket, upstream);

        } catch (Throwable ignored) {
        } finally {
            if (!handedOff) {
                closeQuietly(upstream);
                closeQuietly(client);
            }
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
        final int newId;
        final byte[] addrHdr;
        final InetSocketAddress hevAddr;
        final byte[] payload;
        int nextUpstream;
        long retryAtMs;

        PendingQuery(int origId, int newId, byte[] addrHdr, InetSocketAddress hevAddr,
                     byte[] payload, int nextUpstream, long retryAtMs) {
            this.origId = origId;
            this.newId = newId;
            this.addrHdr = addrHdr;
            this.hevAddr = hevAddr;
            this.payload = payload;
            this.nextUpstream = nextUpstream;
            this.retryAtMs = retryAtMs;
        }
    }

    private static final class UdpDestination {
        final String host;
        final int port;
        final byte[] addressHeader;
        final int payloadOffset;

        UdpDestination(String host, int port, byte[] addressHeader, int payloadOffset) {
            this.host = host;
            this.port = port;
            this.addressHeader = addressHeader;
            this.payloadOffset = payloadOffset;
        }
    }

    private static final class UdpReplyRoute {
        final byte[] addressHeader;
        final InetSocketAddress client;

        UdpReplyRoute(byte[] addressHeader, InetSocketAddress client) {
            this.addressHeader = addressHeader;
            this.client = client;
        }
    }

    /**
     * 处理 SOCKS5 标准 cmd=3 UDP ASSOCIATE。所有 UDP 帧都沿用标准报文格式：
     *   [RSV(2), FRAG(1), ATYP+ADDR+PORT, PAYLOAD]
     * 回包复用请求中的地址字段，hev 会据此投递给发起查询的客户端 UDP socket。
     *
     * DNS 查询会改写事务 ID 后交给受信任解析器，以便拦截广告域并防止并发串包；
     * 其他 UDP 流量必须双向透传，否则 QUIC/视频/语音流量会永久等待，播放器也未必
     * 能及时回退到 TCP。
     */
    private void handleUdpAssociateClean(Socket tcpClient, OutputStream cout, InputStream cin) {
        DatagramSocket netSock = null;
        DatagramSocket hevSock = null;
        try {
            // The guard polls so server.stop() can reclaim both this thread and the TCP control
            // socket even when a SOCKS client keeps the association open indefinitely.
            tcpClient.setSoTimeout(1000);
            netSock = new DatagramSocket();
            if (!protector.protect(netSock)) {
                throw new IOException("protect failed for UDP upstream socket");
            }
            try {
                netSock.setReceiveBufferSize(1024 * 1024);
                netSock.setSendBufferSize(1024 * 1024);
            } catch (SocketException ignored) {
                // Buffer sizing is an optimization; the OS default is still functional.
            }
            netSock.setSoTimeout(100);

            hevSock = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0));
            try {
                hevSock.setReceiveBufferSize(1024 * 1024);
            } catch (SocketException ignored) {
            }
            hevSock.setSoTimeout(1000);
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
            final InetSocketAddress[] upstreams = dnsUpstreams;
            // Fixed-size ring keyed by rewritten DNS ID. Atomic slots let the receive/retry thread
            // clear only the exact query it completed while the tunnel thread keeps adding work.
            final AtomicReferenceArray<PendingQuery> idRing = new AtomicReferenceArray<>(2048);
            final AtomicInteger pendingQueries = new AtomicInteger();
            // One lwIP UDP flow normally talks to one destination. Keep a small, bounded
            // access-order map so replies from non-DNS peers can be routed back without
            // retaining stale endpoints for the lifetime of a long-lived association.
            final Map<InetSocketAddress, UdpReplyRoute> replyRoutes =
                    Collections.synchronizedMap(new LinkedHashMap<InetSocketAddress, UdpReplyRoute>(
                            32, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<InetSocketAddress, UdpReplyRoute> eldest) {
                            return size() > 256;
                        }
                    });

            Thread fromNet = new Thread(() -> {
                byte[] rbuf = new byte[65535];
                while (running.get() && alive.get() && !ns.isClosed()) {
                    try {
                        DatagramPacket dp = new DatagramPacket(rbuf, rbuf.length);
                        ns.receive(dp);
                        byte[] dns = Arrays.copyOf(dp.getData(), dp.getLength());
                        byte[] addressHeader = null;
                        InetSocketAddress client = null;

                        if (dns.length >= 12 && isConfiguredDnsServer(
                                dp.getAddress(), dp.getPort(), upstreams)) {
                            int newId = ((dns[0] & 0xff) << 8) | (dns[1] & 0xff);
                            int slot = newId & (idRing.length() - 1);
                            PendingQuery pq = idRing.get(slot);
                            // Clear only if the slot still belongs to this exact ID generation.
                            if (pq != null && pq.newId == newId
                                    && idRing.compareAndSet(slot, pq, null)) {
                                pendingQueries.decrementAndGet();
                                dns[0] = (byte) ((pq.origId >> 8) & 0xff);
                                dns[1] = (byte) (pq.origId & 0xff);
                                addressHeader = pq.addrHdr;
                                client = pq.hevAddr;
                            }
                        }

                        if (addressHeader == null) {
                            UdpReplyRoute route = replyRoutes.get(
                                    new InetSocketAddress(dp.getAddress(), dp.getPort()));
                            if (route == null) continue;
                            addressHeader = route.addressHeader;
                            client = route.client;
                        }

                        byte[] out = new byte[3 + addressHeader.length + dns.length];
                        out[0] = 0; out[1] = 0; out[2] = 0;
                        System.arraycopy(addressHeader, 0, out, 3, addressHeader.length);
                        System.arraycopy(dns, 0, out, 3 + addressHeader.length, dns.length);
                        synchronized (hs) {
                            hs.send(new DatagramPacket(out, out.length, client));
                        }
                    } catch (java.net.SocketTimeoutException ignored) {
                        if (pendingQueries.get() > 0) {
                            retryPendingQueries(idRing, pendingQueries, ns, upstreams, alive);
                        }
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
                        try {
                            if (cin.read(dummy) < 0) break;
                        } catch (java.net.SocketTimeoutException ignored) {
                            // Re-check running/alive once per second.
                        }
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
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    hs.receive(dp);
                    int len = dp.getLength();
                    UdpDestination destination = parseUdpDestination(buf, len);
                    if (destination == null) continue;
                    byte[] payload = Arrays.copyOfRange(buf, destination.payloadOffset, len);

                    InetSocketAddress hevSrc = new InetSocketAddress(dp.getAddress(), dp.getPort());
                    if (destination.port != 53) {
                        if (destination.host.indexOf('.') >= 0
                                && !isIpv4Literal(destination.host)
                                && AdBlockRules.isBlockedNormalizedHost(destination.host)) {
                            recordBlock("UDP广告域", destination.host);
                            continue;
                        }
                        InetSocketAddress target = resolveUdpTarget(destination);
                        if (target == null) continue;
                        replyRoutes.put(target, new UdpReplyRoute(destination.addressHeader, hevSrc));
                        synchronized (ns) {
                            ns.send(new DatagramPacket(payload, payload.length, target));
                        }
                        continue;
                    }

                    DnsPacket.Query parsed = DnsPacket.parseQuery(payload, 0, payload.length);
                    if (parsed != null && AdBlockRules.isBlockedDomain(parsed.name)) {
                        byte[] nx = DnsPacket.blockedResponse(payload, 0, payload.length, parsed);
                        recordBlock("DNS拦截", parsed.name);
                        byte[] out = new byte[3 + destination.addressHeader.length + nx.length];
                        System.arraycopy(destination.addressHeader, 0, out, 3,
                                destination.addressHeader.length);
                        System.arraycopy(nx, 0, out, 3 + destination.addressHeader.length, nx.length);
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
                    long nowMs = monotonicMs();
                    PendingQuery pending = new PendingQuery(origId, newId,
                            destination.addressHeader, hevSrc,
                            payload, 1, nowMs + DNS_RETRY_AFTER_MS);
                    PendingQuery replaced = idRing.getAndSet(newId & (idRing.length() - 1), pending);
                    if (replaced == null) pendingQueries.incrementAndGet();
                    synchronized (ns) {
                        ns.send(new DatagramPacket(payload, payload.length, upstreams[0]));
                    }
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
            closeQuietly(tcpClient);
        }
    }

    private static void retryPendingQueries(AtomicReferenceArray<PendingQuery> idRing,
                                            AtomicInteger pendingQueries,
                                            DatagramSocket socket,
                                            InetSocketAddress[] upstreams,
                                            AtomicBoolean alive) {
        long nowMs = monotonicMs();
        for (int slot = 0; slot < idRing.length() && alive.get() && !socket.isClosed(); slot++) {
            PendingQuery pending = idRing.get(slot);
            if (pending == null || nowMs < pending.retryAtMs) continue;
            if (pending.nextUpstream >= upstreams.length) {
                // All configured resolvers have timed out. Remove the dead slot so the
                // receive loop can sleep instead of rescanning 2,048 entries forever.
                if (idRing.compareAndSet(slot, pending, null)) {
                    pendingQueries.decrementAndGet();
                }
                continue;
            }
            InetSocketAddress upstream = upstreams[pending.nextUpstream++];
            pending.retryAtMs = nowMs + DNS_RETRY_AFTER_MS;
            try {
                synchronized (socket) {
                    socket.send(new DatagramPacket(pending.payload, pending.payload.length, upstream));
                }
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean isConfiguredDnsServer(InetAddress address, int port,
                                                 InetSocketAddress[] servers) {
        if (address == null) return false;
        for (InetSocketAddress server : servers) {
            if (server.getPort() == port && address.equals(server.getAddress())) return true;
        }
        return false;
    }

    private static long monotonicMs() {
        return System.nanoTime() / 1_000_000L;
    }

    private InetSocketAddress resolveUdpTarget(UdpDestination destination) {
        try {
            if (isIpv4Literal(destination.host) || destination.host.indexOf(':') >= 0) {
                return new InetSocketAddress(InetAddress.getByName(destination.host),
                        destination.port);
            }
            InetAddress[] addresses = resolveProtected(destination.host);
            if (addresses == null) return null;
            for (InetAddress address : addresses) {
                if (address != null) return new InetSocketAddress(address, destination.port);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static UdpDestination parseUdpDestination(byte[] buf, int len) {
        if (len < 4 || buf[0] != 0 || buf[1] != 0 || buf[2] != 0) return null;
        int atyp = buf[3] & 0xff;
        int p = 4;
        String host;
        if (atyp == 1) {
            if (p + 4 > len) return null;
            try {
                host = InetAddress.getByAddress(Arrays.copyOfRange(buf, p, p + 4))
                        .getHostAddress();
            } catch (IOException invalid) {
                return null;
            }
            p += 4;
        } else if (atyp == 3) {
            if (p >= len) return null;
            int nameLength = buf[p++] & 0xff;
            if (nameLength <= 0 || p + nameLength > len) return null;
            for (int i = p; i < p + nameLength; i++) {
                int c = buf[i] & 0xff;
                if (c <= 0x20 || c >= 0x7f) return null;
            }
            host = normalizeHostFast(new String(buf, p, nameLength,
                    StandardCharsets.US_ASCII));
            p += nameLength;
        } else if (atyp == 4) {
            if (p + 16 > len) return null;
            try {
                host = InetAddress.getByAddress(Arrays.copyOfRange(buf, p, p + 16))
                        .getHostAddress();
            } catch (IOException invalid) {
                return null;
            }
            p += 16;
        } else {
            return null;
        }
        if (p + 2 > len) return null;
        int port = ((buf[p] & 0xff) << 8) | (buf[p + 1] & 0xff);
        p += 2;
        if (port <= 0) return null;
        return new UdpDestination(host, port, Arrays.copyOfRange(buf, 3, p), p);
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
            req.destHost = normalizeHostFast(new String(hb, StandardCharsets.US_ASCII));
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

    private void relayBidirectionalWithSniWatch(final Socket client, final Socket upstream) {
        // Uplink: client -> upstream. First 4KB inspected BEFORE any byte reaches upstream,
        // so ad connections do not even receive a TCP ClientHello / HTTP request from us.
        Thread reverse = new Thread(() -> {
            boolean closeBoth = false;
            try {
                InputStream in = client.getInputStream();
                OutputStream out = upstream.getOutputStream();

                byte[] sniffBuf = new byte[4096];
                int sniffed = 0;
                // Only the first packet gets the short peek deadline. After inspection, the
                // client timeout is cleared so long-lived streaming/WebSocket connections are
                // never closed merely because they are idle for six seconds.
                client.setSoTimeout(SNI_PEEK_TIMEOUT_MS);
                try {
                    while (sniffed < sniffBuf.length) {
                        int n = in.read(sniffBuf, sniffed, sniffBuf.length - sniffed);
                        if (n < 0) break;
                        if (n == 0) continue;
                        sniffed += n;

                        byte b0 = sniffBuf[0];
                        boolean tls = b0 == 0x16;
                        boolean http = b0 == 'G' || b0 == 'P' || b0 == 'H' || b0 == 'O' || b0 == 'D' || b0 == 'C';
                        if (!tls && !http) break;
                        boolean ready = tls ? isTlsClientHelloComplete(sniffBuf, sniffed) : isHttpHeaderComplete(sniffBuf, sniffed);
                        if (ready) break;
                    }
                } catch (java.net.SocketTimeoutException timeout) {
                    // A slow first packet must be passed through untouched; the timeout was
                    // only used to bound how long we wait to inspect optional SNI/Host.
                } finally {
                    client.setSoTimeout(0);
                }

                // Decide on the buffered bytes
                if (sniffed > 0) {
                    byte b0 = sniffBuf[0];
                    if (b0 == 0x16) {
                        String sni = TlsSniExtractor.extractSni(sniffBuf, 0, sniffed);
                        if (sni != null && AdBlockRules.isBlockedNormalizedHost(sni)) {
                            recordBlock("SNI广告域", sni);
                            closeBoth = true;
                            return; // finally closes both sockets without sending a single byte
                        }
                    } else {
                        String httpHost = TlsSniExtractor.extractHttpHost(sniffBuf, 0, sniffed);
                        String httpPath = TlsSniExtractor.extractHttpPath(sniffBuf, 0, sniffed);
                        if (httpHost != null && AdBlockRules.isBlockedHttpPath(httpHost, httpPath)) {
                            recordBlock("HTTP广告域", httpHost);
                            closeBoth = true;
                            return;
                        }
                    }
                }

                // Flush all buffered bytes verbatim to upstream (zero loss, exact order)
                if (sniffed > 0) {
                    out.write(sniffBuf, 0, sniffed);
                    out.flush();
                }
                pump(in, out);
                out.flush();
            } catch (Throwable ignored) {
                closeBoth = true;
            } finally {
                if (closeBoth) {
                    closeQuietly(client);
                    closeQuietly(upstream);
                } else {
                    // Client EOF can be a half-close. Propagate only our write-side FIN so
                    // the server can still finish sending its response on the downlink.
                    try {
                        upstream.shutdownOutput();
                    } catch (IOException ignored) {
                        closeQuietly(client);
                        closeQuietly(upstream);
                    }
                }
            }
        }, "dtou-relay-up");
        reverse.setDaemon(true);
        reverse.start();

        // Downlink: upstream -> client (pure passthrough; larger 64KB buffer reduces syscall count)
        try {
            InputStream in = upstream.getInputStream();
            OutputStream out = client.getOutputStream();
            pumpWithBuffer(in, out, 65536);
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(client);
            closeQuietly(upstream);
        }
    }

    private static void pump(InputStream in, OutputStream out) throws IOException {
        pumpWithBuffer(in, out, 65536);
    }

    private static void pumpWithBuffer(InputStream in, OutputStream out, int size) throws IOException {
        byte[] buf = new byte[size];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (n == 0) continue;
            out.write(buf, 0, n);
        }
        out.flush();
    }

    private static boolean isTlsClientHelloComplete(byte[] d, int len) {
        if (len < 5) return false;
        int recordLen = ((d[3] & 0xff) << 8) | (d[4] & 0xff);
        return len >= 5 + recordLen;
    }

    private static boolean isHttpHeaderComplete(byte[] d, int len) {
        for (int i = 0; i <= len - 4; i++) {
            if (d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') return true;
        }
        return false;
    }
    private void recordBlock(String reason, String host) {
        blockedCount.incrementAndGet();
        try {
            protector.onBlocked(reason, host);
        } catch (Throwable ignored) {
        }
        // Logging is diagnostic only. It must never be able to abort the actual block response.
        try {
            long now = monotonicMs();
            if (lastBlockLogAtMs == 0L || now - lastBlockLogAtMs >= BLOCK_LOG_INTERVAL_MS) {
                lastBlockLogAtMs = now;
                android.util.Log.i("JingYueBlock", reason + " -> " + host);
            }
        } catch (Throwable ignored) {
        }
    }
    private static final long BLOCK_LOG_INTERVAL_MS = 250L;
    private static volatile long lastBlockLogAtMs;

    private InetAddress[] resolveProtected(String host) {
        if (host == null) return null;
        try {
            if (isIpv4Literal(host)) {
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
            if (isMapDnsSyntheticAddress(addr)) continue;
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

    /** MapDNS uses 100.64.0.0/10 only; public addresses elsewhere in 100.0.0.0/8 stay valid. */
    static boolean isMapDnsSyntheticAddress(InetAddress address) {
        if (address == null) return false;
        byte[] raw = address.getAddress();
        return raw.length == 4 && (raw[0] & 0xff) == 100
                && (raw[1] & 0xc0) == 64;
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
