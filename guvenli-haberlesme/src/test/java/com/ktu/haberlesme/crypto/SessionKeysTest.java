package com.ktu.haberlesme.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.security.InvalidKeyException;
import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

class SessionKeysTest {
    // Beklenen degerler KEY_EXCHANGE.md, "HKDF-SHA-256 test vektorleri" bolumundendir.
    @Test
    void rsaKeysMatchDocumentedVectors() throws Exception {
        String transported = "000102030405060708090a0b0c0d0e0f";
        SessionKeys keys = SessionKeys.fromRsaKey(new SecretKeySpec(bytes(transported), "AES"));
        assertEquals(Method.RSA_2048, keys.method());
        assertEquals(transported, hex(keys.aesKey()));
        assertEquals("ec78058582a82d4d27740e2d6ecbf1802b34e62ff6dab238449bb8654e719fd9",
            hex(keys.recordHmacKey()));
        assertEquals("ceb0e69d718d5b13d9c1ad08e43754603f3f39bfeadd7ee60fba7a0edfc0bb77",
            hex(keys.confirmKey()));
    }

    @Test
    void ecdhKeysMatchDocumentedVectors() throws Exception {
        SessionKeys keys = SessionKeys.fromSharedSecret(Method.ECDH, bytes(
            "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"));
        assertEquals("2ad999aec31920b64f228d38a93e145f", hex(keys.aesKey()));
        assertEquals("bdd95acdaa10e968752c11c85266d80925705b2bb8606d796a90c2c734ad561e",
            hex(keys.recordHmacKey()));
        assertEquals("413aceb744739de9c851c808f07a7bbaf9539e97157a5003bf625841b199eb04",
            hex(keys.confirmKey()));
    }

    @Test
    void methodIdsMatchProtocol() {
        assertEquals(0x01, Method.RSA_2048.id());
        assertEquals(0x02, Method.DH_2048.id());
        assertEquals(0x03, Method.ECDH.id());
        assertEquals(0x04, Method.ML_KEM_768.id());
    }

    @Test
    void sameSecretGivesDifferentKeysForDifferentMethods() throws Exception {
        byte[] secret = new byte[32];
        SessionKeys ecdh = SessionKeys.fromSharedSecret(Method.ECDH, secret);
        SessionKeys mlKem = SessionKeys.fromSharedSecret(Method.ML_KEM_768, secret);
        assertFalse(Arrays.equals(ecdh.aesKey(), mlKem.aesKey()));
        assertFalse(Arrays.equals(ecdh.recordHmacKey(), mlKem.recordHmacKey()));
        assertFalse(Arrays.equals(ecdh.confirmKey(), mlKem.confirmKey()));
    }

    @Test
    void returnsCopiesOfTheKeys() throws Exception {
        SecretKey key = KeyUtils.generateAesKey();
        SessionKeys keys = SessionKeys.fromRsaKey(key);
        byte[] first = keys.aesKey();
        first[0] ^= 1;
        assertArrayEquals(key.getEncoded(), keys.aesKey());
        assertArrayEquals(key.getEncoded(), keys.aesSecretKey().getEncoded());
        assertNotSame(keys.aesKey(), keys.aesKey());
        assertNotSame(keys.recordHmacKey(), keys.recordHmacKey());
        assertNotSame(keys.confirmKey(), keys.confirmKey());
    }

    @Test
    void rejectsInvalidTransportedKeys() {
        assertThrows(IllegalArgumentException.class,
            () -> SessionKeys.fromRsaKey(new SecretKeySpec(new byte[32], "AES")));
        assertThrows(IllegalArgumentException.class,
            () -> SessionKeys.fromRsaKey(new SecretKeySpec(new byte[16], "HmacSHA256")));
    }

    @Test
    void rejectsInvalidSharedSecrets() {
        assertThrows(InvalidKeyException.class,
            () -> SessionKeys.fromSharedSecret(Method.DH_2048, new byte[255]));
        assertThrows(InvalidKeyException.class,
            () -> SessionKeys.fromSharedSecret(Method.ECDH, new byte[31]));
        assertThrows(IllegalArgumentException.class,
            () -> SessionKeys.fromSharedSecret(Method.RSA_2048, new byte[16]));
    }

    @Test
    void destroyClearsAllKeysAndBlocksAccess() throws Exception {
        SessionKeys keys = SessionKeys.fromSharedSecret(Method.DH_2048, new byte[256]);
        keys.destroy();
        assertTrue(keys.isDestroyed());
        assertThrows(IllegalStateException.class, keys::aesKey);
        assertThrows(IllegalStateException.class, keys::aesSecretKey);
        assertThrows(IllegalStateException.class, keys::recordHmacKey);
        assertThrows(IllegalStateException.class, keys::confirmKey);
        assertArrayEquals(new byte[16], storedBytes(keys, "aesKey"));
        assertArrayEquals(new byte[32], storedBytes(keys, "recordHmacKey"));
        assertArrayEquals(new byte[32], storedBytes(keys, "confirmKey"));
    }

    @Test
    void toStringDoesNotLeakKey() throws Exception {
        SessionKeys keys = SessionKeys.fromRsaKey(KeyUtils.generateAesKey());
        assertFalse(keys.toString().matches(".*[0-9a-fA-F]{32}.*"));
    }

    // Erisim kapandigi icin silinen baytlar dogrudan alandan okunur.
    private static byte[] storedBytes(SessionKeys keys, String name) throws Exception {
        Field field = SessionKeys.class.getDeclaredField(name);
        field.setAccessible(true);
        return (byte[]) field.get(keys);
    }

    private static byte[] bytes(String hex) {
        return HexFormat.of().parseHex(hex);
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
