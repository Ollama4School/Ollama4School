package com.ollama4school;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class ScanAddressesTest {

    private static int ip(int a, int b, int c, int d) {
        return (a << 24) | (b << 16) | (c << 8) | d;
    }

    @Test public void slash24ScansOtherHostsOnly() {
        int self = ip(192, 168, 1, 50);
        List<Integer> out = ScanAddresses.forInterface(self, 24);
        assertEquals(253, out.size()); // .1-.254 without .50
        assertFalse(out.contains(self));
        assertFalse(out.contains(ip(192, 168, 1, 0)));
        assertFalse(out.contains(ip(192, 168, 1, 255)));
        assertEquals(ip(192, 168, 1, 1), (int) out.get(0));
    }

    @Test public void ownSlash24ComesFirstInALargerSubnet() {
        // /22 = 192.168.100.0 - 192.168.103.255, device in the third block
        int self = ip(192, 168, 102, 7);
        List<Integer> out = ScanAddresses.forInterface(self, 22);
        assertEquals(4 * 254 - 1 - 0, out.size()); // 4 blocks x 254 hosts, minus the device itself
        for (int i = 0; i < 253; i++) {
            assertEquals("own /24 first", ip(192, 168, 102, 0) >>> 8, out.get(i) >>> 8);
        }
        assertEquals(ip(192, 168, 100, 1), (int) out.get(253)); // then ascending
    }

    @Test public void noDuplicatesAndStaysInsideTheSubnet() {
        int self = ip(10, 0, 5, 9);
        List<Integer> out = ScanAddresses.forInterface(self, 21);
        Set<Integer> unique = new HashSet<>(out);
        assertEquals(out.size(), unique.size());
        int net = ip(10, 0, 0, 0);
        for (int a : out) assertEquals(net >>> 11, a >>> 11);
    }

    @Test public void hugeSubnetsAreCappedAtSlash20() {
        List<Integer> out = ScanAddresses.forInterface(ip(10, 1, 2, 3), 8);
        assertTrue(out.size() <= 4094);
        int net = ip(10, 1, 0, 0);
        for (int a : out) assertEquals(net >>> 12, a >>> 12);
    }

    @Test public void tinySubnetsAreRespected() {
        // /30: two usable hosts, one is the device
        List<Integer> out = ScanAddresses.forInterface(ip(192, 168, 1, 1), 30);
        assertEquals(1, out.size());
        assertEquals(ip(192, 168, 1, 2), (int) out.get(0));
    }
}
