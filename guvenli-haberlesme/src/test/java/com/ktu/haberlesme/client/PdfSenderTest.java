// \Nealyen
package com.ktu.haberlesme.client;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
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

import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.TextPayload;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;
import com.ktu.haberlesme.transfer.PdfReceiver;

// PDF in doğru sırayla ve eksiksiz gönderilmesini , hatalarda gönderimin durmasını kontrol eder
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PdfSenderTest {

    @TempDir
    Path folder;

    private ServerSocket listener;

    @BeforeEach
    void sunucuyuAc() throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void sunucuyuKapat() throws IOException {
        listener.close();
    }

    // Küçük PDF sırasıyla : FILE_START , tek FILE_CHUNK, FILE_END
    @Test
    void kucukPdfEksiksizGider() throws Exception {
        assertSentCorrectly(pdf("ödev.pdf", 100), 100);
    }

    // 64 KB tan büyük PDF , parçalara bölünür, son parça : kalan kadardır
    @Test
    void buyukPdfParcalaraBolunur() throws Exception {
        assertSentCorrectly(pdf("buyuk.pdf", 150_000), 65_536, 65_536, 18_928);
    }

    // Boyut 64 KB ın tam katıysa sonda boş parça gitmez
    @Test
    void tamKatBoyuttaBosParcaGitmez() throws Exception {
        assertSentCorrectly(pdf("tam.pdf", 131_072), 65_536, 65_536);
    }

    // Olmayan , boş , PDF olmayan dosya ve klasör : sunucuya hiçbir şey gitmez en başta engellenir
    @Test
    void uygunOlmayanDosyaReddedilir() throws Exception {
        Path bos = Files.createFile(folder.resolve("bos.pdf"));
        Path metin = Files.writeString(folder.resolve("metin.pdf"), "Bu bir PDF değil");

        for (Path file : List.of(folder.resolve("yok.pdf"), bos, metin, folder)) {
            List<Frame> frames = new ArrayList<>();
            assertThrows(IOException.class, () -> new PdfSender(frames::add, () -> null).send("yagiz", file));
            assertTrue(frames.isEmpty(), file.toString());
        }
    }

    // Sunucu ilk parçadan sonra hata döndürürse başka çerçeve gitmez
    @Test
    void sunucuReddedinceGondermeDurur() throws Exception {
        Path file = pdf("buyuk.pdf", 300_000);
        List<Frame> frames = new ArrayList<>();
        PdfSender sender = new PdfSender(frames::add, () -> frames.size() < 2 ? null : "RECIPIENT_NOT_AVAILABLE");

        ProtocolException e = assertThrows(ProtocolException.class, () -> sender.send("yagiz", file));

        assertEquals("RECIPIENT_NOT_AVAILABLE", e.getMessage());
        assertEquals(List.of(MessageType.FILE_START, MessageType.FILE_CHUNK),
                frames.stream().map(Frame::type).toList());
    }

    // Sunucu PDF i kabul etmediyse sendPdf göndermez, sonraki metin gider
    @Test
    void pdfKabulEdilmediyseGonderilmez() throws Exception {
        Path file = pdf("kucuk.pdf", 100);
        Recorder recorder = new Recorder();
        try (TcpClient client = new TcpClient(recorder);
             Peer server = acceptClient(client, 0x00, recorder)) {
            assertThrows(IOException.class, () -> client.sendPdf("yagiz", file));

            client.sendText("yagiz", "devam");
            assertEquals(MessageType.TEXT, server.read().type());
        }
    }

    // TcpClient sunucunun hatasını görünce gönderimi keser, bağlantı açık kalır
    @Test
    void sunucuHatasiSurenGonderimiKeser() throws Exception {
        // Soket tamponlarına sığmayacak kadar büyük, sunucu okumadan gönderim bitemez
        int size = 64 * 1024 * 1024;
        Path file = pdf("cokbuyuk.pdf", size);
        Recorder recorder = new Recorder();
        try (TcpClient client = new TcpClient(recorder);
             Peer server = acceptClient(client, 0x01, recorder)) {
            CompletableFuture<Void> sending = CompletableFuture.runAsync(() -> {
                try {
                    client.sendPdf("yagiz", file);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });

            assertEquals(MessageType.FILE_START, server.read().type());
            server.write(MessageType.ERROR, "RECIPIENT_NOT_AVAILABLE".getBytes(StandardCharsets.UTF_8));
            assertEquals("RECIPIENT_NOT_AVAILABLE", recorder.errors.poll(5, TimeUnit.SECONDS));

            // Hata işlendi, sunucu yoldaki parçaları okuyup atar
            long received = 0;
            Frame frame;
            CompletableFuture<Void> text = sending.handle((ok, error) -> {
                try {
                    client.sendText("yagiz", "devam");
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                return null;
            });
            while ((frame = server.read()).type() == MessageType.FILE_CHUNK) {
                received += FileChunkPayload.decode(frame.payload()).data().length;
            }

            assertEquals(MessageType.TEXT, frame.type());
            assertTrue(received < size);
            text.get();
            Throwable cause = assertThrows(ExecutionException.class, sending::get).getCause().getCause();
            assertEquals("RECIPIENT_NOT_AVAILABLE", assertInstanceOf(ProtocolException.class, cause).getMessage());
        }
    }

    // Yağız ın gerçek sunucu koduyla: PDF alıcıya aynen ulaşır
    @Test
    void gercekSunucuylaAliciyaUlasir() throws Exception {
        Path file = pdf("rapor.pdf", 200_000);
        ClientRegistry registry = new ClientRegistry();
        Recorder recorder = new Recorder();
        try (TcpClient resul = new TcpClient(recorder);
             Peer yagiz = new Peer(openRealServerSocket(registry), null)) {
            // Alıcı tarafı henüz yazılmadı (Adım 3), bu yüzden yagiz burada elle konuşur
            yagiz.write(MessageType.HELLO, "yagiz".getBytes(StandardCharsets.UTF_8));
            assertEquals(MessageType.WELCOME, yagiz.read().type());
            yagiz.write(MessageType.CAPABILITIES, new byte[] { 0x01 });
            assertEquals(MessageType.CAPABILITIES, yagiz.read().type());

            Thread accept = acceptRealClient(registry);
            resul.connect("127.0.0.1", listener.getLocalPort(), "resul");
            accept.join();
            waitUntilSupported(resul);
            resul.sendPdf("yagiz", file);

            FileStartPayload start = FileStartPayload.decode(yagiz.read().payload());
            assertEquals("resul", start.peerId());
            assertEquals("rapor.pdf", start.fileName());
            try (PdfReceiver receiver = new PdfReceiver(start)) {
                Frame frame;
                while ((frame = yagiz.read()).type() == MessageType.FILE_CHUNK) {
                    receiver.append(FileChunkPayload.decode(frame.payload()));
                }
                // finish boyutu ve SHA-256 özetini de kontrol eder
                Path received = receiver.finish(FileEndPayload.decode(frame.payload()));
                assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(received));
            }
            assertTrue(recorder.errors.isEmpty());
        }
    }

    // --- Yardımcılar ---

    // Gerçek PDF başlığıyla başlayan, içi rastgele dosya oluşturur
    private Path pdf(String name, int size) throws IOException {
        byte[] data = new byte[size];
        new Random(1).nextBytes(data);
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, data, 0, header.length);
        return Files.write(folder.resolve(name), data);
    }

    // Dosyayı gönderir, çerçevelerin sırasını, alanlarını ve parça boyutlarını kontrol eder
    private static void assertSentCorrectly(Path file, int... chunkSizes) throws Exception {
        byte[] content = Files.readAllBytes(file);
        List<Frame> frames = new ArrayList<>();
        new PdfSender(frames::add, () -> null).send("yagiz", file);

        assertEquals(chunkSizes.length + 2, frames.size());

        assertEquals(MessageType.FILE_START, frames.getFirst().type());
        FileStartPayload start = FileStartPayload.decode(frames.getFirst().payload());
        assertEquals("yagiz", start.peerId());
        assertEquals(file.getFileName().toString(), start.fileName());
        assertEquals(content.length, start.fileSize());
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(content), start.sha256());

        int position = 0;
        for (int i = 0; i < chunkSizes.length; i++) {
            Frame frame = frames.get(i + 1);
            assertEquals(MessageType.FILE_CHUNK, frame.type());
            FileChunkPayload chunk = FileChunkPayload.decode(frame.payload());
            assertEquals(start.transferId(), chunk.transferId());
            assertEquals(i, chunk.chunkIndex());
            assertEquals(chunkSizes[i], chunk.data().length);
            for (byte b : chunk.data()) assertEquals(content[position++], b);
        }
        assertEquals(content.length, position);

        assertEquals(MessageType.FILE_END, frames.getLast().type());
        assertEquals(start.transferId(), FileEndPayload.decode(frames.getLast().payload()).transferId());
    }

    // Sahte sunucu: kaydı kabul eder, CAPABILITIES cevabını yollar, istemci bunu işleyince döner
    private Peer acceptClient(TcpClient client, int flags, Recorder recorder) throws Exception {
        CompletableFuture<Peer> accepted = CompletableFuture.supplyAsync(() -> {
            try {
                Peer peer = new Peer(listener.accept(), client);
                peer.write(MessageType.WELCOME, peer.read().payload());
                return peer;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        client.connect("127.0.0.1", listener.getLocalPort(), "resul");
        Peer server = accepted.get();
        assertEquals(MessageType.CAPABILITIES, server.read().type());
        server.write(MessageType.CAPABILITIES, new byte[] { (byte) flags });
        server.write(MessageType.FROM, new TextPayload("yagiz", "hazır").encode());
        assertEquals("yagiz: hazır", recorder.messages.poll(5, TimeUnit.SECONDS));
        return server;
    }

    private Socket openRealServerSocket(ClientRegistry registry) throws Exception {
        Thread accept = acceptRealClient(registry);
        Socket socket = new Socket(listener.getInetAddress(), listener.getLocalPort());
        accept.join();
        return socket;
    }

    // Gelen ilk bağlantıyı Yağız ın ClientHandler sınıfına verir
    private Thread acceptRealClient(ClientRegistry registry) {
        return Thread.startVirtualThread(() -> {
            try {
                new Thread(new ClientHandler(listener.accept(), registry)).start();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static void waitUntilSupported(TcpClient client) throws InterruptedException {
        while (!client.isPdfSupported()) Thread.sleep(10);
    }

    // Bağlantının karşı ucu, çerçeveleri doğrudan okur ve yazar
    private static class Peer implements AutoCloseable {
        private final Socket socket;
        private final TcpClient client;     // karşıdaki istemci, yoksa null
        private final DataInputStream in;
        private final DataOutputStream out;

        Peer(Socket socket, TcpClient client) throws IOException {
            this.socket = socket;
            this.client = client;
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(socket.getOutputStream());
        }

        Frame read() throws IOException {
            return FrameCodec.read(in);
        }

        void write(MessageType type, byte[] payload) throws IOException {
            FrameCodec.write(out, new Frame(type, payload));
        }

        @Override
        public void close() throws IOException {
            // Önce istemci QUIT ile çıkar, yoksa kapanmış sokete yazıp hata verebilir
            if (client != null) client.close();
            socket.close();
        }
    }

    // Gelen mesajları ve hataları sırayla saklar
    private static class Recorder implements ClientListener {
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> errors = new LinkedBlockingQueue<>();

        @Override
        public void onMessage(String from, String text) {
            messages.add(from + ": " + text);
        }

        @Override
        public void onServerError(String code) {
            errors.add(code);
        }

        @Override
        public void onDisconnected(String reason) {
        }
    }
}
