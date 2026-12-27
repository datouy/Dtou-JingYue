package com.dtou.nonroot;

/** Builds a complete IPv4/UDP packet for a DNS answer injected back into the TUN device. */
public final class UdpResponse {

    private UdpResponse() {
    }

    public static byte[] build(int sourceIp, int destinationIp, int sourcePort,
                               int destinationPort, byte[] payload, int ipId) {
        int udpLength = 8 + payload.length;
        int totalLength = 20 + udpLength;
        byte[] packet = new byte[totalLength];

        packet[0] = 0x45;
        packet[1] = 0;
        putU16(packet, 2, totalLength);
        putU16(packet, 4, ipId & 0xffff);
        putU16(packet, 6, 0x4000);
        packet[8] = 64;
        packet[9] = 17;
        putI32(packet, 12, sourceIp);
        putI32(packet, 16, destinationIp);
        putU16(packet, 10, checksum(packet, 0, 20));

        int udpOffset = 20;
        putU16(packet, udpOffset, sourcePort);
        putU16(packet, udpOffset + 2, destinationPort);
        putU16(packet, udpOffset + 4, udpLength);
        putU16(packet, udpOffset + 6, 0);
        System.arraycopy(payload, 0, packet, udpOffset + 8, payload.length);
        int checksum = udpChecksum(sourceIp, destinationIp, packet, udpOffset, udpLength);
        putU16(packet, udpOffset + 6, checksum == 0 ? 0xffff : checksum);
        return packet;
    }

    private static int checksum(byte[] data, int offset, int length) {
        long sum = sum(data, offset, length);
        while ((sum >>> 16) != 0) sum = (sum & 0xffff) + (sum >>> 16);
        return (int) (~sum) & 0xffff;
    }

    private static int udpChecksum(int sourceIp, int destinationIp, byte[] data,
                                   int offset, int udpLength) {
        long sum = 0;
        sum += (sourceIp >>> 16) & 0xffff;
        sum += sourceIp & 0xffff;
        sum += (destinationIp >>> 16) & 0xffff;
        sum += destinationIp & 0xffff;
        sum += 17;
        sum += udpLength;
        sum += sum(data, offset, udpLength);
        while ((sum >>> 16) != 0) sum = (sum & 0xffff) + (sum >>> 16);
        return (int) (~sum) & 0xffff;
    }

    private static long sum(byte[] data, int offset, int length) {
        long sum = 0;
        int end = offset + length;
        int i = offset;
        while (i + 1 < end) {
            sum += ((data[i] & 0xff) << 8) | (data[i + 1] & 0xff);
            i += 2;
        }
        if (i < end) sum += (data[i] & 0xff) << 8;
        return sum;
    }

    private static void putU16(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >>> 8) & 0xff);
        data[offset + 1] = (byte) (value & 0xff);
    }

    private static void putI32(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >>> 24) & 0xff);
        data[offset + 1] = (byte) ((value >>> 16) & 0xff);
        data[offset + 2] = (byte) ((value >>> 8) & 0xff);
        data[offset + 3] = (byte) (value & 0xff);
    }
}
