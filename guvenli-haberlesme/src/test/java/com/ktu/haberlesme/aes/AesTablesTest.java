// Nealyen
package com.ktu.haberlesme.aes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import org.junit.jupiter.api.Test;

// Adım 1 test kısmı , Tabloları elle (kopyalayarak) yazarken tek bir yanlış bayt bütün şifrelemeyi bozar ve hatayı bulmak çok zorlaşır
// Bu kontroller tabloların doğru olduğunu en başta garanti eder
class AesTablesTest {

    // Ters S-box, S-box'ın tam tersi olmalı: her x için " INV_SBOX[SBOX[x]] == x "
    // Bu tek döngü 256 değerin hepsini kontrol eder ; bir yazım hatası varsa hangi
    // x te bozulduğunu mesajda gösterir

    @Test
    void tersSboxSboxunTersidir() {
        for (int x = 0; x < 256; x++) {
            assertEquals(x, AesTables.INV_SBOX[AesTables.SBOX[x]], "x=" + x);
        }
    }

    // FIPS-197 için birkaç bilinen değer için Ters kontrol tek başına yetmez (iki
    // tablo birlikte yanlış olabilir) , bu yüzden standarttan
    // birkaç değer doğrudan elle kontrol edilir

    @Test
    void bilinenSboxDegerleri() {
        assertEquals(0x63, AesTables.SBOX[0x00]);
        assertEquals(0x7c, AesTables.SBOX[0x01]);
        assertEquals(0xed, AesTables.SBOX[0x53]);
        assertEquals(0x16, AesTables.SBOX[0xff]);
    }

    // S-box'ın sabit noktası yoktur (SBOX[x] != x) ; Afin dönüşümdeki 0x63 sabiti
    // bunu sağlar ; bu da AES mimarisinin bir guvenlik durumudur

    @Test
    void sboxSabitNoktasiYok() {
        for (int x = 0; x < 256; x++) {
            assertNotEquals(x, AesTables.SBOX[x], "x=" + x);
        }
    }

    // Rcon değerleri standarttaki gibi olmalı (1. turdan 10. tura) indis[0] kullanılmaz
    @Test
    void rconDegerleri() {
        int[] beklenen = { 0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1b, 0x36 };
        for (int i = 0; i < 10; i++) {
            assertEquals(beklenen[i], AesTables.RCON[i + 1], "tur=" + (i + 1));
        }
    }
}
