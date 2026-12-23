// Nealyen
package com.ktu.haberlesme.aes;

/*
Adım 2 :
* Bu dosya ne işe yarar :
* Kullanıcının verdiği tek 16 baytlık anahtardan, AES'in 11 aşamasında kullanılacak 11 ayrı tur anahtarı üretir
* Neden gerekli : AES her turda AddRoundKey ile anahtarı karıştırır , hep aynı anahtar kullanılsaydı turlar birbirinin kopyası olurdu ve şifre zayıflardı
* Kim kullanacak : Adım 4'teki blok şifreleme/çözme , her turda roundKey(w, tur) ile buradan anahtar alınacak
* Bu dosyanın kullandığı tablolar (AesTables) : SBOX (SubWord için) ve RCON dur
*/

/**
 * Adım 2: AES-128 anahtar genişletme (FIPS-197)

 * 16 baytlık anahtardan 11 tur anahtarı üretir: 11 x 16 = 176 bayt
 * Tur anahtarı 0 = anahtarın kendisi, tur anahtarı 1..10 = her turda bir tane

 * Çıktı int dizisi (0..255) , AesTables'taki gibi byte işaret sorunu olmasın diye
 */
final class AesKeySchedule {

    // AES-128 sabitleri: anahtar 16 bayt, 10 tur, toplam 11 tur anahtarı
    static final int KEY_BYTES = 16;
    static final int ROUNDS = 10;
    static final int EXPANDED_BYTES = (ROUNDS + 1) * 16; // 176

    private AesKeySchedule() {
    }

    /**
     * Anahtarı genişletir. Sonuçta i. tur anahtarı [i*16 .. i*16+15] aralığındadır
     * Bayt bayt değil 4 baytlık "kelime" -word- mantığıyla çalışır: 176 bayt = 44 kelime
     * İlk 4 kelime anahtarın kendisi, sonraki her kelime ; yeni = (4 önceki kelime) XOR (bir önceki kelime)
     * Her 4 kelimede bir, "bir önceki kelime" önce RotWord + SubWord + Rcon'dan geçirilir
    */
    
    static int[] expandKey(byte[] key) {
        if (key == null || key.length != KEY_BYTES) {
            throw new IllegalArgumentException("AES-128 anahtarı 16 bayt olmalı");
        }

        int[] w = new int[EXPANDED_BYTES];

        // İlk 16 bayt anahtarın kendisi (tur anahtarı 0)
        // & 0xff: Java byte'ını 0..255 aralığına çevirir
        for (int i = 0; i < KEY_BYTES; i++) {
            w[i] = key[i] & 0xff;
        }

        int[] temp = new int[4];

        // Kelime 4'ten 43'e kadar kelime üret (i = kelime numarası)
        for (int i = 4; i < 44; i++) {
            // temp = bir önceki kelime
            for (int j = 0; j < 4; j++) {
                temp[j] = w[(i - 1) * 4 + j];
            }

            // Her 4 kelimede bir özel işlem sonraki turun ilk kelimesi için yapılır
            if (i % 4 == 0) {
                rotWord(temp);
                subWord(temp);
                // Rcon sadece ilk bayta XOR'lanır, tur numarası = i / 4
                temp[0] ^= AesTables.RCON[i / 4];
            }

            // yeni kelime = 4 kelime önceki XOR temp
            for (int j = 0; j < 4; j++) {
                w[i * 4 + j] = w[(i - 4) * 4 + j] ^ temp[j];
            }
        }
        return w;
    }

    // RotWord: kelimeyi 1 bayt sola döndürür [a0,a1,a2,a3] → [a1,a2,a3,a0]
    // Neden: baytların konumunu karıştırır , anahtarın her baytı diğerlerini etkiler
    static void rotWord(int[] word) {
        int first = word[0];
        word[0] = word[1];
        word[1] = word[2];
        word[2] = word[3];
        word[3] = first;
    }

    // SubWord: kelimenin 4 baytını S-box'tan geçirir
    // Neden: anahtar genişletmeye de doğrusal olmama katar zayıf olmaması için
    static void subWord(int[] word) {
        for (int j = 0; j < 4; j++) {
            word[j] = AesTables.SBOX[word[j]];
        }
    }

    // Yardımcı : istenen turun 16 baytlık anahtarını ayrı dizi olarak verir (test ve Adım 4 için)
    static int[] roundKey(int[] expanded, int round) {
        int[] rk = new int[16];
        System.arraycopy(expanded, round * 16, rk, 0, 16);
        return rk;
    }
}
