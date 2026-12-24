// Nealyen
package com.ktu.haberlesme.aes;

import java.util.Arrays;

/*
Adım 6 : AES blockdaki her 16 bayt lık veriyi alır burda işler ve CBC modunda zincirler , veri 16 nın katı değilse PKCS#7 dolgusu ekler
*
* Bu dosya ne işe yarar :
* Uzun veriyi (mesaj, PDF parçası) AES-128 ile şifreler ve çözer
* AES tek seferde sadece 16 bayt işler , veri 16 baytlık bloklara bölünür ve CBC moduyla zincirlenir
* Veri 16 nın katı değilse sona PKCS#7 dolgusu eklenir , çözmüde kontrol edilip atılır
* Kim kullanır , SessionCrypto katmanı (HMAC orada , burda sadece şifreleme var)
* Bu dosyanın kullandığı sınıflar , AesKeySchedule (anahtar genişletme) ve AesBlock (tek blok)
*/

/**
 * AES-128 CBC + PKCS#7 (FIPS-197 , NIST SP 800-38A)
 * 
 * crypto cagırılsın diye public , diğer aes sınıfları pakette içinde kalır
 * 
 */
public final class AesCbc {

    private static final int BLOCK = AesBlock.BLOCK_BYTES; // 16

    private AesCbc() {
    }

    // Şifreleme , önce dolgu eklenir , sonra her blok bir önceki şifreli blokla XOR lanıp şifrelenir
    // İlk blokta "önceki blok" yerine baslangıc vektoru kullanılır
    // Neden? , aynı düz metin blokları farklı şifreli bloklara dönüşür , desen görünmez
    public static byte[] encryptCbc(byte[] key, byte[] iv, byte[] data) {
        checkIv(iv);
        if (data == null) {
            throw new IllegalArgumentException("Veri boş (null) olamaz");
        }
        int[] w = AesKeySchedule.expandKey(key);
        byte[] padded = pad(data);
        byte[] out = new byte[padded.length];

        byte[] prev = iv.clone();
        for (int off = 0; off < padded.length; off += BLOCK) {
            byte[] block = Arrays.copyOfRange(padded, off, off + BLOCK);
            xorInto(block, prev);                                   // düz blok XOR önceki şifreli blok (ilkinde IV)
            byte[] enc = AesBlock.encryptBlock(w, block);
            System.arraycopy(enc, 0, out, off, BLOCK);
            prev = enc;                                             // sonraki blok previ kullanır
        }
        return out;
    }

    // Çözme : her blok çözülür , sonra bir önceki şifreli blokla (ilkinde IV(baslangıc vektoru)) XORl anır
    // En sonda dolgu kontrol edilip atılır
    public static byte[] decryptCbc(byte[] key, byte[] iv, byte[] data) {
        checkIv(iv);
        if (data == null || data.length == 0 || data.length % BLOCK != 0) {
            throw new IllegalArgumentException("Şifreli veri 16 nın katı olmalı ve boş olmamalı");
        }
        int[] w = AesKeySchedule.expandKey(key);
        byte[] out = new byte[data.length];

        byte[] prev = iv.clone();
        for (int off = 0; off < data.length; off += BLOCK) {
            byte[] block = Arrays.copyOfRange(data, off, off + BLOCK);
            byte[] dec = AesBlock.decryptBlock(w, block);
            xorInto(dec, prev);                                 // çözülen blok XOR , önceki bloksa şifrelidir
            System.arraycopy(dec, 0, out, off, BLOCK);
            prev = block;
        }
        return unpad(out);
    }

    // PKCS#7 dolgu , eksik bayt sayısı n ise sona n tane , n değerli bayt eklenir (n = 1-16)
    // Veri zaten 16 nın katıysa yine tam bir blok (16 tane 0x10) eklenir 
    static byte[] pad(byte[] data) {
        int n = BLOCK - (data.length % BLOCK);
        byte[] out = Arrays.copyOf(data, data.length + n);
        Arrays.fill(out, data.length, out.length, (byte) n);
        return out;
    }

    // PKCS#7 dolgu atma , son bayt n oldugunda (1-16) ve (son n baytın hepsi n olmalı) , değilse hata verir
    // Not , gerçek kullanımda HMAC daha önce dogrulanır , bozuk veri buraya hiç gelmez (SessionCrypto)
    static byte[] unpad(byte[] data) {
        int n = data[data.length - 1] & 0xff;
        if (n < 1 || n > BLOCK) {
            throw new IllegalArgumentException("Geçersiz dolgu");
        }
        for (int i = data.length - n; i < data.length; i++) {
            if ((data[i] & 0xff) != n) {
                throw new IllegalArgumentException("Geçersiz dolgu");
            }
        }
        return Arrays.copyOf(data, data.length - n);
    }

    // baslangıc vektoru ,IV, 16 bayt olmalı , her kayıtta yeniden ve rastgele üretilir (bunu SessionCrypto yapıyor)
    private static void checkIv(byte[] iv) {
        if (iv == null || iv.length != BLOCK) {
            throw new IllegalArgumentException("IV 16 bayt olmalı");
        }
    }

    // a = a XOR b (16 bayt)
    private static void xorInto(byte[] a, byte[] b) {
        for (int i = 0; i < BLOCK; i++) {
            a[i] ^= b[i];
        }
    }
}
