package com.dtou.nonroot;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/** Minimal DNS query parser and NXDOMAIN response builder used by the local DNS filter. */
public final class DnsPacket {

    private static final int HEADER_SIZE = 12;

    private DnsPacket() {
    }

    public static final class Query {
        public final String name;
        public final int questionEnd;

        Query(String name, int questionEnd) {
            this.name = name;
            this.questionEnd = questionEnd;
        }
    }

    /** Returns the first question, or null for malformed/response/non-single-question packets. */
    public static Query parseQuery(byte[] msg, int offset, int length) {
        if (msg == null || offset < 0 || length < HEADER_SIZE || offset + length > msg.length) return null;
        if ((msg[offset + 2] & 0x80) != 0) return null;
        if (u16(msg, offset + 4) != 1) return null;

        int pos = offset + HEADER_SIZE;
        int end = offset + length;
        StringBuilder name = new StringBuilder();
        int labels = 0;
        boolean rootSeen = false;
        while (pos < end) {
            int labelLen = msg[pos++] & 0xff;
            if (labelLen == 0) {
                rootSeen = true;
                break;
            }
            if ((labelLen & 0xc0) != 0 || labelLen > 63 || pos + labelLen > end) return null;
            if (++labels > 127 || name.length() + labelLen + 1 > 254) return null;
            String label = new String(msg, pos, labelLen, StandardCharsets.US_ASCII)
                    .toLowerCase(Locale.ROOT);
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                if (c < 0x21 || c > 0x7e) return null;
            }
            if (name.length() > 0) name.append('.');
            name.append(label);
            pos += labelLen;
        }
        if (!rootSeen || pos + 4 > end) return null;
        return new Query(name.toString(), pos + 4);
    }

    /** Builds a compact authoritative/RD-preserving NXDOMAIN response. */
    public static byte[] blockedResponse(byte[] msg, int offset, int length, Query query) {
        if (msg == null || query == null || offset < 0 || length < HEADER_SIZE
                || offset + length > msg.length || query.questionEnd < offset + HEADER_SIZE
                || query.questionEnd > offset + length) {
            return new byte[0];
        }
        byte[] out = Arrays.copyOfRange(msg, offset, query.questionEnd);
        int queryFlags = u16(msg, offset + 2);
        int responseFlags = 0x8000 | (queryFlags & 0x7900) | 0x0080 | 0x0003;
        putU16(out, 2, responseFlags);
        putU16(out, 4, 1); // QDCOUNT
        putU16(out, 6, 0); // ANCOUNT
        putU16(out, 8, 0); // NSCOUNT
        putU16(out, 10, 0); // ARCOUNT
        return out;
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    private static void putU16(byte[] b, int off, int value) {
        b[off] = (byte) ((value >>> 8) & 0xff);
        b[off + 1] = (byte) (value & 0xff);
    }
}
