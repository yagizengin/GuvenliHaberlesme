// \Nealyen
package com.ktu.haberlesme.client;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ProtocolException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.ktu.haberlesme.crypto.KeyExchange;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.crypto.SessionCrypto.Role;
import com.ktu.haberlesme.crypto.SessionKeys;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameChannel;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.Transcript;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;

// TcpClient ın şifreli bağlanmasını kontrol eder
// El sıkışmanın kendi hataları SecureHandshakeTest te deneniyor
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SecureConnectTest {

    private ServerSocket listener;
    private final Recorder recorder = new Recorder();

    @BeforeEach
    void sunucuyuAc() throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void sunucuyuKapat() throws IOException {
        listener.close();
    }

    // Yağız ın gerçek sunucu koduyla

    // PDF desteği şifreli sorulur ve cevabı şifreli gelir , true olması iki yönün de çalıştığını gösterir
    @ParameterizedTest
    @EnumSource(Method.class)
    void dortYontemleSifreliBaglanir(Method method) throws Exception {
        startRealServer(new ClientRegistry(), true);
        try (TcpClient client = new TcpClient(recorder)) {
            client.connect("127.0.0.1", listener.getLocalPort(), "resul", method);

            while (!client.isPdfSupported()) Thread.sleep(10);
            assertEquals("resul", client.getClientId());
            assertTrue(recorder.errors.isEmpty());
        }
        assertEquals("ÇIKIŞ", recorder.nextDisconnect());
    }

    // Çıkış sunucuya ulaşınca kimlik boşa çıkar , aynı istemci aynı kimlikle yeniden bağlanır
    @Test
    void cikisSonrasiAyniKimlikleBaglanir() throws Exception {
        ClientRegistry registry = new ClientRegistry();
        TcpClient client = new TcpClient(recorder);
        for (int i = 0; i < 2; i++) {
            Thread server = startRealServer(registry, true);
            client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH);
            while (!client.isPdfSupported()) Thread.sleep(10);
            client.disconnect();
            assertEquals("ÇIKIŞ", recorder.nextDisconnect());
            server.join();
        }
        assertTrue(recorder.errors.isEmpty());
    }

    // Şifresiz sunucuda hata kodu görülür , bağlantı şifresiz olarak sürmez
    @Test
    void sifresizSunucuReddedilir() throws Exception {
        startRealServer(new ClientRegistry(), false);
        TcpClient client = new TcpClient(recorder);

        ProtocolException e = assertThrows(ProtocolException.class,
                () -> client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.RSA_2048));

        assertEquals("MODE_MISMATCH", e.getMessage());
        assertFalse(client.isConnected());
    }

    // Sahte sunucuyla

    // Sunucu WELCOME dan sonra susarsa süre dolunca bağlantı kapanır
    @Test
    void sureDoluncaBaglantiKapanir() throws Exception {
        TcpClient client = new TcpClient(recorder);
        try (FakeServer server = new FakeServer(false)) {
            assertThrows(SocketTimeoutException.class,
                    () -> client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH, 300));
            assertFalse(client.isConnected());
        }
    }

    // Süre sadece bağlanırken geçerlidir , kurulan bağlantı sonradan kapanmaz
    @Test
    void sureKurulanBaglantiyiKapatmaz() throws Exception {
        try (FakeServer server = new FakeServer(true);
             TcpClient client = new TcpClient(recorder)) {
            client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH, 2000);
            Thread.sleep(2300);

            assertTrue(client.isConnected());
            server.write(server.crypto().protect(error("SONRA")));
            assertEquals("SONRA", recorder.nextError());
        }
    }

    // Sunucu KEY_READY nin hemen ardından yollarsa çerçeve kaybolmaz
    // İstemcinin ilk şifreli çerçevesi ve çıkışı da sunucuda açılır
    @Test
    void onayinArdindanGelenCerceveKaybolmaz() throws Exception {
        try (FakeServer server = new FakeServer(true, error("HEMEN"))) {
            TcpClient client = new TcpClient(recorder);
            client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH);
            assertEquals("HEMEN", recorder.nextError());

            Frame first = server.crypto().unprotect(server.read());
            assertEquals(MessageType.CAPABILITIES, first.type());
            assertArrayEquals(new byte[] { 1 }, first.payload());

            client.disconnect();
            Frame quit = server.crypto().unprotect(server.read());
            assertEquals(MessageType.QUIT, quit.type());
            assertEquals(0, quit.payload().length);
            assertNull(server.read());
        }
    }

    // Yolda bir biti değişen kayıt gösterilmez , bağlantı kapanır
    @Test
    void degistirilmisKayitBaglantiyiKapatir() throws Exception {
        try (FakeServer server = new FakeServer(true)) {
            TcpClient client = new TcpClient(recorder);
            client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH);

            Frame changed = server.crypto().protect(error("GIZLI"));
            changed.payload()[30] ^= 1;
            server.write(changed);

            assertTrue(recorder.nextDisconnect().contains("INVALID_SECURE_RECORD"));
            assertFalse(client.isConnected());
            assertTrue(recorder.errors.isEmpty());
        }
    }

    // Şifreli bağlantıda açık gelen çerçeve de kabul edilmez
    @Test
    void acikGelenCerceveReddedilir() throws Exception {
        try (FakeServer server = new FakeServer(true)) {
            TcpClient client = new TcpClient(recorder);
            client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH);

            server.write(error("ACIK"));

            assertTrue(recorder.nextDisconnect().contains("INVALID_SECURE_RECORD"));
            assertTrue(recorder.errors.isEmpty());
        }
    }

    // --- Yardımcılar ---

    private static Frame error(String code) {
        return new Frame(MessageType.ERROR, code.getBytes(StandardCharsets.UTF_8));
    }

    // Tek istemciyi Yağız ın sunucu koduna verir , istemci ayrılınca thread biter
    private Thread startRealServer(ClientRegistry registry, boolean secure) {
        Thread server = new Thread(() -> {
            try {
                new ClientHandler(listener.accept(), registry, secure).run();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        server.start();
        return server;
    }

    // Tek istemcilik sahte sunucu , handshake false ise WELCOME dan sonra susar
    private class FakeServer implements AutoCloseable {
        private final CompletableFuture<SessionCrypto> ready = new CompletableFuture<>();
        private volatile Socket socket;
        private DataInputStream in;
        private DataOutputStream out;

        FakeServer(boolean handshake, Frame... afterReady) {
            new Thread(() -> {
                try {
                    accept(handshake, afterReady);
                } catch (Exception e) {
                    ready.completeExceptionally(e);
                }
            }).start();
        }

        private void accept(boolean handshake, Frame... afterReady) throws Exception {
            socket = listener.accept();
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            Transcript transcript = new Transcript();
            Frame hello = read();
            Frame welcome = new Frame(MessageType.WELCOME, hello.payload());
            write(welcome);
            if (!handshake) return;

            transcript.add(hello);
            transcript.add(welcome);
            transcript.add(read());
            SessionKeys keys = KeyExchange.forMethod(Method.ECDH)
                    .establishServer(new FrameChannel(in, out, transcript));
            byte[] digest = transcript.digest();
            assertArrayEquals(SessionCrypto.confirmTag(keys, Role.CLIENT, digest), read().payload());

            SessionCrypto session = new SessionCrypto(keys, Role.SERVER);
            write(new Frame(MessageType.KEY_READY, SessionCrypto.confirmTag(keys, Role.SERVER, digest)));
            for (Frame frame : afterReady) write(session.protect(frame));
            ready.complete(session);
        }

        SessionCrypto crypto() throws Exception {
            return ready.get(5, TimeUnit.SECONDS);
        }

        Frame read() throws IOException {
            return FrameCodec.read(in);
        }

        void write(Frame frame) throws IOException {
            FrameCodec.write(out, frame);
        }

        @Override
        public void close() throws IOException {
            if (socket != null) socket.close();
        }
    }

    // Gelen hataları ve bağlantının neden kapandığını saklar
    private static class Recorder implements ClientListener {
        private final BlockingQueue<String> errors = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> disconnects = new LinkedBlockingQueue<>();

        String nextError() throws InterruptedException {
            return errors.poll(5, TimeUnit.SECONDS);
        }

        String nextDisconnect() throws InterruptedException {
            return disconnects.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void onMessage(String from, String text) {
        }

        @Override
        public void onServerError(String code) {
            errors.add(code);
        }

        @Override
        public void onDisconnected(String reason) {
            disconnects.add(reason == null ? "ÇIKIŞ" : reason);
        }
    }
}
