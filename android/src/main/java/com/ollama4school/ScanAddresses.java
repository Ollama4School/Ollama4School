package com.ollama4school;

import java.util.ArrayList;
import java.util.List;

/** Which host addresses to probe for a device address on a subnet (pure logic, unit tested). */
final class ScanAddresses {

    /** Never scan more than a /20 (4,094 hosts), however big the Wi-Fi subnet is. */
    static final int MIN_PREFIX = 20;

    private ScanAddresses() { }

    /**
     * The hosts of the subnet that {@code ip}/{@code prefixLength} belongs to, except the device
     * itself. The device's own /24 comes first (that is where the PCs almost always are), then the
     * remaining /24 blocks in ascending order. Network and broadcast addresses are left out.
     * Addresses are IPv4 as unsigned-32-bit ints.
     */
    static List<Integer> forInterface(int ip, int prefixLength) {
        int prefix = Math.max(MIN_PREFIX, Math.min(30, prefixLength));
        int mask = 0xFFFFFFFF << (32 - prefix);
        int net = ip & mask;
        int bcast = net | ~mask;
        int own24 = ip & 0xFFFFFF00;

        List<Integer> out = new ArrayList<>();
        add(out, Math.max(own24 + 1, net + 1), Math.min(own24 + 254, bcast - 1), ip);
        for (int base = net; base <= bcast && base >= net; base += 256) {
            if (base != own24) add(out, Math.max(base + 1, net + 1), Math.min(base + 254, bcast - 1), ip);
        }
        return out;
    }

    private static void add(List<Integer> out, int from, int to, int self) {
        for (int a = from; a <= to; a++) if (a != self) out.add(a);
    }
}
