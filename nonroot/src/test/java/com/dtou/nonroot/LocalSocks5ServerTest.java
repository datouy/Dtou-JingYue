package com.dtou.nonroot;

import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LocalSocks5ServerTest {

    @Test
    public void connectRelay_survivesLongerThanHandshakeTimeout() throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        ServerSocket echoServer = new ServerSocket(0, 1, loopback);
        Thread echoThread = new Thread(() -> {
            try (ServerSocket ignored = echoServer;
                 Socket socket = echoServer.accept()) {
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                byte[] buffer = new byte[64];
                int count;
                while ((count = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, count);
                    out.flush();
                }
            } catch (Exception ignored) {
            }
        }, "dtou-test-echo");
        echoThread.setDaemon(true);
        echoThread.start();

        LocalSocks5Server server = new LocalSocks5Server(new NoOpProtector(), null);
        server.start();
        try (Socket client = new Socket("127.0.0.1", server.getPort())) {
            client.setSoTimeout(3000);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();

            out.write(new byte[]{5, 1, 0});
            out.flush();
            assertEquals(5, in.read());
            assertEquals(0, in.read());

            int echoPort = echoServer.getLocalPort();
            out.write(new byte[]{5, 1, 0, 1, 127, 0, 0, 1,
                    (byte) (echoPort >> 8), (byte) echoPort});
            out.flush();
            byte[] reply = readFully(in, 10);
            assertEquals(5, reply[0]);
            assertEquals(0, reply[1]);

            // The SOCKS handshake socket used to retain its six-second read timeout during
            // relay, which silently killed otherwise healthy long-lived connections.
            Thread.sleep(6200L);
            byte[] message = "relay-still-alive".getBytes(StandardCharsets.US_ASCII);
            out.write(message);
            out.flush();
            assertEquals("relay-still-alive", new String(readFully(in, message.length),
                    StandardCharsets.US_ASCII));
            assertTrue(LocalSocks5Server.getAllowedCount() > 0);
        } finally {
            server.stop();
            echoServer.close();
        }
    }

    private static byte[] readFully(InputStream in, int length) throws Exception {
        byte[] out = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(out, offset, length - offset);
            if (read < 0) throw new AssertionError("unexpected EOF");
            offset += read;
        }
        return out;
    }

    private static final class NoOpProtector implements LocalSocks5Server.Protector {
        @Override public boolean protect(Socket socket) { return true; }
        @Override public boolean protect(DatagramSocket socket) { return true; }
        @Override public void onBlocked(String reason, String detail) { }
        @Override public void onAllowed(String host) { }
    }
}
