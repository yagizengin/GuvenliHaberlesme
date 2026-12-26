// \Nealyen
package com.ktu.haberlesme.client;

import java.io.IOException;
import java.io.InputStream;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Supplier;

import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.MessageType;

// Bir PDF i sunucuya yollar: FILE_START, FILE_CHUNK parçaları, FILE_END (PROTOCOL.md 2.1 de yazılı)
final class PdfSender {
    // Bir parçada en fazla 64 KB dosya verisi olur 
    static final int CHUNK_SIZE = 64 * 1024;

    private static final int MAX_NAME_BYTES = 255;
    // Her PDF dosyası bu 5 karakterle başlar %PDF-
    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    // Çerçeveyi sunucuya yazan metot (TcpClient.send)
    interface FrameOutput {
        void send(Frame frame) throws IOException;
    }

    private final FrameOutput output;
    private final Supplier<String> serverError;     // sunucu hata döndürdüyse kodu , yoksa null

    PdfSender(FrameOutput output, Supplier<String> serverError) {
        this.output = output;
        this.serverError = serverError;
    }

    // Dosya uygun değilse IOException atar

    // Sunucu aktarımı reddederse kalanı göndermez , hata kodu ile -ProtocolException- atar

    void send(String recipient, Path file) throws IOException {
        send(UUID.randomUUID(), recipient, file);
    }

    // transferId dışarıdan verilir , gelen onay ve hata bu kimlikle hangi PDF olduğunu söyler
    void send(UUID transferId, String recipient, Path file) throws IOException {
        String name = checkFile(file);
        MessageDigest digest = sha256();
        long size = readForDigest(file, digest);

        FileStartPayload start = new FileStartPayload(transferId, recipient, name, size, digest.digest());

        output.send(new Frame(MessageType.FILE_START, start.encode()));
        sendChunks(file, transferId, size);
        output.send(new Frame(MessageType.FILE_END, new FileEndPayload(transferId).encode()));
    }

    // Sırasıyla Dosya var mı , boş mu , PDF mi , adı uygun mu. Uygunsa dosya adını döndürür
    private static String checkFile(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("Dosya bulunamadi: " + file);
        if (Files.size(file) == 0) throw new IOException("Dosya boş: " + file);

        try (InputStream in = Files.newInputStream(file)) {
            if (!Arrays.equals(in.readNBytes(PDF_HEADER.length), PDF_HEADER)) {
                throw new IOException("Dosya PDF değil: " + file);
            }
        }

        String name = file.getFileName().toString();
        if (name.getBytes(StandardCharsets.UTF_8).length > MAX_NAME_BYTES) {
            throw new IOException("Dosya adı çok uzun: " + name);
        }
        return name;
    }

    // Dosyayı baştan sona okuyup özete ekler , okunan bayt sayısını gösterir
    private static long readForDigest(Path file, MessageDigest digest) throws IOException {
        long size = 0;
        try (InputStream in = Files.newInputStream(file)) {
            byte[] data;
            while ((data = in.readNBytes(CHUNK_SIZE)).length > 0) {
                digest.update(data);
                size += data.length;
            }
        }
        return size;
    }

    // Dosyayı sırayla parçalar halinde yollar, parça sırası 0 dan başlar
    private void sendChunks(Path file, UUID transferId, long size) throws IOException {
        long sent = 0;
        int index = 0;
        try (InputStream in = Files.newInputStream(file)) {
            byte[] data;
            while ((data = in.readNBytes(CHUNK_SIZE)).length > 0) {
                stopIfRejected();
                output.send(new Frame(MessageType.FILE_CHUNK, new FileChunkPayload(transferId, index, data).encode()));
                index++;
                sent += data.length;
            }
        }
        stopIfRejected();

        if (sent != size) {
            output.send(new Frame(MessageType.FILE_END, new FileEndPayload(transferId).encode()));
            throw new IOException("Dosya gönderilirken değişti: " + file);
        }
    }

    private void stopIfRejected() throws ProtocolException {
        String code = serverError.get();
        if (code != null) throw new ProtocolException(code);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 kullanılamıyor", e);
        }
    }
}
