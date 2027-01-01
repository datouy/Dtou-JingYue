package com.dtou.nonroot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 从客户端发出的第一个 TCP 数据包里读取目标域名：
 * - TLS (443 等)：解析 ClientHello 中的 SNI（server_name）扩展，明文可读，无需 CA 证书、不解密内容；
 * - 明文 HTTP (80 等)：读取请求行与 Host 头。
 *
 * 同时返回读出来的原始字节，便于后续原样转发给真实上游，保证正片首包完整无损。
 */
public final class TlsSniExtractor {

    public static final class PeekResult {
        public final String sni;
        public final String httpHost;
        public final String httpPath;
        public final byte[] bytes;

        PeekResult(String sni, String httpHost, String httpPath, byte[] bytes) {
            this.sni = sni;
            this.httpHost = httpHost;
            this.httpPath = httpPath;
            this.bytes = bytes;
        }

        public String host() {
            return sni != null ? sni : httpHost;
        }
    }

    private TlsSniExtractor() {
    }

    /** 从 Socket 读取首包（上限 16KB），提取 SNI 或 HTTP Host，返回已读字节用于原样转发。 */
    public static PeekResult readFirstPayload(java.net.Socket socket, long maxWaitMs) throws IOException {
        InputStream in = socket.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream(4096);
        long deadline = System.currentTimeMillis() + maxWaitMs;
        byte[] tmp = new byte[4096];

        while (buf.size() < 16384) {
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) break;
            socket.setSoTimeout((int) Math.max(20L, Math.min(remain, 150L)));
            int n;
            try {
                n = in.read(tmp);
            } catch (java.net.SocketTimeoutException e) {
                continue;
            }
            if (n < 0) break;
            if (n == 0) continue;
            buf.write(tmp, 0, n);
            byte[] data = buf.toByteArray();

            if (!looksLikeHttpOrTlsStart(data)) {
                return new PeekResult(null, null, null, data);
            }
            if (isCompleteClientHello(data) || isCompleteHttpHeader(data)) {
                return parse(data);
            }
        }
        return parse(buf.toByteArray());
    }

    private static boolean looksLikeHttpOrTlsStart(byte[] d) {
        if (d.length < 1) return true;
        if (d[0] == 0x16) return true;
        if (d.length >= 4) {
            String prefix = new String(d, 0, Math.min(d.length, 8), StandardCharsets.US_ASCII);
            if (prefix.startsWith("GET ") || prefix.startsWith("POST ") || prefix.startsWith("CONNECT ")
                    || prefix.startsWith("HEAD ") || prefix.startsWith("PUT ") || prefix.startsWith("OPTIONS ")
                    || prefix.startsWith("DELETE ")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCompleteHttpHeader(byte[] d) {
        if (d.length < 4) return false;
        for (int i = 0; i <= d.length - 4; i++) {
            if (d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') return true;
        }
        return false;
    }

    private static boolean isCompleteClientHello(byte[] d) {
        if (d.length < 6) return false;
        if (d[0] != 0x16 || (d[1] & 0xff) < 0x03) return false;
        int recordLen = ((d[3] & 0xff) << 8) | (d[4] & 0xff);
        return d.length >= 5 + recordLen;
    }

    public static PeekResult parse(byte[] data) {
        if (data == null || data.length == 0) {
            return new PeekResult(null, null, null, data != null ? data : new byte[0]);
        }
        return parse(data, 0, data.length);
    }

    /** Zero-copy parse over a byte range (data is returned as-is in PeekResult.bytes). */
    public static PeekResult parse(byte[] data, int offset, int length) {
        if (data == null || length <= 0) return new PeekResult(null, null, null, new byte[0]);
        int end = Math.min(data.length, offset + length);
        String sni = extractSni(data, offset, end - offset);
        String[] http = extractHttp(data, offset, end - offset);
        return new PeekResult(sni, http[0], http[1], data);
    }

    /** 仅解析已有字节中的 SNI（不阻塞读流）。 */
    public static String extractSni(byte[] d) {
        return d != null ? extractSni(d, 0, d.length) : null;
    }

    public static String extractSni(byte[] d, int off, int len) {
        try {
            if (d == null || len < 9 || d[off] != 0x16 || (d[off + 1] & 0xff) < 0x03) return null;
            int recordLen = ((d[off + 3] & 0xff) << 8) | (d[off + 4] & 0xff);
            int recordEnd = Math.min(len, 5 + recordLen);
            int pos = 5;
            while (pos + 4 <= recordEnd) {
                int type = d[off + pos] & 0xff;
                int hlen = ((d[off + pos + 1] & 0xff) << 16) | ((d[off + pos + 2] & 0xff) << 8)
                        | (d[off + pos + 3] & 0xff);
                if (type == 1) {
                    int end = Math.min(recordEnd, pos + 4 + hlen);
                    return parseClientHelloBody(d, off + pos + 4, off + end);
                }
                pos += 4 + hlen;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String parseClientHelloBody(byte[] d, int start, int end) {
        int p = start + 2 + 32;
        if (p >= end) return null;
        int sessionIdLen = d[p] & 0xff;
        p += 1 + sessionIdLen;
        if (p + 2 > end) return null;
        int csLen = ((d[p] & 0xff) << 8) | (d[p + 1] & 0xff);
        p += 2 + csLen;
        if (p >= end) return null;
        int cmLen = d[p] & 0xff;
        p += 1 + cmLen;
        if (p + 2 > end) return null;
        int extLen = ((d[p] & 0xff) << 8) | (d[p + 1] & 0xff);
        p += 2;
        int extEnd = Math.min(end, p + extLen);

        while (p + 4 <= extEnd) {
            int extType = ((d[p] & 0xff) << 8) | (d[p + 1] & 0xff);
            int extDataLen = ((d[p + 2] & 0xff) << 8) | (d[p + 3] & 0xff);
            p += 4;
            if (p + extDataLen > extEnd) break;
            if (extType == 0 && extDataLen >= 5) {
                int q = p + 2;
                int listLen = ((d[p] & 0xff) << 8) | (d[p + 1] & 0xff);
                int listEnd = Math.min(p + extDataLen, q + listLen);
                while (q + 3 <= listEnd) {
                    int nameType = d[q] & 0xff;
                    int nameLen = ((d[q + 1] & 0xff) << 8) | (d[q + 2] & 0xff);
                    q += 3;
                    if (nameType == 0 && q + nameLen <= end && nameLen > 0) {
                        String name = new String(d, q, nameLen, StandardCharsets.US_ASCII)
                                .trim().toLowerCase(Locale.ROOT);
                        // SNI is a DNS name. Accept the absolute-name spelling but normalize its
                        // trailing root dot so blocklist lookups see the same host as DNS/HTTP.
                        while (name.endsWith(".")) name = name.substring(0, name.length() - 1);
                        if (isValidDomainName(name)) return name;
                    }
                    q += nameLen;
                }
            }
            p += extDataLen;
        }
        return null;
    }

    public static String extractHttpHost(byte[] d, int off, int len) {
        String[] r = extractHttp(d, off, len);
        return r[0];
    }

    public static String extractHttpPath(byte[] d, int off, int len) {
        String[] r = extractHttp(d, off, len);
        return r[1];
    }

    private static String[] extractHttp(byte[] d, int off, int len) {
        try {
            if (d == null || len < 5) return new String[]{null, null};
            int limit = Math.min(len, 16384);
            int firstEnd = -1;
            for (int i = off; i < off + limit - 1; i++) {
                if (d[i] == '\r' && d[i + 1] == '\n') {
                    firstEnd = i - off;
                    break;
                }
            }
            if (firstEnd < 0) return new String[]{null, null};

            // Parse request path without regex split: between first space and next space
            String path = null;
            int sp1 = -1;
            for (int i = 0; i < firstEnd; i++) {
                if (d[off + i] == ' ') { sp1 = i; break; }
            }
            if (sp1 >= 0) {
                int sp2 = sp1 + 1;
                while (sp2 < firstEnd && d[off + sp2] == ' ') sp2++;
                int sp3 = sp2;
                while (sp3 < firstEnd && d[off + sp3] != ' ') sp3++;
                if (sp3 > sp2) {
                    path = new String(d, off + sp2, sp3 - sp2, StandardCharsets.ISO_8859_1);
                }
            }

            String host = null;
            int p = firstEnd + 2;
            while (p < limit) {
                int nl = -1;
                for (int i = p; i < limit - 1; i++) {
                    if (d[off + i] == '\r' && d[off + i + 1] == '\n') { nl = i; break; }
                }
                if (nl <= p) break;
                if (nl - p >= 5
                        && asciiLower(d[off + p]) == 'h' && asciiLower(d[off + p + 1]) == 'o'
                        && asciiLower(d[off + p + 2]) == 's' && asciiLower(d[off + p + 3]) == 't'
                        && d[off + p + 4] == ':') {
                    int hStart = p + 5;
                    while (hStart < nl && (d[off + hStart] & 0xff) <= ' ') hStart++;
                    int hEnd = nl;
                    while (hEnd > hStart && (d[off + hEnd - 1] & 0xff) <= ' ') hEnd--;
                    if (hEnd > hStart) {
                        host = new String(d, off + hStart, hEnd - hStart, StandardCharsets.ISO_8859_1)
                                .toLowerCase(Locale.ROOT);
                    }
                    break;
                }
                p = nl + 2;
            }
            if (host != null && !host.isEmpty()) {
                if (!isValidDomainName(host)) host = null;
            } else {
                host = null;
            }
            return new String[]{host, path};
        } catch (Throwable ignored) {
            return new String[]{null, null};
        }
    }

    private static boolean isValidDomainName(String s) {
        if (s == null || s.length() < 4 || s.length() > 253 || !s.contains(".")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == ':';
            if (!ok) return false;
        }
        return true;
    }

    private static char asciiLower(byte b) {
        char c = (char) (b & 0xff);
        return (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
    }
}
