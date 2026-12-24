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

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

public final class KeyUtils {
    static final int AES_BYTES = 16;
    static final int HMAC_BYTES = 32;
    private static final int SALT_BYTES = 32;
    private static final String INFO_PREFIX = "guvenli-haberlesme/v2.2/";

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

    static SessionKeys agree(String algorithm, Method method, PrivateKey ownKey,
            PublicKey peerKey) throws GeneralSecurityException {
        // Kendi ozel anahtarimiz ve diger tarafin acik anahtari kullanilir.
        KeyAgreement agreement = KeyAgreement.getInstance(algorithm);
        agreement.init(ownKey);
        agreement.doPhase(peerKey, true);
        byte[] secret = agreement.generateSecret();
        try {
            return SessionKeys.fromSharedSecret(method, secret);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    static byte[] deriveAesKey(byte[] secret, Method method) throws GeneralSecurityException {
        return derive(secret, method, "aes-128", AES_BYTES);
    }

    static byte[] deriveRecordHmacKey(byte[] secret, Method method)
            throws GeneralSecurityException {
        return derive(secret, method, "record-hmac", HMAC_BYTES);
    }

    static byte[] deriveConfirmKey(byte[] secret, Method method)
            throws GeneralSecurityException {
        return derive(secret, method, "key-confirm", HMAC_BYTES);
    }

    // HKDF-SHA-256. Farkli amac etiketleri ayni sirdan farkli anahtarlar uretir.
    private static byte[] derive(byte[] secret, Method method, String purpose, int length)
            throws GeneralSecurityException {
        var parameters = HKDFParameterSpec.ofExtract()
            .addIKM(secret)
            .addSalt(new byte[SALT_BYTES])
            .thenExpand(info(purpose, method), length);
        return KDF.getInstance("HKDF-SHA256").deriveData(parameters);
    }

    // ASCII("guvenli-haberlesme/v2.2/" + amac) || 0x00 || yontem bayti
    private static byte[] info(String purpose, Method method) {
        byte[] label = (INFO_PREFIX + purpose).getBytes(StandardCharsets.US_ASCII);
        byte[] info = Arrays.copyOf(label, label.length + 2);
        info[info.length - 1] = method.id();
        return info;
    }
}
