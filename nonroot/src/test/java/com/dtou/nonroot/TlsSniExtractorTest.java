package com.dtou.nonroot;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TlsSniExtractorTest {

    @Test
    public void extractsSniFromFragmentedClientHelloAndNormalizesTrailingDot() {
        byte[] hello = clientHello("Ads.Example.COM.");
        assertEquals("ads.example.com", TlsSniExtractor.extractSni(hello));
        assertEquals("ads.example.com", TlsSniExtractor.parse(hello).host());

        byte[] framed = new byte[hello.length + 7];
        System.arraycopy(hello, 0, framed, 7, hello.length);
        assertEquals("ads.example.com", TlsSniExtractor.extractSni(framed, 7, hello.length));
    }

    @Test
    public void extractsHttpHostAndRequestPathWithoutMistakingHeaders() {
        byte[] http = ("GET /video/ad/start?q=1 HTTP/1.1\r\n"
                + "User-Agent: test\r\nHost: ADS.Example.COM:8080\r\nAccept: */*\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("ads.example.com:8080", TlsSniExtractor.extractHttpHost(http, 0, http.length));
        assertEquals("/video/ad/start?q=1", TlsSniExtractor.extractHttpPath(http, 0, http.length));
    }

    @Test
    public void malformedOrTruncatedHelloFailsClosedWithoutThrowing() {
        assertNull(TlsSniExtractor.extractSni(new byte[]{0x16, 0x03, 0x01, 0x7f}));
        assertNull(TlsSniExtractor.extractSni(null));
        assertNull(TlsSniExtractor.extractSni(new byte[]{0x16, 0x03, 0x01, 0x7f, 0x00}, 0, 5));
    }

    private static byte[] clientHello(String host) {
        byte[] name = host.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream serverName = new ByteArrayOutputStream();
        writeU16(serverName, name.length + 3);
        serverName.write(0);
        writeU16(serverName, name.length);
        serverName.write(name, 0, name.length);

        ByteArrayOutputStream extensions = new ByteArrayOutputStream();
        writeU16(extensions, 0);
        writeU16(extensions, serverName.size());
        byte[] serverNameBytes = serverName.toByteArray();
        extensions.write(serverNameBytes, 0, serverNameBytes.length);
        byte[] extensionBytes = extensions.toByteArray();

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(0x03); body.write(0x03); // TLS 1.2 legacy version
        for (int i = 0; i < 32; i++) body.write(i);
        body.write(0); // session id length
        writeU16(body, 2); // cipher suite length
        body.write(0x13); body.write(0x01);
        body.write(1); body.write(0); // compression methods: null
        writeU16(body, extensionBytes.length);
        body.write(extensionBytes, 0, extensionBytes.length);
        byte[] bodyBytes = body.toByteArray();

        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write(0x16); record.write(0x03); record.write(0x01);
        writeU16(record, bodyBytes.length + 4);
        record.write(0x01);
        record.write((bodyBytes.length >>> 16) & 0xff);
        record.write((bodyBytes.length >>> 8) & 0xff);
        record.write(bodyBytes.length & 0xff);
        record.write(bodyBytes, 0, bodyBytes.length);
        return record.toByteArray();
    }

    private static void writeU16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }
}
