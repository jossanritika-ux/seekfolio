package design.seekfolio.ingest;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/**
 * Which addresses the crawler may connect to: public ones only. Everything that reaches a
 * private network, the host itself or a cloud metadata service is refused, including IPv6
 * forms that carry an IPv4 address.
 */
final class AddressPolicy {

    private AddressPolicy() {
    }

    static boolean isPublic(InetAddress address) {
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address || b.length == 4) {
            return isPublicV4(b[0] & 0xff, b[1] & 0xff, b[2] & 0xff);
        }
        if (!(address instanceof Inet6Address) || b.length != 16) {
            return false;
        }
        if (zeros(b, 0, 10) && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
            return isPublicV4(b[12] & 0xff, b[13] & 0xff, b[14] & 0xff); // ::ffff:a.b.c.d
        }
        if (zeros(b, 0, 12)) {
            return false; // ::, ::1 and IPv4-compatible ::a.b.c.d
        }
        if ((b[0] & 0xff) == 0x00 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b
                && zeros(b, 4, 12)) {
            return isPublicV4(b[12] & 0xff, b[13] & 0xff, b[14] & 0xff); // NAT64 64:ff9b::a.b.c.d
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        if (first == 0xff) {
            return false; // multicast
        }
        if (first == 0xfe && (second & 0xc0) == 0x80) {
            return false; // link-local fe80::/10
        }
        if (first == 0xfe && (second & 0xc0) == 0xc0) {
            return false; // site-local fec0::/10 (deprecated, still private in intent)
        }
        return (first & 0xfe) != 0xfc; // unique local fc00::/7
    }

    private static boolean zeros(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPublicV4(int a, int b, int c) {
        return !(a == 0                                  // "this network", unspecified
                || a == 10                               // private
                || a == 100 && (b & 0xc0) == 64          // CGNAT 100.64/10
                || a == 127                              // loopback
                || a == 169 && b == 254                  // link-local, cloud metadata
                || a == 172 && (b & 0xf0) == 16          // private 172.16/12
                || a == 192 && b == 0 && c == 0          // IETF protocol assignments
                || a == 192 && b == 168                  // private
                || a == 198 && (b & 0xfe) == 18          // benchmarking 198.18/15
                || a >= 224);                            // multicast, reserved, broadcast
    }
}
