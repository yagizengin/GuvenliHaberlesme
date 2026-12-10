package com.ktu.haberlesme.crypto;

import java.util.Arrays;
import java.util.Objects;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

/**
 * Bir baglantinin anahtar degisimi sonunda iki uca verilen oturum anahtari.
 * Su an yalnizca manuel AES-128'in kullanacagi 16 bayt tutulur.
 */
public final class SessionKeys {
    private final Method method;
    private final byte[] aesKey;
    private volatile boolean destroyed;

    private SessionKeys(Method method, byte[] aesKey) {
        this.method = Objects.requireNonNull(method, "method");
        if (aesKey.length != KeyUtils.AES_BYTES) {
            throw new IllegalArgumentException("Expected a 16-byte AES key");
        }
        this.aesKey = aesKey;
    }

    public static SessionKeys of(Method method, SecretKey key) {
        Objects.requireNonNull(key, "key");
        if (!"AES".equals(key.getAlgorithm())) {
            throw new IllegalArgumentException("Expected an AES key");
        }
        byte[] encoded = key.getEncoded();
        if (encoded == null) {
            throw new IllegalArgumentException("The AES key must be exportable");
        }
        return new SessionKeys(method, encoded);
    }

    public Method method() {
        return method;
    }

    /** Manuel AES koduna verilecek 16 baytin kopyasi. */
    public byte[] aesKey() {
        checkNotDestroyed();
        return aesKey.clone();
    }

    /** JDK Cipher ile karsilastirma yapmak icin ayni anahtar. */
    public SecretKey aesSecretKey() {
        checkNotDestroyed();
        return new SecretKeySpec(aesKey, "AES");
    }

    /** Baglanti kapaninca anahtar baytlari sifirlanir. */
    public void destroy() {
        destroyed = true;
        Arrays.fill(aesKey, (byte) 0);
    }

    public boolean isDestroyed() {
        return destroyed;
    }

    private void checkNotDestroyed() {
        if (destroyed) {
            throw new IllegalStateException("Session keys were destroyed");
        }
    }

    @Override
    public String toString() {
        // Anahtar baytlari loga dusmesin.
        return "SessionKeys[" + method + (destroyed ? ", destroyed]" : "]");
    }
}
