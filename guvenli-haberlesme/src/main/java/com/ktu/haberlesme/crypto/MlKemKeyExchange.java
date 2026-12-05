package com.ktu.haberlesme.crypto;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Arrays;

import javax.crypto.KEM;
import javax.crypto.SecretKey;

public final class MlKemKeyExchange {
    private static final String ALGORITHM = "ML-KEM-768";

    private MlKemKeyExchange() {}

    // AES anahtari yerelde kalir. Karsi tarafa yalnizca ciphertext gider.
    public record Encapsulation(SecretKey aesKey, byte[] ciphertext) {
        public Encapsulation {
            // Dizi disaridan degistirilemesin diye kopyasi saklanir.
            ciphertext = ciphertext.clone();
        }

        @Override
        public byte[] ciphertext() {
            return ciphertext.clone();
        }
    }

    public static KeyPair generateKeyPair() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();
    }

    public static PublicKey decodePublicKey(byte[] encoded)
            throws GeneralSecurityException {
        return KeyUtils.decodePublicKey(ALGORITHM, encoded);
    }

    public static Encapsulation encapsulate(PublicKey peerKey)
            throws GeneralSecurityException {
        KEM.Encapsulated result = KEM.getInstance(ALGORITHM)
            .newEncapsulator(peerKey)
            .encapsulate();
        return new Encapsulation(deriveAesKey(result.key()), result.encapsulation());
    }

    public static SecretKey decapsulate(PrivateKey ownKey, byte[] ciphertext)
            throws GeneralSecurityException {
        // Alinan kapsulden ayni ortak gizli deger elde edilir.
        SecretKey secret = KEM.getInstance(ALGORITHM)
            .newDecapsulator(ownKey)
            .decapsulate(ciphertext);
        return deriveAesKey(secret);
    }

    private static SecretKey deriveAesKey(SecretKey secret) throws GeneralSecurityException {
        byte[] secretBytes = secret.getEncoded();
        try {
            return KeyUtils.deriveAesKey(secretBytes, ALGORITHM);
        } finally {
            Arrays.fill(secretBytes, (byte) 0);
        }
    }
}
