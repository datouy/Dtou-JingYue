package com.dtou.nonroot;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** End-to-end protocol checks over real loopback sockets, without Android framework calls. */
public class LocalSocks5ServerProtocolTest {
    private static final String BLOCKED_HOST = "ads.example.com";

    @Before
    public void configureRules() {
        AdBlockRules.applyFilters(Collections.singleton(BLOCKED_HOST), Collections.emptySet(), true);
        assertTrue("test rule was not installed", AdBlockRules.isBlockedDomain(BLOCKED_HOST));
        assertTrue("normalized SNI lookup failed", AdBlockRules.isBlockedNormalizedHost(BLOCKED_HOST));
    }

    @After
    public void clearRules() {
        AdBlockRules.applyFilters(Collections.emptySet(), Collections.emptySet(), true);
    }

    @Test
    public void connectDomain_returnsPolicyRejectionAndRecordsReason() throws Exception {
        RecordingProtector protector = new RecordingProtector();
        LocalSocks5Server server = new LocalSocks5Server(protector, null);
        server.start();
        try (Socket client = new Socket("127.0.0.1", server.getPort())) {
            client.setSoTimeout(3000);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();
            negotiateNoAuth(in, out);
            byte[] host = BLOCKED_HOST.getBytes(StandardCharsets.US_ASCII);
            out.write(5); out.write(1); out.write(0); out.write(3); out.write(host.length);
            out.write(host); out.write(0); out.write(80);
            out.flush();

            byte[] reply = readFully(in, 10);
            assertEquals(5, reply[1]); // SOCKS5 connection refused
            assertTrue(protector.blockedDetail.toString().contains(BLOCKED_HOST));
        } finally {
            server.stop();
        }
    }

    @Test
    public void ipConnect_sniBlockedBeforeAnyByteReachesUpstream() throws Exception {
        UpstreamResult upstream = startSingleConnectionUpstream(false);
        RecordingProtector protector = new RecordingProtector();
        LocalSocks5Server server = new LocalSocks5Server(protector, null);
        server.start();
        try (Socket client = connectIp(server, upstream.port)) {
            client.setSoTimeout(3000);
            byte[] hello = clientHello(BLOCKED_HOST);
            assertEquals(BLOCKED_HOST, TlsSniExtractor.extractSni(hello));
            assertTrue(AdBlockRules.isBlockedNormalizedHost(
                    TlsSniExtractor.extractSni(hello)));
            client.getOutputStream().write(hello);
            client.getOutputStream().flush();
            assertEquals(-1, client.getInputStream().read());
            assertTrue(upstream.finished.await(3, TimeUnit.SECONDS));
            assertTrue(protector.blockedDetail.toString().contains("SNI"));
            assertEquals(-1, upstream.firstRead);
        } finally {
            server.stop();
        }
    }

    @Test
    public void ipConnect_allowedSniIsForwardedByteForByteAndReplies() throws Exception {
        UpstreamResult upstream = startSingleConnectionUpstream(true);
        RecordingProtector protector = new RecordingProtector();
        LocalSocks5Server server = new LocalSocks5Server(protector, null);
        server.start();
        try (Socket client = connectIp(server, upstream.port)) {
            client.setSoTimeout(3000);
            byte[] hello = clientHello("video.example.net");
            client.getOutputStream().write(hello);
            client.getOutputStream().flush();

            assertTrue(upstream.finished.await(3, TimeUnit.SECONDS));
            assertArrayEquals(hello, upstream.received);
            assertEquals(0x42, client.getInputStream().read());
            client.getOutputStream().write('!');
            client.getOutputStream().flush();
            assertEquals(-1, client.getInputStream().read());
            assertTrue(protector.blockedDetail.isEmpty());
        } finally {
            server.stop();
        }
    }

    @Test
    public void udpAssociate_returnsLocalNxdomainWithOriginalTransactionId() throws Exception {
        RecordingProtector protector = new RecordingProtector();
        LocalSocks5Server server = new LocalSocks5Server(protector, null);
        server.start();
        try (Socket tcp = new Socket("127.0.0.1", server.getPort());
             DatagramSocket udp = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            tcp.setSoTimeout(3000);
            udp.setSoTimeout(3000);
            negotiateNoAuth(tcp.getInputStream(), tcp.getOutputStream());
            tcp.getOutputStream().write(new byte[]{5, 3, 0, 1, 0, 0, 0, 0, 0, 0});
            tcp.getOutputStream().flush();
            byte[] reply = readFully(tcp.getInputStream(), 10);
            assertEquals(0, reply[1]);
            int relayPort = ((reply[8] & 0xff) << 8) | (reply[9] & 0xff);

            byte[] query = dnsQuery(0x4a, 0x2b, BLOCKED_HOST);
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write(0); frame.write(0); frame.write(0); // standard SOCKS UDP RSV+FRAG
            frame.write(1); frame.write(8); frame.write(8); frame.write(8); frame.write(8);
            frame.write(0); frame.write(53);
            frame.write(query, 0, query.length);
            byte[] datagram = frame.toByteArray();
            udp.send(new DatagramPacket(datagram, datagram.length,
                    new InetSocketAddress("127.0.0.1", relayPort)));

            byte[] receivedBuffer = new byte[512];
            DatagramPacket received = new DatagramPacket(receivedBuffer, receivedBuffer.length);
            udp.receive(received);
            byte[] answer = Arrays.copyOf(received.getData(), received.getLength());
            assertEquals(0, answer[0]); // RSV
            assertEquals(0, answer[2]); // FRAG
            assertEquals(1, answer[3]); // IPv4 address header
            int dnsOffset = 3 + 4 + 2 + 1; // +1 for ATYP
            assertEquals(0x4a, answer[dnsOffset] & 0xff);
            assertEquals(0x2b, answer[dnsOffset + 1] & 0xff);
            assertTrue((answer[dnsOffset + 2] & 0x80) != 0); // response
            assertEquals(3, answer[dnsOffset + 3] & 0x0f); // NXDOMAIN
            assertTrue(protector.blockedDetail.toString().contains(BLOCKED_HOST));
        } finally {
            server.stop();
        }
    }

