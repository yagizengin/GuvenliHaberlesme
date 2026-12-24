// Nealyen
package com.ktu.haberlesme.aes;

import java.util.Arrays;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

// Adım 7 test kısmı , bizim manuel AES imizi Java nın hazır AES i (JDK , javax.crypto) ile karşılaştırır
// Bu dosya ne işe yarar , aynı anahtar , IV ve veriyle iki tarafın bayt bayt aynı sonucu verdiğini gösterir mi diye bakar
// Ayrıca rapordaki üç farkı (dolgu , çalışma modu , IV) birer testle gösterir



// NOT : IV = Initialization Vector (başlangıç vektörü) , CBC de ilk bloğun XOR landığı 16 baytlık rastgele değerdir
class AesJdkCompareTest {

    private static final Random RND = new Random(2026);

    // 1) Aynı girdi , aynı çıktı : 0-100 bayt arası her uzunlukta ve birkaç büyük boyutta
    // Bizim encryptCbc ile JDK nın AES/CBC/PKCS5Padding çıktısı bayt bayt aynı olmalı
    // Çapraz çözme yapılabilmeli , JDK nın şifrelediğini biz , bizim şifrelediğimizi JDK çözebilmeli
    @Test
    void jdkIleAyniSonuc() throws Exception {
        int[] boyutlar = new int[106];
        for (int i = 0; i <= 100; i++) {
            boyutlar[i] = i;
        }
        boyutlar[101] = 1000;
        boyutlar[102] = 4096;
        boyutlar[103] = 65536;      // PDF parçasının en büyük boyutu 
        boyutlar[104] = 65537;
        boyutlar[105] = 100000;

        for (int len : boyutlar) {
            byte[] key = rastgele(16);
            byte[] iv = rastgele(16);
            byte[] veri = rastgele(len);

            byte[] bizim = AesCbc.encryptCbc(key, iv, veri);
            byte[] jdk = jdkCbc(Cipher.ENCRYPT_MODE, key, iv, veri);
            assertArrayEquals(jdk, bizim, "şifreleme , uzunluk " + len);

            assertArrayEquals(veri, AesCbc.decryptCbc(key, iv, jdk), "biz çözüyoruz , uzunluk " + len);
            assertArrayEquals(veri, jdkCbc(Cipher.DECRYPT_MODE, key, iv, bizim), "JDK çözüyor , uzunluk " + len);
        }
    }

    // 2) Dolgu (padding) farkı
    // JDK da adı "PKCS5Padding" ama 16 baytlık AES bloklarında yaptığı iş PKCS#7 ile aynıdır
    // Dolgu kapatılırsa (NoPadding) 16 nın katı olmayan veri hiç şifrelenemez , 16 nın katı olan veride ise bizim çıktı sondaki tam dolgu bloğu(16 bayt) uzunlugunda olur
    @Test
    void dolguFarki() throws Exception {
        byte[] key = rastgele(16);
        byte[] iv = rastgele(16);

        byte[] veri13 = rastgele(13);
        assertThrows(IllegalBlockSizeException.class,
                () -> jdk("AES/CBC/NoPadding", Cipher.ENCRYPT_MODE, key, iv, veri13));

        byte[] veri32 = rastgele(32);
        byte[] dolgusuz = jdk("AES/CBC/NoPadding", Cipher.ENCRYPT_MODE, key, iv, veri32);
        byte[] bizim = AesCbc.encryptCbc(key, iv, veri32);
        assertEquals(32, dolgusuz.length);
        assertEquals(48, bizim.length);
        assertArrayEquals(dolgusuz, Arrays.copyOf(bizim, 32));   
        // ilk 32 bayt aynı , fark sadece dolgu bloğunda var
    }

    // 3) Çalışma modu farkı , ECB ve CBC
    // ECB (Electronic Codebook) her bloğu ayrı şifreler , aynı iki blok aynı şifreli bloğa dönüşür  (desen görünür halde)
    // CBC (Cipher Block Chaining) blokları zincirlediği için aynı iki blok farklı çıkmak zorundadır (desen görünmez haldedir)
    @Test
    void modFarki() throws Exception {
        byte[] key = rastgele(16);
        byte[] iv = rastgele(16);
        byte[] ikiAyniBlok = new byte[32];                        // iki blok , ikisi de sıfır , ECB de aynı şifreli blok çıkacak , CBC de farklı çıkacak

        byte[] ecb = jdk("AES/ECB/NoPadding", Cipher.ENCRYPT_MODE, key, null, ikiAyniBlok);
        assertArrayEquals(Arrays.copyOfRange(ecb, 0, 16), Arrays.copyOfRange(ecb, 16, 32));

        byte[] cbc = AesCbc.encryptCbc(key, iv, ikiAyniBlok);
        assertFalse(Arrays.equals(Arrays.copyOfRange(cbc, 0, 16), Arrays.copyOfRange(cbc, 16, 32)));

        // ECB nin her bloğu , bizim tek blok şifrelememizle (Adım 4deki işlemler) aynıdır
        int[] w = AesKeySchedule.expandKey(key);
        assertArrayEquals(Arrays.copyOf(ecb, 16), AesBlock.encryptBlock(w, new byte[16]));
    }

    // 4) başlangıc vektoru -IV- farkı
    // Aynı anahtar ve veri , farklı IV ile tamamen farklı şifreli metin verir ; aynı IV ile hep aynısını verir Bu yüzden her kayıtta yeni ve rastgele IV üretilir 
    // yoksa aynı mesajın tekrar gönderildiği anlaşılır
    // JDK ya IV verilmezse kendisi rastgele üretir , karşılaştırmada o IV bizim tarafımızda da olmalıdır
    @Test
    void ivFarki() throws Exception {
        byte[] key = rastgele(16);
        byte[] veri = rastgele(40);
        byte[] iv1 = rastgele(16);
        byte[] iv2 = rastgele(16);

        assertFalse(Arrays.equals(AesCbc.encryptCbc(key, iv1, veri), AesCbc.encryptCbc(key, iv2, veri)));
        assertArrayEquals(AesCbc.encryptCbc(key, iv1, veri), AesCbc.encryptCbc(key, iv1, veri));

        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));   // ***IV verilmedi
        byte[] jdkSifreli = c.doFinal(veri);
        byte[] jdkIv = c.getIV();                                               // JDK nın kendi ürettiği IV
        assertEquals(16, jdkIv.length);
        assertArrayEquals(jdkSifreli, AesCbc.encryptCbc(key, jdkIv, veri));
    }

    // Yardımcı , JDK ile AES/CBC/PKCS5Padding
    private static byte[] jdkCbc(int mod, byte[] key, byte[] iv, byte[] veri) throws Exception {
        return jdk("AES/CBC/PKCS5Padding", mod, key, iv, veri);
    }

    // Yardımcı , JDK ile istenen dönüşüm (algoritma/mod/dolgu) , ECB de IV yok (null)
    private static byte[] jdk(String donusum, int mod, byte[] key, byte[] iv, byte[] veri) throws Exception {
        Cipher c = Cipher.getInstance(donusum);
        SecretKeySpec k = new SecretKeySpec(key, "AES");
        if (iv == null) {
            c.init(mod, k);
        } else {
            c.init(mod, k, new IvParameterSpec(iv));
        }
        return c.doFinal(veri);
    }

    // Yardımcı , sabit tohumlu (seed) rastgele bayt , test her seferinde aynı değerleri deniyor
    private static byte[] rastgele(int n) {
        byte[] b = new byte[n];
        RND.nextBytes(b);
        return b;
    }
}
