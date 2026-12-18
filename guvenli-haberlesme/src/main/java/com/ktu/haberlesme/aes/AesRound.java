// Nealyen
package com.ktu.haberlesme.aes;

/*
Adım 3
* Bu dosya ne işe yarar :
* AES'in her turda uyguladığı 4 işlemi ve çözme için tersleri barındırır :
* SubBytes / ShiftRows / MixColumns / AddRoundKey ve InvSubBytes / InvShiftRows / InvMixColumns
*
* Kim kullanacak , Adım 4'teki blok şifreleme/çözme , bu işlemleri sırayla 10 tur çağıracak
* Bu dosyanın kullandığı tablolar (AesTables) : SBOX ve INV_SBOX dur
*/

/**
 * AES tur işlemleri (FIPS-197)
 * 
 * Durum/State 16 baytlık bir bloktur , 4x4 tablo gibi
 * Sütun sütun dizilir : state[satır + 4 * sütun]
 * Örnek : girdi baytları 0,1,2,3 → 1. sütun ; 4,5,6,7 → 2. sütun
 *
 * Değerler int (0..255) , AesTables'taki gibi byte işaret sorunu yaşanmasın diye
 * 
 * Bütün işlemler diziyi yerinde (in-place) değiştirir
 */

final class AesRound {

    private AesRound() {
    }

    // SubBytes , her baytı S-boxtaki karşılığıyla değiştirir
    // Neden , şifreye karışıklık (confusion) katar , AES'in doğrusal olmayan tek adımı oldugu için
    static void subBytes(int[] state) {
        for (int i = 0; i < 16; i++) {
            state[i] = AesTables.SBOX[state[i]];
        }
    }

    // InvSubBytes , SubBytes'ın tersi , her bayt ters S-box ile eski hâline döner
    static void invSubBytes(int[] state) {
        for (int i = 0; i < 16; i++) {
            state[i] = AesTables.INV_SBOX[state[i]];
        }
    }

    // ShiftRows , satır r , r kadar sola döndürülür (0. satır yerinde kalır)
    // Neden , bir sütundaki baytlar sonraki turda farklı sütunlara dağıldığı için (yayılma)
    static void shiftRows(int[] state) {
        int[] t = state.clone();
        for (int r = 1; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                state[r + 4 * c] = t[r + 4 * ((c + r) % 4)];
            }
        }
    }

    // InvShiftRows , ShiftRows'un tersi , satır r , r kadar sağa döndürülür
    static void invShiftRows(int[] state) {
        int[] t = state.clone();
        for (int r = 1; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                state[r + 4 * ((c + r) % 4)] = t[r + 4 * c];
            }
        }
    }

    // MixColumns , her sütun GF(2^8)'de sabit bir matrisle çarpılır
    // Matris satırları , [02 03 01 01] [01 02 03 01] [01 01 02 03] [03 01 01 02]
    // Neden , bir baytın değişimi sütunun 4 baytına da yayılır (diffusion)
    static void mixColumns(int[] state) {
        for (int c = 0; c < 4; c++) {
            int i = 4 * c;
            int a0 = state[i], a1 = state[i + 1], a2 = state[i + 2], a3 = state[i + 3];
            state[i]     = mul(a0, 2) ^ mul(a1, 3) ^ a2 ^ a3;
            state[i + 1] = a0 ^ mul(a1, 2) ^ mul(a2, 3) ^ a3;
            state[i + 2] = a0 ^ a1 ^ mul(a2, 2) ^ mul(a3, 3);
            state[i + 3] = mul(a0, 3) ^ a1 ^ a2 ^ mul(a3, 2);
        }
    }

    // InvMixColumns , MixColumns'un tersi , ters matris ile çarpılır
    // Ters matris satırları , [0e 0b 0d 09] [09 0e 0b 0d] [0d 09 0e 0b] [0b 0d 09 0e]
    static void invMixColumns(int[] state) {
        for (int c = 0; c < 4; c++) {
            int i = 4 * c;
            int a0 = state[i], a1 = state[i + 1], a2 = state[i + 2], a3 = state[i + 3];
            state[i]     = mul(a0, 0x0e) ^ mul(a1, 0x0b) ^ mul(a2, 0x0d) ^ mul(a3, 0x09);
            state[i + 1] = mul(a0, 0x09) ^ mul(a1, 0x0e) ^ mul(a2, 0x0b) ^ mul(a3, 0x0d);
            state[i + 2] = mul(a0, 0x0d) ^ mul(a1, 0x09) ^ mul(a2, 0x0e) ^ mul(a3, 0x0b);
            state[i + 3] = mul(a0, 0x0b) ^ mul(a1, 0x0d) ^ mul(a2, 0x09) ^ mul(a3, 0x0e);
        }
    }

    // AddRoundKey , durum , o turun 16 baytlık anahtarıyla XOR'lanır
    // Neden , anahtarın şifreye girdiği tek yer ; tersi yine kendisidir (XOR iki kez = eski hâl)
    // roundKey dizisi Adım 2'deki AesKeySchedule.roundKey(w, tur) çıktısıdır
    static void addRoundKey(int[] state, int[] roundKey) {
        for (int i = 0; i < 16; i++) {
            state[i] ^= roundKey[i];
        }
    }

    // xtime , GF(2^8)'de 2 ile çarpma yapılır , 8 bitten taşarsa 0x1b ile XOR'lanır ,
    // Sola 1 kaydır ; taşma olursa (en üst bit 1 ise) 0x1b ile XOR'la ve 8 bitte tut
    static int xtime(int a) {
        int r = a << 1;
        if ((a & 0x80) != 0) {
            r ^= 0x1b;
        }
        return r & 0xff;
    }

    // mul , GF(2^8)'de iki baytın çarpımı (MixColumns ve tersi için)
    // b'nin her biti için : bit 1 ise sonuca a eklenir (XOR) , devamında : a = xtime(a)
    static int mul(int a, int b) {
        int result = 0;
        while (b != 0) {
            if ((b & 1) != 0) {
                result ^= a;
            }
            a = xtime(a);
            b >>= 1;
        }
        return result;
    }
}
