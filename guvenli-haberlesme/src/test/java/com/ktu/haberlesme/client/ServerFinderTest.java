// \Nealyen
package com.ktu.haberlesme.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;

import org.junit.jupiter.api.Test;

// Testler gerçek ağı taramaz , sadece adres hesabını ve bu bilgisayarı dener
class ServerFinderTest {

    // iPhone internet paylaşımı 14 adreslik küçük bir ağdır
    @Test
    void telefonAgindaKendisiDisindaButunAdresler() throws Exception {
        List<String> addresses = ServerFinder.neighbours(InetAddress.getByName("172.20.10.5"), 28);

        assertEquals(13, addresses.size());
        assertEquals("172.20.10.1", addresses.getFirst());
        assertEquals("172.20.10.14", addresses.getLast());
        assertFalse(addresses.contains("172.20.10.5"));
    }

    @Test
    void evAgindaSonBolumDegisir() throws Exception {
        List<String> addresses = ServerFinder.neighbours(InetAddress.getByName("192.168.1.20"), 24);

        assertEquals(253, addresses.size());
        assertEquals("192.168.1.1", addresses.getFirst());
        assertEquals("192.168.1.254", addresses.getLast());
    }

    // 65 bin adreslik ağda sadece yakındaki adresler denenir
    @Test
    void buyukAgdaAramaSinirli() throws Exception {
        List<String> addresses = ServerFinder.neighbours(InetAddress.getByName("10.5.7.9"), 16);

        assertEquals(253, addresses.size());
        assertTrue(addresses.stream().allMatch(address -> address.startsWith("10.5.7.")));
    }

    @Test
    void ilkOnceBuBilgisayarDenenir() throws Exception {
        assertEquals("127.0.0.1", ServerFinder.localAddresses().iterator().next());
    }

    @Test
    void acikPortBulunurKapaliPortBulunmaz() throws Exception {
        int port;
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            port = server.getLocalPort();
            assertEquals(List.of("127.0.0.1"), ServerFinder.tryAll(List.of("127.0.0.1"), port));
        }
        assertEquals(List.of(), ServerFinder.tryAll(List.of("127.0.0.1"), port));
    }
}
