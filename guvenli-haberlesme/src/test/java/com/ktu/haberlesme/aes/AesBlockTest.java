// Nealyen
package com.ktu.haberlesme.aes;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

// Adım 4 test kısmı , tek blok şifreleme ve çözmeyi kontrol eder
// Bu dosya ne işe yarar : Adım 2 ve 3 teki parçalar birleşince standarttaki (FIPS-197) şifreli metnin çıktığını gösterir
// Ayrıca çözmenin şifrelemeyi geri aldığı ve yanlış boyutlu bloğun reddedildiği kontrol edilir
class AesBlockTest {

    // Adım 2 ve 3 testlerindeki standart örnek (FIPS-197)
    private static final String KEY_HEX    = "2b7e151628aed2a6abf7158809cf4f3c";
    private static final String DUZ_METIN  = "3243f6a8885a308d313198a2e0370734";
    private static final String SIFRELI    = "3925841d02dc09fbdc118597196a0b32";

    // Şifreleme (FIPS-197) , 10 turun sonunda standarttaki şifreli metin çıkmalı
    @Test
    void sifrelemeOrnegi() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertArrayEquals(hex(SIFRELI), AesBlock.encryptBlock(w, hex(DUZ_METIN)));
    }

    // Çözme (FIPS-197) , şifreli metin çözülünce düz metin geri gelmeli
    @Test
    void cozmeOrnegi() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertArrayEquals(hex(DUZ_METIN), AesBlock.decryptBlock(w, hex(SIFRELI)));
    }

    // Rastgele anahtar ve bloklarla : şifrele , sonra çöz , aynı blok donmek zorunda
    // Sabit tohum (seed) kullanılıyor , test her çalıştırmada aynı değerleri dener
    @Test
    void sifreleCozAyniBlokDoner() {
        Random rnd = new Random(2026);
        for (int i = 0; i < 100; i++) {
            byte[] key = new byte[16];
            byte[] blok = new byte[16];
            rnd.nextBytes(key);
            rnd.nextBytes(blok);
            int[] w = AesKeySchedule.expandKey(key);
            assertArrayEquals(blok, AesBlock.decryptBlock(w, AesBlock.encryptBlock(w, blok)));
        }
    }

    // Blok 16 bayt değilse hata vermeli
    @Test
    void yanlisBoyutReddedilir() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertThrows(IllegalArgumentException.class, () -> AesBlock.encryptBlock(w, new byte[15]));
        assertThrows(IllegalArgumentException.class, () -> AesBlock.encryptBlock(w, new byte[17]));
        assertThrows(IllegalArgumentException.class, () -> AesBlock.decryptBlock(w, new byte[15]));
        assertThrows(IllegalArgumentException.class, () -> AesBlock.decryptBlock(w, null));
    }

    // Yardımcı , hex metni byte dizisine çevirir
    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
