// \Nealyen
package com.ktu.haberlesme.client;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

// Sunucuyu yerel ağda arar , adresleri dener ve portu açık olanları döndürür
final class ServerFinder {

    private static final String THIS_COMPUTER = "127.0.0.1";
    private static final int TIMEOUT_MILLIS = 1500;         // cevap vermeyen adres en fazla bu kadar beklenir
    private static final int MAX_PARALLEL = 256;            // aynı anda denenen adres sayısı
    private static final int SMALLEST_PREFIX = 24;          // büyük ağda sadece yakındaki 254 adres denenir

    private ServerFinder() {}

    // Bulunan adresleri döndürür , bulunamazsa liste boş olur. Birkaç saniye sürebilir
    static List<String> find(int port) throws SocketException, InterruptedException {
        return tryAll(localAddresses(), port);
    }

    // Denenecek adresler: bu bilgisayar ve bağlı olunan yerel ağlar
    static Set<String> localAddresses() throws SocketException {
        Set<String> addresses = new LinkedHashSet<>();      // aynı adres iki kez denenmez
        addresses.add(THIS_COMPUTER);
        for (NetworkInterface card : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            // Kapalı kart ve VPN gibi bağlantılar atlanır
            if (!card.isUp() || card.isLoopback() || card.isPointToPoint()) continue;
            for (InterfaceAddress own : card.getInterfaceAddresses()) {
                // Sadece yerel ağ adresleri: 10.x , 172.16-31.x , 192.168.x
                if (own.getAddress() instanceof Inet4Address && own.getAddress().isSiteLocalAddress()) {
                    addresses.addAll(neighbours(own.getAddress(), own.getNetworkPrefixLength()));
                }
            }
        }
        return addresses;
    }

    // Aynı ağdaki diğer adresler , prefix ağın büyüklüğüdür (24 = 254 adres , 28 = 14 adres)
    static List<String> neighbours(InetAddress own, int prefix) {
        int ip = ByteBuffer.wrap(own.getAddress()).getInt();
        int hostBits = 32 - Math.max(prefix, SMALLEST_PREFIX);
        int network = ip >> hostBits << hostBits;
        int last = (1 << hostBits) - 1;

        List<String> addresses = new ArrayList<>();
        for (int i = 1; i < last; i++) {                    // ilk ve son adres bilgisayara verilmez
            int address = network + i;
            if (address != ip) addresses.add(toText(address));
        }
        return addresses;
    }

    private static String toText(int ip) {
        return (ip >>> 24) + "." + (ip >>> 16 & 255) + "." + (ip >>> 8 & 255) + "." + (ip & 255);
    }

    // Adresleri aynı anda dener , bağlanabildiklerini sırasıyla döndürür
    static List<String> tryAll(Collection<String> addresses, int port) throws InterruptedException {
        ExecutorService threads = Executors.newFixedThreadPool(MAX_PARALLEL, Thread.ofVirtual().factory());
        try {
            Map<String, Future<Boolean>> results = new LinkedHashMap<>();
            for (String address : addresses) {
                results.put(address, threads.submit(() -> isOpen(address, port)));
            }
            List<String> found = new ArrayList<>();
            for (Map.Entry<String, Future<Boolean>> result : results.entrySet()) {
                if (result.getValue().get()) found.add(result.getKey());
            }
            return found;
        } catch (ExecutionException e) {
            throw new IllegalStateException("Ağ araması yapılamadı", e.getCause());
        } finally {
            threads.shutdownNow();
        }
    }

    // Bağlanıp hemen kapatır , sunucuya hiçbir şey yollamaz
    private static boolean isOpen(String address, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), TIMEOUT_MILLIS);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
