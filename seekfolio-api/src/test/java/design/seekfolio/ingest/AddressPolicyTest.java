package design.seekfolio.ingest;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class AddressPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "127.0.0.1", "127.255.255.254", "169.254.169.254", "169.254.0.1", "10.0.0.1", "10.255.255.255",
            "192.168.0.1", "192.168.255.255", "172.16.0.1", "172.31.255.255", "100.64.0.1", "100.127.255.255",
            "0.0.0.0", "0.1.2.3", "224.0.0.1", "239.255.255.255", "240.0.0.1", "255.255.255.255",
            "192.0.0.8", "198.18.0.1", "198.19.255.255",
            "::1", "::", "fe80::1", "febf::1", "fec0::1", "fc00::1", "fd12:3456:789a::1", "ff02::1",
            "::ffff:127.0.0.1", "::ffff:10.1.2.3", "::ffff:169.254.169.254", "::ffff:192.168.1.1",
            "::7f00:1", "64:ff9b::7f00:1", "64:ff9b::a9fe:a9fe"})
    void refusesAddressesThatReachInsideOrNowhere(String literal) throws UnknownHostException {
        assertThat(AddressPolicy.isPublic(InetAddress.getByName(literal))).as(literal).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "::ffff:7f00:1", "::ffff:a00:1", "::ffff:a9fe:a9fe", "::ffff:c0a8:101", "::7f00:1"})
    void refusesIpv4MappedAndCompatibleFormsKeptAsIpv6(String literal) throws UnknownHostException {
        // Built as a genuine Inet6Address, whatever InetAddress.getByName would have turned it into.
        byte[] bytes = InetAddress.getByName(literal).getAddress();
        byte[] sixteen = new byte[16];
        if (bytes.length == 16) {
            sixteen = bytes;
        } else {
            sixteen[10] = (byte) 0xff;
            sixteen[11] = (byte) 0xff;
            System.arraycopy(bytes, 0, sixteen, 12, 4);
        }
        InetAddress address = Inet6Address.getByAddress(null, sixteen, -1);
        assertThat(AddressPolicy.isPublic(address)).as(literal).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "93.184.216.34", "8.8.8.8", "1.1.1.1", "172.15.255.255", "172.32.0.1", "100.63.255.255",
            "100.128.0.1", "198.17.255.255", "198.20.0.1", "223.255.255.255", "169.253.1.1", "192.169.0.1",
            "2606:2800:220:1:248:1893:25c8:1946", "2a00:1450:4001:81b::200e", "::ffff:8.8.8.8", "64:ff9b::808:808"})
    void allowsPublicAddresses(String literal) throws UnknownHostException {
        assertThat(AddressPolicy.isPublic(InetAddress.getByName(literal))).as(literal).isTrue();
    }
}
