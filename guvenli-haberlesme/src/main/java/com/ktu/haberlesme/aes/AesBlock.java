// Nealyen
package com.ktu.haberlesme.aes;

/*
Adım 4 :
* Bu dosya ne işe yarar :
* AES in asıl işini , 16 baytlık bir bloğu şifreler ve şifreli bloğu geri çözer
* Yeni bir hesaplama kısmı yok , Adım 2 (tur anahtarları) ve Adım 3 (tur işlemleri) burada doğru sırayla gerçekleştirilir
* Kim kullanacak : Adım 6 daki CBC , uzun veriyi 16 baytlık parçalara bölüp her parça için çağıracak
* Bu dosyanın kullandığı sınıflar : AesKeySchedule (tur anahtarları) ve AesRound (tur işlemleri)
*/

/**
 * AES-128 tek blok şifreleme / çözme (FIPS-197)
 *
 * w parametresi : AesKeySchedule.expandKey(anahtar) çıktısı , yani 11 tur anahtarının hepsi (176 bayt)
 * Anahtar her blokta yeniden genişletilmesin diye dışarıda tekde hesaplanır ve buraya gonderilir
 */

/*
 Not :
 SubBytes    = s-boxda yerine koyma islemi
 ShiftRows   = 4 satır satır id si kadar sol tarafa kaydırılır 
 mix columns = her sutun bi kurala gore carpılır ve karıştırılır
 AddRoundKey = Tur anahtarıyla Xor yapılır
*/

final class AesBlock {

    static final int BLOCK_BYTES = 16;

    private AesBlock() {
    }

    // Şifreleme , düz bloğu alır , şifreli bloğu döndürür (FIPS-197)

    //  Başta blok , anahtarın kendisiyle (tur anahtarı 0) XOR lanır
    //  Tur 1-9 , her turda 4 işlem yapılır : SubBytes , ShiftRows , MixColumns , AddRoundKey
    //  Tur 10 , MixColumns yapılmaz : SubBytes , ShiftRows , AddRoundKey
    //  son turda MixColumns güvenliğe bir şey katmaz , standart böyle tanımlıdır
    static byte[] encryptBlock(int[] w, byte[] in) {
        int[] state = toState(in);

        AesRound.addRoundKey(state, AesKeySchedule.roundKey(w, 0));

        for (int round = 1; round < AesKeySchedule.ROUNDS; round++) {
            AesRound.subBytes(state);
            AesRound.shiftRows(state);
            AesRound.mixColumns(state);
            AesRound.addRoundKey(state, AesKeySchedule.roundKey(w, round));
        }

        AesRound.subBytes(state);
        AesRound.shiftRows(state);
        AesRound.addRoundKey(state, AesKeySchedule.roundKey(w, AesKeySchedule.ROUNDS));

        return toBytes(state);
    }

    // Çözme : şifreli bloğu alır , düz bloğu geri döndürür (FIPS-197)
    
    // Şifrelemede yapılanlar sondan başa doğru , her işlemin tersiyle yapılır
    // Başta son tur anahtarıyla (10.) XOR lanır
    // Tur 9-1 , her turda : InvShiftRows , InvSubBytes , AddRoundKey , InvMixColumns
    // En son : InvShiftRows , InvSubBytes , AddRoundKey (0. tur anahtarıyla) , düz blok geri gelir
    static byte[] decryptBlock(int[] w, byte[] in) {
        int[] state = toState(in);

        AesRound.addRoundKey(state, AesKeySchedule.roundKey(w, AesKeySchedule.ROUNDS));

        for (int round = AesKeySchedule.ROUNDS - 1; round >= 1; round--) {
            AesRound.invShiftRows(state);
            AesRound.invSubBytes(state);
            AesRound.addRoundKey(state, AesKeySchedule.roundKey(w, round));
            AesRound.invMixColumns(state);
        }

        AesRound.invShiftRows(state);
        AesRound.invSubBytes(state);
        AesRound.addRoundKey(state, AesKeySchedule.roundKey(w, 0));

        return toBytes(state);
    }

    // Gelen 16 baytı 0-255 arası int lere çevirir (Adım 3 teki işlemler int ile çalışıyor)
    // Blok 16 bayt değilse hata verir , AES her seferinde tam 16 bayt işler
    private static int[] toState(byte[] in) {
        if (in == null || in.length != BLOCK_BYTES) {
            throw new IllegalArgumentException("AES bloğu 16 bayt olmalı");
        }
        int[] state = new int[BLOCK_BYTES];
        for (int i = 0; i < BLOCK_BYTES; i++) {
            state[i] = in[i] & 0xff;
        }
        return state;
    }

    // İşlem bitince int leri tekrar byte dizisine çevirir
    private static byte[] toBytes(int[] state) {
        byte[] out = new byte[BLOCK_BYTES];
        for (int i = 0; i < BLOCK_BYTES; i++) {
            out[i] = (byte) state[i];
        }
        return out;
    }
}
