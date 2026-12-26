// \Nealyen
package com.ktu.haberlesme.client;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.DeliveryPayload.Kind;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameChannel;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.SecureTextPayload;
import com.ktu.haberlesme.protocol.TextPayload;
import com.ktu.haberlesme.protocol.Transcript;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;

// Şifreli metni , "iletildi" onayını ve kimlikli hataları kontrol eder
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SecureTextTest {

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

    // Metin alıcıya aynen ulaşır , gönderene "iletildi" bilgisi döner
    @ParameterizedTest
    @EnumSource(Method.class)
    void metinUlasirVeOnayDoner(Method method) throws Exception {
        Recorder yagizRecorder = new Recorder();
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(recorder);
             TcpClient yagiz = new TcpClient(yagizRecorder)) {
            connectToRealServer(resul, "resul", registry, method);
            connectToRealServer(yagiz, "yagiz", registry, method);

            resul.sendText("yagiz", "Merhaba ığüşöç");
            assertEquals("MESAJ resul: Merhaba ığüşöç", yagizRecorder.next());
            assertEquals("İLETİLDİ yagiz: Merhaba ığüşöç", recorder.next());

            yagiz.sendText("resul", "Selam");
            assertEquals("MESAJ yagiz: Selam", recorder.next());
            assertEquals("İLETİLDİ resul: Selam", yagizRecorder.next());
        }
    }

    // Alıcı yoksa hangi metnin gitmediği bilinir , sonraki metin yine gider
    @Test
    void aliciYoksaHangiMetinOlduguBilinir() throws Exception {
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(recorder);
             TcpClient yagiz = new TcpClient(new Recorder())) {
            connectToRealServer(resul, "resul", registry, Method.ECDH);

            resul.sendText("yagiz", "erken");
            assertEquals("İLETİLMEDİ yagiz: erken RECIPIENT_NOT_AVAILABLE", recorder.next());

            connectToRealServer(yagiz, "yagiz", registry, Method.ECDH);
            resul.sendText("yagiz", "şimdi");
            assertEquals("İLETİLDİ yagiz: şimdi", recorder.next());
        }
    }

    // Sığmayan metin yollanmaz , bağlantı ve sıra numaraları bozulmaz
    @Test
    void cokUzunMetinBaglantiyiBozmaz() throws Exception {
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(recorder);
             TcpClient yagiz = new TcpClient(new Recorder())) {
            connectToRealServer(resul, "resul", registry, Method.ECDH);
            connectToRealServer(yagiz, "yagiz", registry, Method.ECDH);

            assertThrows(IOException.class, () -> resul.sendText("yagiz", "a".repeat(140_000)));
            resul.sendText("yagiz", "kısa");
            assertEquals("İLETİLDİ yagiz: kısa", recorder.next());
        }
    }

    // Sahte sunucuyla

    // Onay , gelen metnin UUID siyle yollanır
    @Test
    void onayGelenMetninKimliginiTasir() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            UUID id = UUID.randomUUID();
            server.sendText(id, "yagiz", "selam");

            assertEquals("MESAJ yagiz: selam", recorder.next());
            Frame reply = server.read();
            assertEquals(MessageType.DELIVERED, reply.type());
            assertEquals(new DeliveryPayload(Kind.TEXT, id), DeliveryPayload.decode(reply.payload()));
        }
    }

    // Aynı metin iki kez yollansa da onay ve hata kendi metnine bağlanır
    // Tanınmayan , mükerrer ve PDF türündeki onaylar yok sayılır
    @Test
    void onayVeHataDogruMetneBaglanir() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            client.sendText("yagiz", "bir");
            client.sendText("melih", "iki");
            UUID first = SecureTextPayload.decode(server.read().payload()).messageId();
            UUID second = SecureTextPayload.decode(server.read().payload()).messageId();

            server.sendDelivered(Kind.TEXT, UUID.randomUUID());
            server.sendDelivered(Kind.PDF, first);
            server.sendDelivered(Kind.TEXT, second);
            server.sendDelivered(Kind.TEXT, second);
            server.sendError("DELIVERY_TIMEOUT|TEXT|" + first);

            assertEquals("İLETİLDİ melih: iki", recorder.next());
            assertEquals("İLETİLMEDİ yagiz: bir DELIVERY_TIMEOUT", recorder.next());
        }
    }

    // Bilinen bir metne bağlanamayan hata kaybolmaz , PDF hatasının sadece kodu gösterilir
    @Test
    void digerHatalarGosterilir() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            server.sendError("INVALID_DELIVERY_ACK");
            server.sendError("FORWARD_FAILED|TEXT|bozuk");
            server.sendError("RECIPIENT_NOT_AVAILABLE|PDF|" + UUID.randomUUID());

            assertEquals("HATA INVALID_DELIVERY_ACK", recorder.next());
            assertEquals("HATA FORWARD_FAILED|TEXT|bozuk", recorder.next());
            assertEquals("HATA RECIPIENT_NOT_AVAILABLE", recorder.next());
        }
    }

    // Çözülemeyen metne onay verilmez , sohbet sürer
    @Test
    void cozulemeyenMetneOnayVerilmez() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            UUID id = UUID.randomUUID();
            server.write(new Frame(MessageType.FROM, new byte[5]));
            server.sendText(id, "yagiz", "devam");

            assertEquals("HATA BAD_FROM_FRAME", recorder.next());
            assertEquals("MESAJ yagiz: devam", recorder.next());
            assertEquals(id, DeliveryPayload.decode(server.read().payload()).id());
        }
    }

    // Gönderim takılıyken de gelen mesajlar okunur , onay okuma thread ini bekletmez
    @Test
    void gonderimTakiliykenMesajlarOkunur() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            // Sunucu okumuyor , tamponlar dolunca bu thread yazarken takılır
            AtomicInteger sent = new AtomicInteger();
            Thread sender = new Thread(() -> {
                try {
                    while (true) {
                        client.sendText("yagiz", "a".repeat(100_000));
                        sent.incrementAndGet();
                    }
                } catch (IOException e) {
                    // Test bitince bağlantı kapanır
                }
            });
            sender.start();
            int before;
            do {
                before = sent.get();
                Thread.sleep(500);
            } while (sent.get() == 0 || sent.get() != before);

            server.sendText(UUID.randomUUID(), "yagiz", "bir");
            server.sendText(UUID.randomUUID(), "yagiz", "iki");
            assertEquals("MESAJ yagiz: bir", recorder.next());
            assertEquals("MESAJ yagiz: iki", recorder.next());

            server.close();
            sender.join();
        }
    }

    // --- Yardımcılar ---

    // İstemciyi sahte sunucuya şifreli bağlar
    private TcpClient connect() throws IOException {
        TcpClient client = new TcpClient(recorder);
        client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH);
        return client;
    }

    private void connectToRealServer(TcpClient client, String id, ClientRegistry registry, Method method)
            throws Exception {
        Thread accept = new Thread(() -> {
            try {
                new Thread(new ClientHandler(listener.accept(), registry, true)).start();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        accept.start();
        client.connect("127.0.0.1", listener.getLocalPort(), id, method);
        accept.join();
        // Sunucu kaydı onaydan hemen sonra bitirir , bu cevap gelince alıcı kesin kayıtlıdır
        while (!client.isPdfSupported()) Thread.sleep(10);
    }

    // Tek istemcilik sahte sunucu , el sıkışmayı yapar , sonrasını test yönetir
    private class FakeServer implements AutoCloseable {
        private final CompletableFuture<SessionCrypto> ready = new CompletableFuture<>();
        private volatile Socket socket;
        private DataInputStream in;
        private DataOutputStream out;

        FakeServer() {
            new Thread(() -> {
                try {
                    ready.complete(accept());
                } catch (Exception e) {
                    ready.completeExceptionally(e);
                }
            }).start();
        }

        private SessionCrypto accept() throws Exception {
            socket = listener.accept();
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            Transcript transcript = new Transcript();
            Frame hello = FrameCodec.read(in);
            Frame welcome = new Frame(MessageType.WELCOME, hello.payload());
            FrameCodec.write(out, welcome);
            transcript.add(hello);
            transcript.add(welcome);
            transcript.add(FrameCodec.read(in));
            SessionKeys keys = KeyExchange.forMethod(Method.ECDH)
                    .establishServer(new FrameChannel(in, out, transcript));
            byte[] digest = transcript.digest();
            FrameCodec.read(in);        // istemcinin KEY_READY si
            FrameCodec.write(out, new Frame(MessageType.KEY_READY,
                    SessionCrypto.confirmTag(keys, Role.SERVER, digest)));

            SessionCrypto session = new SessionCrypto(keys, Role.SERVER);
            session.unprotect(FrameCodec.read(in));     // istemcinin CAPABILITIES i
            return session;
        }

        Frame read() throws Exception {
            return ready.get(5, TimeUnit.SECONDS).unprotect(FrameCodec.read(in));
        }

        void write(Frame frame) throws Exception {
            Frame secured = ready.get(5, TimeUnit.SECONDS).protect(frame);
            FrameCodec.write(out, secured);
        }

        void sendText(UUID id, String from, String text) throws Exception {
            write(new Frame(MessageType.FROM, new SecureTextPayload(id, new TextPayload(from, text)).encode()));
        }

        void sendDelivered(Kind kind, UUID id) throws Exception {
            write(new Frame(MessageType.DELIVERED, new DeliveryPayload(kind, id).encode()));
        }

        void sendError(String error) throws Exception {
            write(new Frame(MessageType.ERROR, error.getBytes(StandardCharsets.UTF_8)));
        }

        @Override
        public void close() throws IOException {
            if (socket != null) socket.close();
        }
    }

    // Olanları sırasıyla yazar
    private static class Recorder implements ClientListener {
        private final BlockingQueue<String> events = new LinkedBlockingQueue<>();

        String next() throws InterruptedException {
            return events.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void onMessage(String from, String text) {
            events.add("MESAJ " + from + ": " + text);
        }

        @Override
        public void onTextDelivered(String to, String text) {
            events.add("İLETİLDİ " + to + ": " + text);
        }

        @Override
        public void onTextFailed(String to, String text, String code) {
            events.add("İLETİLMEDİ " + to + ": " + text + " " + code);
        }

        @Override
        public void onServerError(String code) {
            events.add("HATA " + code);
        }

        @Override
        public void onDisconnected(String reason) {
        }
    }
}
