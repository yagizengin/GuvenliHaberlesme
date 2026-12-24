// Nealyen
package com.ktu.haberlesme.aes;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

// Adım 6 test kısmı , CBC modu ve PKCS#7 dolgusunu kontrol eder
// Bu dosya ne işe yarar , CBC zincirinin standarttaki örnekle (NIST SP 800-38A) aynı çıktıyı verdiğini ,
// dolgunun her uzunlukta doğru eklenip atıldığını ve bozuk girdilerin reddedildiğini gösterir
class AesCbcTest {

    // Standarttaki CBC-AES128 örneği (NIST SP 800-38A) ,4 blok düz metin,
    private static final String KEY_HEX = "2b7e151628aed2a6abf7158809cf4f3c";
    private static final String IV_HEX  = "000102030405060708090a0b0c0d0e0f";
    private static final String DUZ_METIN =
            "6bc1bee22e409f96e93d7e117393172a"
          + "ae2d8a571e03ac9c9eb76fac45af8e51"
          + "30c81c46a35ce411e5fbc1191a0a52ef"
          + "f69f2445df4f9b17ad2b417be66c3710";
    private static final String SIFRELI =
            "7649abac8119b246cee98e9b12e9197d"
          + "5086cb9b507219ee95db113a917678b2"
          + "73bed6b8e3c1743b7116e69e22229516"
          + "3ff1caa1681fac09120eca307586e1a7";

    // Standart örnek (NIST SP 800-38A) , ilk 64 bayt standarttakiyle aynı olmalı
    // Veri 16 nın katı olduğu için sona tam bir dolgu bloğu eklenir toplam 80 bayt olur
    @Test
    void standartCbcOrnegi() {
        byte[] sonuc = AesCbc.encryptCbc(hex(KEY_HEX), hex(IV_HEX), hex(DUZ_METIN));
        assertEquals(80, sonuc.length);
        assertArrayEquals(hex(SIFRELI), Arrays.copyOf(sonuc, 64));
        assertArrayEquals(hex(DUZ_METIN), AesCbc.decryptCbc(hex(KEY_HEX), hex(IV_HEX), sonuc));
    }

    // 0-40 bayt arası her uzunlukta , şifreleme çözme sonucunda aynı veri dönmeli
    // Şifreli uzunluk her zaman bir sonraki 16 nın katı olmalı (dolgu en az 1 baytolur)
    @Test
    void herUzunluktaSifreleCoz() {
        Random rnd = new Random(2026);
        byte[] key = new byte[16];
        byte[] iv = new byte[16];
        rnd.nextBytes(key);
        rnd.nextBytes(iv);
        for (int len = 0; len <= 40; len++) {
            byte[] veri = new byte[len];
            rnd.nextBytes(veri);
            byte[] sifreli = AesCbc.encryptCbc(key, iv, veri);
            assertEquals((len / 16 + 1) * 16, sifreli.length, "uzunluk " + len);
            assertArrayEquals(veri, AesCbc.decryptCbc(key, iv, sifreli), "uzunluk " + len);
        }
    }

    // PKCS#7 örnekleri ,  13 bayta 3 tane 03 eklenir , 16 bayta 16 tane 10 eklenir
    @Test
    void dolguOrnekleri() {
        byte[] p13 = AesCbc.pad(new byte[13]);
        assertEquals(16, p13.length);
        assertArrayEquals(new byte[] {3, 3, 3}, Arrays.copyOfRange(p13, 13, 16));

        byte[] p16 = AesCbc.pad(new byte[16]);
        assertEquals(32, p16.length);
        byte[] onaltilar = new byte[16];
        Arrays.fill(onaltilar, (byte) 0x10);
        assertArrayEquals(onaltilar, Arrays.copyOfRange(p16, 16, 32));
    }

    // CBC nin farkı : aynı iki düz blok farklı şifreli bloklara dönüşmeli
    @Test
    void ayniBloklarFarkliCikar() {
        byte[] veri = new byte[32]; // iki blok , ikisi de sıfır
        byte[] sifreli = AesCbc.encryptCbc(hex(KEY_HEX), hex(IV_HEX), veri);
        assertFalse(Arrays.equals(Arrays.copyOfRange(sifreli, 0, 16), Arrays.copyOfRange(sifreli, 16, 32)));
    }

    // Bozuk girdiler reddedilmeli , yanlış baslangıc vektoru -IV- , 16 nın katı olmayan veya boş şifreli veri , bozuk dolgu...
    @Test
    void bozukGirdilerReddedilir() {
        byte[] key = hex(KEY_HEX);
        byte[] iv = hex(IV_HEX);
        assertThrows(IllegalArgumentException.class, () -> AesCbc.encryptCbc(key, new byte[15], new byte[1]));
        assertThrows(IllegalArgumentException.class, () -> AesCbc.decryptCbc(key, iv, new byte[15]));
        assertThrows(IllegalArgumentException.class, () -> AesCbc.decryptCbc(key, iv, new byte[0]));

        byte[] bozukDolgu = Arrays.copyOf(hex("00112233445566778899aabbccddee"), 16);
        bozukDolgu[15] = 0x05;                                                                          // son 5 bayt 05 degil
        assertThrows(IllegalArgumentException.class, () -> AesCbc.unpad(bozukDolgu));

        byte[] sifirDolgu = new byte[16];                                                               // son bayt 0 , geçersiz
        assertThrows(IllegalArgumentException.class, () -> AesCbc.unpad(sifirDolgu));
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
