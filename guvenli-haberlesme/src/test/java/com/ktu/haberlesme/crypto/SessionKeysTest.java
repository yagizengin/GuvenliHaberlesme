package com.ktu.haberlesme.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

class SessionKeysTest {
    @Test
    void returnsCopiesOfThe16Bytes() throws Exception {
        SecretKey key = KeyUtils.generateAesKey();
        SessionKeys keys = SessionKeys.of(Method.ECDH, key);
        byte[] first = keys.aesKey();
        first[0] ^= 1;
        assertArrayEquals(key.getEncoded(), keys.aesKey());
        assertNotSame(keys.aesKey(), keys.aesKey());
        assertArrayEquals(key.getEncoded(), keys.aesSecretKey().getEncoded());
    }

    @Test
    void rejectsKeysThatAreNot128Bits() {
        assertThrows(IllegalArgumentException.class,
            () -> SessionKeys.of(Method.RSA_2048, new SecretKeySpec(new byte[32], "AES")));
        assertThrows(IllegalArgumentException.class,
            () -> SessionKeys.of(Method.RSA_2048, new SecretKeySpec(new byte[16], "HmacSHA256")));
    }

    @Test
    void destroyClearsAndBlocksAccess() throws Exception {
        SessionKeys keys = SessionKeys.of(Method.DH_2048, KeyUtils.generateAesKey());
        keys.destroy();
        assertTrue(keys.isDestroyed());
        assertThrows(IllegalStateException.class, keys::aesKey);
    }

    @Test
    void toStringDoesNotLeakKey() throws Exception {
        SessionKeys keys = SessionKeys.of(Method.ML_KEM_768, KeyUtils.generateAesKey());
        assertFalse(keys.toString().matches(".*[0-9a-fA-F]{32}.*"));
    }
}
