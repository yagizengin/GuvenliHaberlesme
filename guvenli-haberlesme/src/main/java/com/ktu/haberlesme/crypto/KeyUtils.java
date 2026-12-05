package com.ktu.haberlesme.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

import javax.crypto.KDF;
import javax.crypto.KeyAgreement;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.HKDFParameterSpec;

public final class KeyUtils {
    static final int AES_BYTES = 16;

    private KeyUtils() {}

    public static SecretKey generateAesKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(AES_BYTES * Byte.SIZE);
        return generator.generateKey();
    }

    // X.509 bicimindeki baytlari acik anahtar nesnesine cevirir.
    static PublicKey decodePublicKey(String algorithm, byte[] encoded)
            throws GeneralSecurityException {
        return KeyFactory.getInstance(algorithm)
            .generatePublic(new X509EncodedKeySpec(encoded));
    }

    static SecretKey agree(String algorithm, String method, PrivateKey ownKey,
            PublicKey peerKey) throws GeneralSecurityException {
        // Kendi ozel anahtarimiz ve diger tarafin acik anahtari kullanilir.
        KeyAgreement agreement = KeyAgreement.getInstance(algorithm);
        agreement.init(ownKey);
        agreement.doPhase(peerKey, true);
        byte[] secret = agreement.generateSecret();
        try {
            return deriveAesKey(secret, method);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    static SecretKey deriveAesKey(byte[] secret, String method)
            throws GeneralSecurityException {
        // Iki taraf da ayni yontem etiketini kullanarak 16 bayt turetir.
        byte[] info = ("guvenli-haberlesme/v2/" + method + "/AES-128")
            .getBytes(StandardCharsets.UTF_8);
        var parameters = HKDFParameterSpec.ofExtract()
            .addIKM(secret)
            .thenExpand(info, AES_BYTES);
        return KDF.getInstance("HKDF-SHA256").deriveKey("AES", parameters);
    }
}
