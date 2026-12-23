// Nealyen
package com.ktu.haberlesme.aes;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import org.junit.jupiter.api.Test;

// Adım 5 test kısmı , standarttaki ikinci örnekle (FIPS-197) , tam AES-128 kontrolü

// Bu dosya ne işe yarar , Adım 2-4 te hep aynı örnek anahtar (2b7e1516...) kullanıldı
// Burada hiç kullanılmamış farklı bir anahtar ve blokla deneniyor , sonuç tutarsa kodumuz gerçek AES demektir

// Bu değerler Yağız a da verilecek , kendi tarafında aynı sonucu alırsa iki taraf aynı AES i kullanıyor demektir
class AesFipsVectorTest {

    // Standarttaki AES-128 örneği (FIPS-197)
    private static final String KEY_HEX   = "000102030405060708090a0b0c0d0e0f";
    private static final String DUZ_METIN = "00112233445566778899aabbccddeeff";
    private static final String SIFRELI   = "69c4e0d86a7b0430d8cdb78070b4c55a";

    
    // Şifreleme (FIPS-197) , düz metin şifrelenince standarttaki şifreli metin çıkmalı
    @Test
    void sifrelemeVektoru() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));                               // 11 tur anahtari uretilir
        assertArrayEquals(hex(SIFRELI), AesBlock.encryptBlock(w, hex(DUZ_METIN)));      // düz metni sifreleme satiri
    }

    // Çözme (FIPS-197) , şifreli metin çözülünce düz metin geri gelmeli
    @Test
    void cozmeVektoru() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertArrayEquals(hex(DUZ_METIN), AesBlock.decryptBlock(w, hex(SIFRELI)));
    }

    // Yardımcı , hex metni byte dizisine çevrilir
    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
