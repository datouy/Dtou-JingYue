package com.dtou.nonroot;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class DnsPacketTest {

    @Test
    public void parseAndBlock_preservesOriginalIdentifierAndQuestion() {
        byte[] query = query(0x12, 0x34, "Ad.Example.COM");

        DnsPacket.Query parsed = DnsPacket.parseQuery(query, 0, query.length);
        assertNotNull(parsed);
        assertEquals("ad.example.com", parsed.name);
        assertEquals(query.length, parsed.questionEnd);

        byte[] response = DnsPacket.blockedResponse(query, 0, query.length, parsed);
        assertEquals(query.length, response.length);
        assertEquals(0x12, response[0] & 0xff);
        assertEquals(0x34, response[1] & 0xff);
        assertEquals(0x81, response[2] & 0xff); // QR + RD
        assertEquals(0x83, response[3] & 0xff); // RA + NXDOMAIN
        assertEquals(1, response[5]); // QDCOUNT
        assertEquals(0, response[7]); // ANCOUNT
        assertEquals(0, response[9]); // NSCOUNT
        assertEquals(0, response[11]); // ARCOUNT
        for (int i = 12; i < query.length; i++) assertEquals(query[i], response[i]);
    }

    @Test
    public void malformedPacketsAndCompressedQuestions_areRejected() {
        byte[] query = query(1, 2, "example.com");
        query[4] = 0;
        query[5] = 2; // more than one question
        assertNull(DnsPacket.parseQuery(query, 0, query.length));

        byte[] response = query(1, 2, "example.com");
        response[2] |= (byte) 0x80;
        assertNull(DnsPacket.parseQuery(response, 0, response.length));

        byte[] pointer = query(1, 2, "example.com");
        pointer[12] = (byte) 0xc0;
        assertNull(DnsPacket.parseQuery(pointer, 0, pointer.length));
        assertNull(DnsPacket.parseQuery(query, -1, query.length));
        assertNull(DnsPacket.parseQuery(query, 0, query.length + 1));
    }

    private static byte[] query(int idHi, int idLo, String host) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(idHi);
        out.write(idLo);
        out.write(0x01); // standard query, recursion desired
        out.write(0);
        out.write(0); out.write(1); // one question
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
}
