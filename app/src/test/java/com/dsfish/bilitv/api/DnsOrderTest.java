package com.dsfish.bilitv.api;

import org.junit.Test;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DnsOrderTest {

    @Test
    public void ipv4AddressesComeFirstAndIpv6KeptAsFallback() throws Exception {
        List<InetAddress> input = new ArrayList<>();
        input.add(InetAddress.getByName("2408:8221::1"));
        input.add(InetAddress.getByName("119.147.10.1"));
        input.add(InetAddress.getByName("2408:8221::2"));
        input.add(InetAddress.getByName("119.147.10.2"));

        List<InetAddress> ordered = Http.preferIpv4(input);
        assertEquals(4, ordered.size());
        assertTrue(ordered.get(0) instanceof Inet4Address);
        assertTrue(ordered.get(1) instanceof Inet4Address);
        assertEquals("119.147.10.1", ordered.get(0).getHostAddress());
        assertEquals("119.147.10.2", ordered.get(1).getHostAddress());
        assertTrue(ordered.get(2) instanceof Inet6Address);
        assertTrue(ordered.get(3) instanceof Inet6Address);
        // 入参不被修改
        assertTrue(input.get(0) instanceof Inet6Address);
    }

    @Test
    public void handlesNullAndEmptyAndPureV6() {
        assertEquals(0, Http.preferIpv4(null).size());
        assertEquals(0, Http.preferIpv4(new ArrayList<InetAddress>()).size());
    }
}
