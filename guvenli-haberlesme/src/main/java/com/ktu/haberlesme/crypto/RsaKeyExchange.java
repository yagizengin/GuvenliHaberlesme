package com.ktu.haberlesme.crypto;

import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

public final class RsaKeyExchange {
    private static final int RSA_BITS = 2048;
    // Sifreleme ve acma islemleri ayni OAEP ayarlarini kullanir.
    private static final OAEPParameterSpec OAEP = new OAEPParameterSpec(
        "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT
    );

    private RsaKeyExchange() {}

    public static KeyPair generateKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(RSA_BITS);
        return generator.generateKeyPair();
    }

    public static PublicKey decodePublicKey(byte[] encoded)
            throws GeneralSecurityException {
        PublicKey key = KeyUtils.decodePublicKey("RSA", encoded);
        validateKey(key);
        return key;
    }

    public static byte[] encryptAesKey(SecretKey aesKey, PublicKey publicKey)
            throws GeneralSecurityException {
        validateKey(publicKey);
        if (!"AES".equals(aesKey.getAlgorithm())) {
            throw new InvalidKeyException("Expected an AES key");
        }

        byte[] keyBytes = aesKey.getEncoded();
        if (keyBytes == null) {
            throw new InvalidKeyException("The AES key must be exportable");
        }

        try {
            if (keyBytes.length != KeyUtils.AES_BYTES) {
                throw new InvalidKeyException("Expected a 16-byte AES key");
            }
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey, OAEP);
            // 16 baytlik AES anahtarindan 256 baytlik sifreli sonuc cikar.
            return cipher.doFinal(keyBytes);
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    public static SecretKey decryptAesKey(byte[] encryptedKey, PrivateKey privateKey)
            throws GeneralSecurityException {
        validateKey(privateKey);
        if (encryptedKey.length != RSA_BITS / Byte.SIZE) {
            throw new InvalidKeyException("Expected a 256-byte RSA ciphertext");
        }

        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
        cipher.init(Cipher.DECRYPT_MODE, privateKey, OAEP);
        // Sunucu ozel anahtariyla ilk AES anahtarini geri alir.
        byte[] keyBytes = cipher.doFinal(encryptedKey);
        try {
            if (keyBytes.length != KeyUtils.AES_BYTES) {
                throw new InvalidKeyException("Expected a 16-byte AES key");
            }
            return new SecretKeySpec(keyBytes, "AES");
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    private static void validateKey(Key key) throws InvalidKeyException {
        if (!(key instanceof RSAKey rsaKey) || rsaKey.getModulus().bitLength() != RSA_BITS) {
            throw new InvalidKeyException("Expected an RSA-2048 key");
        }
    }
}
