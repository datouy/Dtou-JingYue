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
        if (data == null || data.length == 0) return new PeekResult(null, null, null, new byte[0]);
        String sni = extractSni(data);
        String[] http = extractHttp(data);
        return new PeekResult(sni, http[0], http[1], data);
    }

    /** 仅解析已有字节中的 SNI（不阻塞读流）。 */
    public static String extractSni(byte[] d) {
        try {
            if (d == null || d.length < 9 || d[0] != 0x16 || (d[1] & 0xff) < 0x03) return null;
            int recordLen = ((d[3] & 0xff) << 8) | (d[4] & 0xff);
            int recordEnd = Math.min(d.length, 5 + recordLen);
            int pos = 5;
            while (pos + 4 <= recordEnd) {
                int type = d[pos] & 0xff;
                int hlen = ((d[pos + 1] & 0xff) << 16) | ((d[pos + 2] & 0xff) << 8) | (d[pos + 3] & 0xff);
                if (type == 1) {
                    int end = Math.min(recordEnd, pos + 4 + hlen);
                    return parseClientHelloBody(d, pos + 4, end);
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
                        if (isValidDomainName(name)) return name;
                    }
                    q += nameLen;
                }
            }
            p += extDataLen;
        }
        return null;
    }

    private static String[] extractHttp(byte[] d) {
        try {
            if (d.length < 5) return new String[]{null, null};
            int limit = Math.min(d.length, 16384);
            String head = new String(d, 0, limit, StandardCharsets.ISO_8859_1);
            int firstEnd = head.indexOf("\r\n");
            if (firstEnd < 0) return new String[]{null, null};
            String firstLine = head.substring(0, firstEnd);
            String[] parts = firstLine.split(" ");
            String path = parts.length >= 2 ? parts[1] : null;
            String host = null;
            int p = firstEnd + 2;
            while (p < head.length()) {
                int nl = head.indexOf("\r\n", p);
                if (nl <= p) break;
                String line = head.substring(p, nl);
                p = nl + 2;
                if (line.toLowerCase(Locale.ROOT).startsWith("host:")) {
                    host = line.substring(5).trim();
                    break;
                }
            }
            if (host != null && !host.isEmpty()) {
                host = host.toLowerCase(Locale.ROOT);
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
}
