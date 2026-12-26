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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.ktu.haberlesme.crypto.KeyExchange;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.crypto.SessionCrypto.Role;
import com.ktu.haberlesme.crypto.SessionKeys;
import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.DeliveryPayload.Kind;
import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameChannel;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.SecureTextPayload;
import com.ktu.haberlesme.protocol.TextPayload;
import com.ktu.haberlesme.protocol.Transcript;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;

// Şifreli PDF i , "iletildi" onayını ve hatanın doğru PDF e bağlanmasını kontrol eder
// Bütün dosyalar testin geçici klasöründe kalır
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SecurePdfTest {

    @TempDir
    Path root;

    private Path folder;                    // gelen PDF lerin kaydedildiği yer
    private ServerSocket listener;
    private String oldServerFolder;
    private final Recorder recorder = new Recorder();

    @BeforeEach
    void hazirla() throws IOException {
        folder = root.resolve("gelen-pdf");
        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        // Güvenli sunucu PDF in bir kopyasını saklar , testte gerçek klasöre yazmasın
        oldServerFolder = System.setProperty("pdf.directory", root.resolve("sunucu").toString());
    }

    @AfterEach
    void kapat() throws IOException {
        if (oldServerFolder == null) System.clearProperty("pdf.directory");
        else System.setProperty("pdf.directory", oldServerFolder);
        listener.close();
    }

    // Yağız ın gerçek sunucu koduyla

    // PDF alıcıda aynen kaydedilir , gönderene "iletildi" bilgisi döner
    @ParameterizedTest
    @EnumSource(Method.class)
    void pdfUlasirVeOnayDoner(Method method) throws Exception {
        Path file = pdf("ödev raporu.pdf", 200_000);
        Recorder yagizRecorder = new Recorder();
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(recorder, root.resolve("resul"));
             TcpClient yagiz = new TcpClient(yagizRecorder, folder)) {
            connectToRealServer(resul, "resul", registry, method);
            connectToRealServer(yagiz, "yagiz", registry, method);

            resul.sendPdf("yagiz", file);

            assertEquals("GELDİ resul: ödev raporu.pdf", yagizRecorder.next());
            assertEquals("İLETİLDİ yagiz: ödev raporu.pdf", recorder.next());
            assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(folder.resolve("ödev raporu.pdf")));
        }
    }

    // Alıcı yoksa hangi PDF in gitmediği bilinir , sonraki metin yine gider
    @Test
    void aliciYoksaHangiPdfOlduguBilinir() throws Exception {
        Path file = pdf("rapor.pdf", 100);
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(recorder, folder)) {
            connectToRealServer(resul, "resul", registry, Method.ECDH);
            try {
                resul.sendPdf("yagiz", file);
            } catch (ProtocolException e) {
                // Hata dosya bitmeden geldiyse gönderim de durur
            }
            assertEquals("İLETİLMEDİ yagiz: rapor.pdf RECIPIENT_NOT_AVAILABLE", recorder.next());

            resul.sendText("yagiz", "devam");
            assertEquals("METİN İLETİLMEDİ RECIPIENT_NOT_AVAILABLE", recorder.next());
        }
    }

    // İki taraf aynı anda büyük PDF yollarken birbirini kilitlemez
    @Test
    void ikiTarafAyniAndaPdfYollar() throws Exception {
        Path first = pdf("resulden.pdf", 5_000_000);
        Path second = pdf("yagizdan.pdf", 5_000_000);
        Recorder yagizRecorder = new Recorder();
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(recorder, root.resolve("resul"));
             TcpClient yagiz = new TcpClient(yagizRecorder, folder)) {
            connectToRealServer(resul, "resul", registry, Method.ECDH);
            connectToRealServer(yagiz, "yagiz", registry, Method.ECDH);

            CompletableFuture<Void> sending = sendInBackground(resul, "yagiz", first);
            yagiz.sendPdf("resul", second);
            sending.get();

            // Gelen PDF ile giden PDF in onayı herhangi bir sırayla gelebilir
            for (Recorder r : new Recorder[] { recorder, yagizRecorder }) {
                String both = r.next() + r.next();
                assertTrue(both.contains("GELDİ") && both.contains("İLETİLDİ"), both);
            }
        }
    }

    // Sahte sunucuyla

    // Onay kayıttan sonra , gelen PDF in UUID siyle yollanır
    @Test
    void onayGelenPdfinKimliginiTasir() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            UUID id = UUID.randomUUID();
            byte[] content = content(100);
            server.sendPdf(id, "rapor.pdf", content, sha256(content));

            assertEquals("GELDİ yagiz: rapor.pdf", recorder.next());
            Frame reply = server.read();
            assertEquals(MessageType.DELIVERED, reply.type());
            assertEquals(new DeliveryPayload(Kind.PDF, id), DeliveryPayload.decode(reply.payload()));
        }
    }

    // Bozuk gelen ya da kaydedilemeyen PDF e onay verilmez , ilk onay sonraki metninkidir
    @Test
    void kaydedilmeyenPdfeOnayVerilmez() throws Exception {
        Files.write(folder, new byte[1]);       // klasörün yerinde dosya var , kayıt yapılamaz
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            byte[] content = content(100);
            server.sendPdf(UUID.randomUUID(), "bozuk.pdf", content, new byte[32]);
            server.sendPdf(UUID.randomUUID(), "yersiz.pdf", content, sha256(content));
            UUID textId = UUID.randomUUID();
            server.write(new Frame(MessageType.FROM,
                    new SecureTextPayload(textId, new TextPayload("yagiz", "devam")).encode()));

            assertEquals("ALINAMADI yagiz: bozuk.pdf", recorder.next());
            assertEquals("ALINAMADI yagiz: yersiz.pdf", recorder.next());
            assertEquals(new DeliveryPayload(Kind.TEXT, textId), DeliveryPayload.decode(server.read().payload()));
        }
    }

    // Onay ve hata kendi PDF ine bağlanır , tanınmayan ve metin türündeki onaylar yok sayılır
    @Test
    void onayVeHataDogruPdfeBaglanir() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            client.sendPdf("yagiz", pdf("bir.pdf", 100));
            UUID first = server.readPdf();
            client.sendPdf("melih", pdf("iki.pdf", 100));
            UUID second = server.readPdf();

            server.sendDelivered(Kind.PDF, UUID.randomUUID());
            server.sendDelivered(Kind.TEXT, first);
            server.sendDelivered(Kind.PDF, second);
            server.sendDelivered(Kind.PDF, second);
            server.sendError("DELIVERY_TIMEOUT|PDF|" + first);

            assertEquals("İLETİLDİ melih: iki.pdf", recorder.next());
            assertEquals("İLETİLMEDİ yagiz: bir.pdf DELIVERY_TIMEOUT", recorder.next());
        }
    }

    // Önceki PDF in hatası süren gönderimi durdurmaz , kendi hatası durdurur
    @Test
    void hataSadeceKendiPdfiniDurdurur() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            client.sendPdf("yagiz", pdf("bir.pdf", 100));
            UUID first = server.readPdf();

            // Sunucu okumadığı için 20 MB lık gönderim ortada bekler
            CompletableFuture<Void> sending = sendInBackground(client, "melih", pdf("iki.pdf", 20_000_000));
            UUID second = FileStartPayload.decode(server.read().payload()).transferId();
            server.sendError("FORWARD_FAILED|PDF|" + first);
            assertEquals("İLETİLMEDİ yagiz: bir.pdf FORWARD_FAILED", recorder.next());
            for (int i = 0; i < 200; i++) assertEquals(MessageType.FILE_CHUNK, server.read().type());

            server.sendError("INVALID_FILE_TRANSFER|PDF|" + second);
            assertEquals("İLETİLMEDİ melih: iki.pdf INVALID_FILE_TRANSFER", recorder.next());
            server.readRestInBackground();
            Throwable cause = assertThrows(ExecutionException.class, sending::get).getCause();
            assertInstanceOf(ProtocolException.class, cause);
            assertEquals("INVALID_FILE_TRANSFER", cause.getMessage());
        }
    }

    // Kimliksiz PDF hatası da süren gönderimi durdurur
    @Test
    void kimliksizHataGonderimiDurdurur() throws Exception {
        try (FakeServer server = new FakeServer();
             TcpClient client = connect()) {
            CompletableFuture<Void> sending = sendInBackground(client, "yagiz", pdf("rapor.pdf", 20_000_000));
            server.read();
            server.sendError("INVALID_FILE_TRANSFER");
            assertEquals("HATA INVALID_FILE_TRANSFER", recorder.next());
            server.readRestInBackground();
            assertInstanceOf(ProtocolException.class,
                    assertThrows(ExecutionException.class, sending::get).getCause());
        }
    }

    // --- Yardımcılar ---

    private static byte[] content(int size) {
        byte[] data = new byte[size];
        new Random(1).nextBytes(data);
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, data, 0, header.length);
        return data;
    }

    private Path pdf(String name, int size) throws IOException {
        return Files.write(root.resolve(name), content(size));
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static CompletableFuture<Void> sendInBackground(TcpClient client, String to, Path file) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread.startVirtualThread(() -> {
            try {
                client.sendPdf(to, file);
                result.complete(null);
            } catch (Exception e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    // İstemciyi sahte sunucuya şifreli bağlar
    private TcpClient connect() throws Exception {
        TcpClient client = new TcpClient(recorder, folder);
        client.connect("127.0.0.1", listener.getLocalPort(), "resul", Method.ECDH);
        while (!client.isPdfSupported()) Thread.sleep(10);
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
            Frame capabilities = session.unprotect(FrameCodec.read(in));
            FrameCodec.write(out, session.protect(capabilities));       // PDF kabul edildi
            return session;
        }

        Frame read() throws Exception {
            return ready.get(5, TimeUnit.SECONDS).unprotect(FrameCodec.read(in));
        }

        // Bir PDF i sonuna kadar okur , kimliğini döndürür
        UUID readPdf() throws Exception {
            UUID id = FileStartPayload.decode(read().payload()).transferId();
            while (read().type() != MessageType.FILE_END) { }
            return id;
        }

        // Takılan gönderim ilerleyebilsin diye kalan baytlar okunup atılır
        void readRestInBackground() {
            Thread.startVirtualThread(() -> {
                try {
                    while (in.read(new byte[65536]) != -1) { }
                } catch (IOException e) {
                    // Test bitti
                }
            });
        }

        void write(Frame frame) throws Exception {
            FrameCodec.write(out, ready.get(5, TimeUnit.SECONDS).protect(frame));
        }

        void sendPdf(UUID id, String name, byte[] content, byte[] sha256) throws Exception {
            write(new Frame(MessageType.FILE_START,
                    new FileStartPayload(id, "yagiz", name, content.length, sha256).encode()));
            write(new Frame(MessageType.FILE_CHUNK, new FileChunkPayload(id, 0, content).encode()));
            write(new Frame(MessageType.FILE_END, new FileEndPayload(id).encode()));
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
            return events.poll(10, TimeUnit.SECONDS);
        }

        @Override
        public void onMessage(String from, String text) {
        }

        @Override
        public void onTextFailed(String to, String text, String code) {
            events.add("METİN İLETİLMEDİ " + code);
        }

        @Override
        public void onPdfReceived(String from, Path file) {
            events.add("GELDİ " + from + ": " + file.getFileName());
        }

        @Override
        public void onPdfFailed(String from, String fileName, String reason) {
            events.add("ALINAMADI " + from + ": " + fileName);
        }

        @Override
        public void onPdfDelivered(String to, Path file) {
            events.add("İLETİLDİ " + to + ": " + file.getFileName());
        }

        @Override
        public void onPdfNotDelivered(String to, Path file, String code) {
            events.add("İLETİLMEDİ " + to + ": " + file.getFileName() + " " + code);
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
