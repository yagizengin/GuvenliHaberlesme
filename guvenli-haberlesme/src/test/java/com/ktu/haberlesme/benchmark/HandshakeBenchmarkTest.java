package com.ktu.haberlesme.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ProtocolException;
import java.net.ServerSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import com.ktu.haberlesme.benchmark.HandshakeBenchmark.Measurement;
import com.ktu.haberlesme.crypto.KeyExchange;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Sample;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;

/** Olcumu gercek sunucu koduna karsi yerel soketle dener. Sure degerleri sinanmaz. */
@Timeout(20)
class HandshakeBenchmarkTest {
    private static final String HOST = InetAddress.getLoopbackAddress().getHostAddress();

    private ExecutorService threads;
    private ServerSocket listener;

    @BeforeEach
    void open() throws IOException {
        threads = Executors.newCachedThreadPool();
        listener = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void close() throws IOException {
        listener.close();
        threads.shutdownNow();
    }

    /**
     * KEY_START 7, iki KEY_READY 44 bayt. Anahtar cerceveleri 6 bayt baslikla:
     * RSA 300 + 262, ECDH 97 + 97, ML-KEM 1212 + 1094. DH acik anahtari 554-557
     * bayt arasinda degistigi icin toplam da bir araliktadir.
     */
    @ParameterizedTest
    @CsvSource({"RSA_2048,613,613", "DH_2048,1171,1177", "ECDH,245,245", "ML_KEM_768,2357,2357"})
    void countsHandshakeBytesInBothDirections(Method method, long min, long max) throws Exception {
        Future<Integer> clientPort = serveOnce(true);
        Measurement measurement = HandshakeBenchmark.measure(HOST, listener.getLocalPort(), method);

        long bytes = measurement.sample().applicationBytes();
        assertTrue(bytes >= min && bytes <= max, "bytes: " + bytes);
        assertEquals(method, measurement.sample().method());
        assertEquals(clientPort.get(10, TimeUnit.SECONDS), measurement.clientPort());
    }

    @Test
    void plainServerIsReported() {
        serveOnce(false);
        ProtocolException failure = assertThrows(ProtocolException.class,
            () -> HandshakeBenchmark.measure(HOST, listener.getLocalPort(), Method.ECDH));
        assertEquals("MODE_MISMATCH", failure.getMessage());
    }

    @Test
    void csvRowFollowsHeaderOrder() {
        assertEquals("yontem,deneme,istemci_portu,istemci_uretim_ns,el_sikisma_ns,uygulama_bayt",
            HandshakeBenchmark.CSV_HEADER);
        Measurement measurement = new Measurement(50123, new Sample(Method.ECDH, 1500, 2500000, 245));
        assertEquals("ECDH,7,50123,1500,2500000,245", HandshakeBenchmark.csvRow(7, measurement));
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void bothSidesReportGenerationOnce(Method method) throws Exception {
        BlockingQueue<byte[]> toServer = new LinkedBlockingQueue<>();
        BlockingQueue<byte[]> toClient = new LinkedBlockingQueue<>();
        QueueChannel server = new QueueChannel(toServer, toClient, new AtomicInteger());
        QueueChannel client = new QueueChannel(toClient, toServer, new AtomicInteger());

        KeyExchange exchange = KeyExchange.forMethod(method);
        Future<?> serverSide = threads.submit(() -> exchange.establishServer(server));
        exchange.establishClient(client);
        serverSide.get(10, TimeUnit.SECONDS);

        assertEquals(1, server.reports().get());
        assertEquals(1, client.reports().get());
    }

    /** Tek baglantiyi gercek sunucu koduna verir, istemcinin portunu dondurur. */
    private Future<Integer> serveOnce(boolean secure) {
        return threads.submit(() -> {
            var socket = listener.accept();
            int port = socket.getPort();
            threads.submit(new ClientHandler(socket, new ClientRegistry(), secure));
            return port;
        });
    }

    private record QueueChannel(BlockingQueue<byte[]> in, BlockingQueue<byte[]> out,
            AtomicInteger reports) implements KeyExchange.Channel {
        @Override
        public void send(KeyExchange.Step step, byte[] payload) {
            out.add(payload);
        }

        @Override
        public byte[] receive(KeyExchange.Step expected) throws IOException {
            try {
                return in.take();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }

        @Override
        public void keyGenerated(long nanos) {
            reports.incrementAndGet();
        }
    }
}
