// \Nealyen
package com.ktu.haberlesme.client;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Objects;

// Kontrolden geçmiş PDF i klasöre kaydeder , aynı adda dosya varsa üstüne yazmaz
final class PdfSaver {
    private static final int MAX_NAME_LENGTH = 100;
    // Windows un kendine ayırdığı adlar (CON , NUL vs) kaydedilemez
    private static final String RESERVED_NAMES = "(?i)(CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(COM|LPT)[0-9¹²³])(\\..*)?";      

    private final Path folder;

    PdfSaver(Path folder) {
        this.folder = Objects.requireNonNull(folder, "folder");
    }

    Path folder() {
        return folder;
    }

    // Klasöre küçük bir deneme dosyası yazıp siler , yazılamıyorsa IOException atar
    void checkWritable() throws IOException {
        Files.delete(Files.createTempFile(folder, "deneme", ".tmp"));
    }

    // Dosyayı klasöre kopyalar , kaydedilen yeri döndürür , Klasör yoksa oluşturur
    Path save(Path source, String receivedName) throws IOException {
        Files.createDirectories(folder);
        String name = safeName(receivedName);
        String stem = name.substring(0, name.length() - ".pdf".length());

        // rapor.pdf varsa sırayla rapor (2).pdf , rapor (3).pdf denenir
        for (int i = 1; ; i++) {
            Path target = resolve(i == 1 ? name : stem + " (" + i + ").pdf");
            try {
                copyToNewFile(source, target);
                return target;
            } catch (FileAlreadyExistsException e) {
                // Bu ad dolu , sıradaki denenir
            }
        }
    }

    // Karşıdan gelen ada güvenilmez , klasör kısmı ve Windows ta geçersiz karakterler atılır
    // Sonuç her zaman .pdf ile biter
    static String safeName(String receivedName) {
        String name = receivedName.substring(Math.max(receivedName.lastIndexOf('/'), receivedName.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\p{C}<>:\"|?*]", "_").strip();
        if (name.toLowerCase(Locale.ROOT).endsWith(".pdf")) name = name.substring(0, name.length() - ".pdf".length());

        if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            name = name.substring(0, name.offsetByCodePoints(0, MAX_NAME_LENGTH));
        }
        name = name.replaceAll("[. ]+$", "");
        if (name.isEmpty()) name = "dosya";
        if (name.matches(RESERVED_NAMES)) name = "_" + name;
        return name + ".pdf";
    }

    private Path resolve(String name) throws IOException {
        try {
            return folder.resolve(name);
        } catch (InvalidPathException e) {
            throw new IOException("Geçersiz dosya adı: " + name, e);
        }
    }

    // CREATE_NEW = dosya zaten varsa hata verir , üstüne yazmaz
    private static void copyToNewFile(Path source, Path target) throws IOException {
        OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);  
        try (out) {
            Files.copy(source, out);
        } catch (IOException e) {
            // Kopyalama yarıda kaldıysa (disk doldugunda vs) eksik dosya bırakılmaz
            Files.deleteIfExists(target);
            throw e;
        }
    }
}
