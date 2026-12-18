// Nealyen
package com.ktu.haberlesme.aes;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

// Adım 3 test kısmı , her tur işlemini standarttaki (FIPS-197) örnek şifrelemenin 1. turuyla karşılaştırır
// Bu dosya ne işe yarar : her işlemi ayrı ayrı doğrular , böylece Adım 4'te hata çıkarsa yeri kolayca bulunur
// Ayrıca her işlemin tersinin gerçekten eski hâle döndürdüğü kontrol edilir
class AesRoundTest {

    // FIPS-197 örneğinde 1. turun başındaki durum ve her işlemden sonraki hâli
    private static final String TUR_BASI     = "193de3bea0f4e22b9ac68d2ae9f84808";
    private static final String SUB_SONRASI  = "d42711aee0bf98f1b8b45de51e415230";
    private static final String SHIFT_SONRASI = "d4bf5d30e0b452aeb84111f11e2798e5";
    private static final String MIX_SONRASI  = "046681e5e0cb199a48f8d37a2806264c";
    private static final String TUR1_ANAHTARI = "a0fafe1788542cb123a339392a6c7605";
    private static final String TUR1_SONU    = "a49c7ff2689f352b6b5bea43026a5049";

    // SubBytes (FIPS-197)
    @Test
    void subBytesOrnegi() {
        int[] s = toInts(TUR_BASI);
        AesRound.subBytes(s);
        assertArrayEquals(toInts(SUB_SONRASI), s);
    }

    // ShiftRows (FIPS-197)
    @Test
    void shiftRowsOrnegi() {
        int[] s = toInts(SUB_SONRASI);
        AesRound.shiftRows(s);
        assertArrayEquals(toInts(SHIFT_SONRASI), s);
    }

    // MixColumns (FIPS-197)
    @Test
    void mixColumnsOrnegi() {
        int[] s = toInts(SHIFT_SONRASI);
        AesRound.mixColumns(s);
        assertArrayEquals(toInts(MIX_SONRASI), s);
    }

    // AddRoundKey (FIPS-197) , 1. tur anahtarı Adım 2'nin testindekiyle aynıdır
    @Test
    void addRoundKeyOrnegi() {
        int[] s = toInts(MIX_SONRASI);
        AesRound.addRoundKey(s, toInts(TUR1_ANAHTARI));
        assertArrayEquals(toInts(TUR1_SONU), s);
    }

    // Her ters işlem , ileri işlemi geri alabilmeli
    @Test
    void terslerEskiHaleDondurur() {
        int[] orijinal = toInts(TUR_BASI);

        int[] s = orijinal.clone();
        AesRound.subBytes(s);
        AesRound.invSubBytes(s);
        assertArrayEquals(orijinal, s, "InvSubBytes");

        s = orijinal.clone();
        AesRound.shiftRows(s);
        AesRound.invShiftRows(s);
        assertArrayEquals(orijinal, s, "InvShiftRows");

        s = orijinal.clone();
        AesRound.mixColumns(s);
        AesRound.invMixColumns(s);
        assertArrayEquals(orijinal, s, "InvMixColumns");
    }

    // GF(2^8) çarpma , standarttaki örnek : 57 x 13 = fe , 57 x 02 = ae (FIPS-197)
    @Test
    void gfCarpmaOrnegi() {
        assertEquals(0xfe, AesRound.mul(0x57, 0x13));
        assertEquals(0xae, AesRound.xtime(0x57));
    }

    // Yardımcı , hex metni 0..255 int dizisine çevirir
    private static int[] toInts(String s) {
        int[] out = new int[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
