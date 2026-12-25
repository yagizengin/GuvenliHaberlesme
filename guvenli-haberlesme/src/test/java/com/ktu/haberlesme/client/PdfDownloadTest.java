// \Nealyen
package com.ktu.haberlesme.client;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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

// Gelen PDF in kaydedilmesini , bozuk veya yarım PDF in reddedilmesini kontrol eder
// PDF ler testin geçici klasörüne kaydedilir , gerçek gelen-pdf klasörüne dokunulmaz
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PdfDownloadTest {

    @TempDir
    Path root;

    private Path folder;                    // gelen PDF lerin kaydedildiği yer
    private ServerSocket listener;
    private Set<Path> oldTempFiles;         // test başlamadan önce var olan geçici dosyalar
    private final Recorder recorder = new Recorder();

    @BeforeEach
    void hazirla() throws IOException {
        folder = root.resolve("gelen-pdf");
        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        oldTempFiles = tempFiles();
    }

    @AfterEach
    void sunucuyuKapat() throws IOException {
        listener.close();
    }

    // Yağız ın gerçek sunucu koduyla : bir istemcinin yolladığı PDF diğerinde aynen kaydedilir
    @Test
    void gercekSunucuylaPdfKaydedilir() throws Exception {
        byte[] content = content(200_000);
        Path file = Files.write(root.resolve("ödev raporu.pdf"), content);
        ClientRegistry registry = new ClientRegistry();
        try (TcpClient resul = new TcpClient(new Recorder(), root.resolve("resul"));
             TcpClient yagiz = new TcpClient(recorder, folder)) {
            connectToRealServer(resul, "resul", registry);
            connectToRealServer(yagiz, "yagiz", registry);

            resul.sendPdf("yagiz", file);

            assertEquals("resul: ödev raporu.pdf", recorder.next());
            assertArrayEquals(content, Files.readAllBytes(folder.resolve("ödev raporu.pdf")));
            assertNoTempFiles();
        }
    }

    // Özet tutmazsa PDF kaydedilmez , ardından gelen metin ve sağlam PDF alınır
    @Test
    void bozukOzetReddedilirSohbetSurer() throws Exception {
        byte[] content = content(100);
        try (TcpClient client = new TcpClient(recorder, folder);
             Peer server = acceptClient(client)) {
            server.sendPdf("bozuk.pdf", content, new byte[32]);
            assertTrue(recorder.next().startsWith("ALINAMADI resul: bozuk.pdf"));
            assertEquals(Set.of(), savedNames());

            server.sendText("devam");
            assertEquals("resul: devam", recorder.next());
            server.sendPdf("saglam.pdf", content, sha256(content));
            assertEquals("resul: saglam.pdf", recorder.next());
            assertNoTempFiles();
        }
    }

    // Klasör PDF alınırken değişirse o PDF eski klasöre , sonraki yeni klasöre kaydedilir
    @Test
    void klasorDegisinceSonrakiPdfYeniYereKaydedilir() throws Exception {
        byte[] content = content(60);
        Path newFolder = Files.createDirectory(root.resolve("yeni klasör"));
        UUID id = UUID.randomUUID();
        try (TcpClient client = new TcpClient(recorder, folder);
             Peer server = acceptClient(client)) {
            server.sendStart(id, "ilk.pdf", content.length, sha256(content));
            server.sendText("basladi");
            assertEquals("resul: basladi", recorder.next());
            client.setPdfFolder(newFolder);
            server.sendChunk(id, 0, content);
            server.sendEnd(id);
            assertEquals("resul: ilk.pdf", recorder.next());
            server.sendPdf("ikinci.pdf", content, sha256(content));
            assertEquals("resul: ikinci.pdf", recorder.next());

            assertArrayEquals(content, Files.readAllBytes(folder.resolve("ilk.pdf")));
            assertArrayEquals(content, Files.readAllBytes(newFolder.resolve("ikinci.pdf")));
            assertEquals(newFolder, client.getPdfFolder());
            try (Stream<Path> files = Files.list(newFolder)) {
                assertEquals(1, files.count());     // deneme dosyası silinmiş olmalı
            }
        }
    }

    // Klasör yoksa ya da klasör yerine dosya seçildiyse eski klasör kalır
    @Test
    void uygunsuzKlasorReddedilir() throws Exception {
        Path file = Files.write(root.resolve("dosya.txt"), new byte[1]);
        try (TcpClient client = new TcpClient(recorder, folder)) {
            assertThrows(IOException.class, () -> client.setPdfFolder(root.resolve("yok")));
            assertThrows(IOException.class, () -> client.setPdfFolder(file));
            assertEquals(folder, client.getPdfFolder());
        }
    }

    // Parça sırası yanlışsa bir kez hata bildirilir , kalan parçalar atlanır
    @Test
    void yanlisSiraReddedilir() throws Exception {
        byte[] content = content(90);
        UUID id = UUID.randomUUID();
        try (TcpClient client = new TcpClient(recorder, folder);
             Peer server = acceptClient(client)) {
            server.sendStart(id, "sira.pdf", content.length, sha256(content));
            server.sendChunk(id, 0, Arrays.copyOfRange(content, 0, 30));
            server.sendChunk(id, 2, Arrays.copyOfRange(content, 60, 90));
            server.sendChunk(id, 1, Arrays.copyOfRange(content, 30, 60));
            server.sendEnd(id);
            server.sendText("devam");

            assertTrue(recorder.next().startsWith("ALINAMADI resul: sira.pdf"));
            assertEquals("resul: devam", recorder.next());
            assertEquals(Set.of(), savedNames());
            assertNoTempFiles();
        }
    }

    // Bağlantı PDF in ortasında koparsa yarım dosya silinir
    @Test
    void baglantiKoparsaYarimDosyaSilinir() throws Exception {
        byte[] content = content(100);
        UUID id = UUID.randomUUID();
        try (TcpClient client = new TcpClient(recorder, folder);
             Peer server = acceptClient(client)) {
            server.sendStart(id, "yarim.pdf", content.length, sha256(content));
            server.sendChunk(id, 0, Arrays.copyOf(content, 50));
            server.sendText("yarısı geldi");
            assertEquals("resul: yarısı geldi", recorder.next());
            assertEquals(1, newTempFiles().size());

            server.socket.close();

            assertTrue(recorder.next().startsWith("ALINAMADI resul: yarim.pdf"));
            assertEquals("KAPANDI", recorder.next());
            assertEquals(Set.of(), savedNames());
            assertNoTempFiles();
        }
    }

    // Sunucu bitirmeden yeni PDF e geçerse önceki bırakılır , yenisi alınır
    @Test
    void yarimKalaninArdindanYenisiAlinir() throws Exception {
        byte[] content = content(100);
        try (TcpClient client = new TcpClient(recorder, folder);
             Peer server = acceptClient(client)) {
            server.sendStart(UUID.randomUUID(), "yarim.pdf", content.length, sha256(content));
            server.sendPdf("yeni.pdf", content, sha256(content));

            assertTrue(recorder.next().startsWith("ALINAMADI resul: yarim.pdf"));
            assertEquals("resul: yeni.pdf", recorder.next());
            assertNoTempFiles();
        }
    }

    // İçeriği çözülemeyen dosya mesajları bağlantıyı koparmaz
    @Test
    void cozulemeyenMesajSohbetiKoparmaz() throws Exception {
        try (TcpClient client = new TcpClient(recorder, folder);
             Peer server = acceptClient(client)) {
            for (MessageType type : new MessageType[] { MessageType.FILE_START, MessageType.FILE_CHUNK, MessageType.FILE_END }) {
                server.write(type, new byte[] { 1, 2, 3 });
            }
            server.sendText("devam");

            assertEquals("HATA BAD_FILE_START_FRAME", recorder.next());
            assertEquals("resul: devam", recorder.next());
        }
    }

    // Aynı adda dosya varsa üstüne yazılmaz , yeni ad verilir
    @Test
    void ayniAddaUstuneYazilmaz() throws Exception {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("rapor.pdf"), "eski");
        Path source = Files.writeString(root.resolve("kaynak"), "yeni");
        PdfSaver saver = new PdfSaver(folder);

        assertEquals(folder.resolve("rapor (2).pdf"), saver.save(source, "rapor.pdf"));
        assertEquals(folder.resolve("rapor (3).pdf"), saver.save(source, "rapor.pdf"));
        assertEquals("eski", Files.readString(folder.resolve("rapor.pdf")));
        assertEquals("yeni", Files.readString(folder.resolve("rapor (2).pdf")));
    }

    // Kötü niyetli ad klasörün dışına yazamaz , Windows ta geçersiz ad düzeltilir
    @Test
    void tehlikeliAdDuzeltilir() throws Exception {
        assertEquals("ödev 1.pdf", PdfSaver.safeName("ödev 1.pdf"));
        assertEquals("x.pdf", PdfSaver.safeName("../../x.pdf"));
        assertEquals("x.exe.pdf", PdfSaver.safeName("C:\\Windows\\x.exe"));
        assertEquals("a_b_.pdf", PdfSaver.safeName("a:b?.PDF"));
        assertEquals("_CON.pdf", PdfSaver.safeName("CON.pdf"));
        assertEquals("_nul.txt.pdf", PdfSaver.safeName("nul.txt"));
        assertEquals("son.pdf", PdfSaver.safeName("son. . .pdf"));
        assertEquals("satir_.pdf", PdfSaver.safeName("satir\n.pdf"));
        for (String name : new String[] { "..", ".pdf", "klasor/", " " }) {
            assertEquals("dosya.pdf", PdfSaver.safeName(name));
        }
        assertEquals(104, PdfSaver.safeName("a".repeat(251) + ".pdf").length());

        Path source = Files.writeString(root.resolve("kaynak"), "x");
        Path saved = new PdfSaver(folder).save(source, "..\\../../kacak.pdf");
        assertEquals(folder.resolve("kacak.pdf"), saved);
        assertTrue(Files.exists(saved));
    }

    // --- Yardımcılar ---

    private static byte[] content(int size) {
        byte[] data = new byte[size];
        new Random(1).nextBytes(data);
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, data, 0, header.length);
        return data;
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private Set<String> savedNames() throws IOException {
        if (!Files.exists(folder)) return Set.of();
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(f -> f.getFileName().toString()).collect(Collectors.toSet());
        }
    }

    // PdfReceiver geçici dosyaları sistemin geçici klasöründe haberlesme-....part adıyla açar
    private static Set<Path> tempFiles() throws IOException {
        try (var files = Files.newDirectoryStream(Path.of(System.getProperty("java.io.tmpdir")), "haberlesme-*.part")) {
            Set<Path> found = new HashSet<>();
            files.forEach(found::add);
            return found;
        }
    }

    private Set<Path> newTempFiles() throws IOException {
        Set<Path> files = tempFiles();
        files.removeAll(oldTempFiles);
        return files;
    }

    // Gerçek sunucu kendi geçici dosyasını biraz sonra silebilir , bu yüzden kısa süre beklenir
    private void assertNoTempFiles() throws Exception {
        for (int i = 0; i < 200 && !newTempFiles().isEmpty(); i++) Thread.sleep(10);
        assertEquals(Set.of(), newTempFiles());
    }

    // Sahte sunucu : kaydı kabul eder ve PDF desteğini onaylar
    private Peer acceptClient(TcpClient client) throws Exception {
        CompletableFuture<Peer> accepted = CompletableFuture.supplyAsync(() -> {
            try {
                Peer peer = new Peer(listener.accept(), client);
                peer.write(MessageType.WELCOME, FrameCodec.read(peer.in).payload());
                return peer;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        client.connect("127.0.0.1", listener.getLocalPort(), "yagiz");
        Peer server = accepted.get();
        assertEquals(MessageType.CAPABILITIES, FrameCodec.read(server.in).type());
        server.write(MessageType.CAPABILITIES, new byte[] { 0x01 });
        return server;
    }

    private void connectToRealServer(TcpClient client, String id, ClientRegistry registry) throws Exception {
        Thread accept = Thread.startVirtualThread(() -> {
            try {
                new Thread(new ClientHandler(listener.accept(), registry)).start();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        client.connect("127.0.0.1", listener.getLocalPort(), id);
        accept.join();
        while (!client.isPdfSupported()) Thread.sleep(10);
    }

    // Sunucu tarafı , gönderen her zaman resul
    private static class Peer implements AutoCloseable {
        private final Socket socket;
        private final TcpClient client;
        private final DataInputStream in;
        private final DataOutputStream out;

        Peer(Socket socket, TcpClient client) throws IOException {
            this.socket = socket;
            this.client = client;
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(socket.getOutputStream());
        }

        void write(MessageType type, byte[] payload) throws IOException {
            FrameCodec.write(out, new Frame(type, payload));
        }

        void sendText(String text) throws IOException {
            write(MessageType.FROM, new TextPayload("resul", text).encode());
        }

        void sendStart(UUID id, String name, long size, byte[] sha256) throws IOException {
            write(MessageType.FILE_START, new FileStartPayload(id, "resul", name, size, sha256).encode());
        }

        void sendChunk(UUID id, int index, byte[] data) throws IOException {
            write(MessageType.FILE_CHUNK, new FileChunkPayload(id, index, data).encode());
        }

        void sendEnd(UUID id) throws IOException {
            write(MessageType.FILE_END, new FileEndPayload(id).encode());
        }

        void sendPdf(String name, byte[] content, byte[] sha256) throws IOException {
            UUID id = UUID.randomUUID();
            sendStart(id, name, content.length, sha256);
            sendChunk(id, 0, content);
            sendEnd(id);
        }

        @Override
        public void close() throws IOException {
            // Önce istemci QUIT ile çıkar, yoksa kapanmış sokete yazıp hata verebilir
            client.close();
            socket.close();
        }
    }

    // Bütün bildirimleri geliş sırasıyla saklar
    private static class Recorder implements ClientListener {
        private final BlockingQueue<String> events = new LinkedBlockingQueue<>();

        String next() throws InterruptedException {
            String event = events.poll(5, TimeUnit.SECONDS);
            return event == null ? "BİLDİRİM GELMEDİ" : event;
        }

        @Override
        public void onMessage(String from, String text) {
            events.add(from + ": " + text);
        }

        @Override
        public void onServerError(String code) {
            events.add("HATA " + code);
        }

        @Override
        public void onPdfReceived(String from, Path file) {
            events.add(from + ": " + file.getFileName());
        }

        @Override
        public void onPdfFailed(String from, String fileName, String reason) {
            events.add("ALINAMADI " + from + ": " + fileName + " " + reason);
        }

        @Override
        public void onDisconnected(String reason) {
            events.add("KAPANDI");
        }
    }
}
