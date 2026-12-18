// Nealyen

package com.ktu.haberlesme.aes;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

// Adım 2 test kısmı , anahtar genişletmeyi standarttaki örnek anahtarla (FIPS-197) kontrol eder
// Bu dosya ne işe yarar : AesKeySchedule'ın ürettiği tur anahtarlarının standarttakiyle bayt bayt aynı olduğunu kontrol eder
// Neden gerekli : anahtar genişletmede tek bir hata olursa Adım 4'te şifreleme yanlış çıkar ve hatanın yerini bulmak çok zorlaşır bunu engellemek için standarttaki 
// örnek anahtar ve tur anahtarlarıyla karşılaştırma yapılır
// bu yüzden kısım parça (RotWord, SubWord, 1. tur, son tur) ayrı ayrı test ediliyor
class AesKeyScheduleTest {

    // Standarttaki örnek anahtar: 2b7e1516 28aed2a6 abf71588 09cf4f3c
    private static final String KEY_HEX = "2b7e151628aed2a6abf7158809cf4f3c";

    // Çıktı 176 bayt olmalı ve tur anahtarı 0 anahtarın kendisi olmalı
    @Test
    void boyutVeIlkTurAnahtari() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertEquals(176, w.length);
        assertArrayEquals(toInts(KEY_HEX), AesKeySchedule.roundKey(w, 0));
    }

    // 1. tur anahtarı (FIPS-197), ilk RotWord + SubWord + Rcon burada kullanilir
    @Test
    void birinciTurAnahtari() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertArrayEquals(toInts("a0fafe1788542cb123a339392a6c7605"), AesKeySchedule.roundKey(w, 1));
    }

    // Son tur anahtarı (FIPS-197) , tüm zincir doğruysa bu tutar
    @Test
    void sonTurAnahtari() {
        int[] w = AesKeySchedule.expandKey(hex(KEY_HEX));
        assertArrayEquals(toInts("d014f9a8c9ee2589e13f0cc8b6630ca6"), AesKeySchedule.roundKey(w, 10));
    }

    // RotWord tek başına: [09,cf,4f,3c] → [cf,4f,3c,09] (FIPS-197 örneğinin ilk adımıdır)
    @Test
    void rotWordOrnegi() {
        int[] word = {0x09, 0xcf, 0x4f, 0x3c};
        AesKeySchedule.rotWord(word);
        assertArrayEquals(new int[] {0xcf, 0x4f, 0x3c, 0x09}, word);
    }

    // SubWord tek başına: [cf,4f,3c,09] → [8a,84,eb,01] (FIPS-197 örneğinin ikinci adımı)
    @Test
    void subWordOrnegi() {
        int[] word = {0xcf, 0x4f, 0x3c, 0x09};
        AesKeySchedule.subWord(word);
        assertArrayEquals(new int[] {0x8a, 0x84, 0xeb, 0x01}, word);
    }

    // Yanlış uzunlukta anahtar varsa reddedilmeli
    @Test
    void yanlisUzunlukReddedilir() {
        assertThrows(IllegalArgumentException.class, () -> AesKeySchedule.expandKey(new byte[15]));
        assertThrows(IllegalArgumentException.class, () -> AesKeySchedule.expandKey(null));
    }

    // Yardımcı , hex metni byte dizisine çevirir
    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    // Yardımcı: hex metni 0..255 int dizisine çevirir
    private static int[] toInts(String s) {
        byte[] b = hex(s);
        int[] out = new int[b.length];
        for (int i = 0; i < b.length; i++) {
            out[i] = b[i] & 0xff;
        }
        return out;
    }
}