    private static Socket connectIp(LocalSocks5Server server, int port) throws Exception {
        Socket client = new Socket("127.0.0.1", server.getPort());
        negotiateNoAuth(client.getInputStream(), client.getOutputStream());
        client.getOutputStream().write(new byte[]{5, 1, 0, 1, 127, 0, 0, 1,
                (byte) (port >>> 8), (byte) port});
        client.getOutputStream().flush();
        byte[] reply = readFully(client.getInputStream(), 10);
        assertEquals(0, reply[1]);
        return client;
    }

    private static void negotiateNoAuth(InputStream in, OutputStream out) throws Exception {
        out.write(new byte[]{5, 1, 0});
        out.flush();
        assertArrayEquals(new byte[]{5, 0}, readFully(in, 2));
    }

    private static UpstreamResult startSingleConnectionUpstream(boolean echoOneByte) throws Exception {
        UpstreamResult result = new UpstreamResult();
        result.serverSocket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        result.port = result.serverSocket.getLocalPort();
        Thread worker = new Thread(() -> {
            try (ServerSocket ignored = result.serverSocket;
                 Socket socket = result.serverSocket.accept()) {
                socket.setSoTimeout(3000);
                InputStream in = socket.getInputStream();
                if (echoOneByte) {
                    ByteArrayOutputStream received = new ByteArrayOutputStream();
                    byte[] scratch = new byte[256];
                    int expectedLength = clientHello("video.example.net").length;
                    while (received.size() < expectedLength) {
                        int n = in.read(scratch);
                        if (n < 0) break;
                        received.write(scratch, 0, n);
                    }
                    result.received = received.toByteArray();
                    socket.getOutputStream().write(0x42);
                    socket.getOutputStream().flush();
                    result.finished.countDown();
                    // Consume the final marker byte from the client.
                    result.firstRead = in.read();
                } else {
                    result.firstRead = in.read();
                }
            } catch (Throwable failure) {
                result.firstRead = -2;
            } finally {
                result.finished.countDown();
            }
        }, "dtou-test-upstream");
        worker.setDaemon(true);
        worker.start();
        return result;
    }

    private static byte[] dnsQuery(int idHi, int idLo, String host) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(idHi); out.write(idLo);
        out.write(1); out.write(0); // recursion desired
        out.write(0); out.write(1); // QDCOUNT
        for (int i = 0; i < 6; i++) out.write(0);
        for (String label : host.split("\\.")) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0);
        out.write(0); out.write(1); // A
        out.write(0); out.write(1); // IN
        return out.toByteArray();
    }

    private static byte[] clientHello(String host) {
        byte[] name = host.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream serverName = new ByteArrayOutputStream();
        u16(serverName, name.length + 3);
        serverName.write(0);
        u16(serverName, name.length);
        serverName.write(name, 0, name.length);

        ByteArrayOutputStream extensions = new ByteArrayOutputStream();
        u16(extensions, 0);
        u16(extensions, serverName.size());
        byte[] names = serverName.toByteArray();
        extensions.write(names, 0, names.length);
        byte[] ext = extensions.toByteArray();

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(3); body.write(3);
        for (int i = 0; i < 32; i++) body.write(i);
        body.write(0);
        u16(body, 2); body.write(0x13); body.write(1);
        body.write(1); body.write(0);
        u16(body, ext.length); body.write(ext, 0, ext.length);
        byte[] bodyBytes = body.toByteArray();

        ByteArrayOutputStream hello = new ByteArrayOutputStream();
        hello.write(0x16); hello.write(3); hello.write(1);
        u16(hello, bodyBytes.length + 4);
        hello.write(1);
        hello.write((bodyBytes.length >>> 16) & 0xff);
        hello.write((bodyBytes.length >>> 8) & 0xff);
        hello.write(bodyBytes.length & 0xff);
        hello.write(bodyBytes, 0, bodyBytes.length);
        return hello.toByteArray();
    }

    private static void u16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static byte[] readFully(InputStream in, int count) throws Exception {
        byte[] out = new byte[count];
        int offset = 0;
        while (offset < count) {
            int n = in.read(out, offset, count - offset);
            if (n < 0) throw new AssertionError("unexpected EOF");
            offset += n;
        }
        return out;
    }

    private static final class UpstreamResult {
        ServerSocket serverSocket;
        volatile int port;
        volatile int firstRead = Integer.MIN_VALUE;
        volatile byte[] received = new byte[0];
        final CountDownLatch finished = new CountDownLatch(1);
    }

    private static final class RecordingProtector implements LocalSocks5Server.Protector {
        final CopyOnWriteArrayList<String> blockedDetail = new CopyOnWriteArrayList<>();

        @Override public boolean protect(Socket socket) { return true; }
        @Override public boolean protect(DatagramSocket socket) { return true; }
        @Override public void onBlocked(String reason, String detail) {
            blockedDetail.add(reason + ": " + detail);
        }
        @Override public void onAllowed(String host) { }
    }
}
