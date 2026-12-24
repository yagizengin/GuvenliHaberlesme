package com.ktu.haberlesme.crypto;

import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.util.Arrays;
import java.util.Objects;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

/**
 * Bir baglantinin anahtar degisimi sonunda iki uca verilen oturum anahtarlari:
 * AES-128 anahtari (16 bayt), kayit HMAC anahtari (32 bayt) ve KEY_READY
 * etiketinde kullanilan onay anahtari (32 bayt).
 */
public final class SessionKeys {
    private final Method method;
    private final byte[] aesKey;
    private final byte[] recordHmacKey;
    private final byte[] confirmKey;
    private volatile boolean destroyed;

    private SessionKeys(Method method, byte[] aesKey, byte[] recordHmacKey, byte[] confirmKey) {
        this.method = method;
        this.aesKey = aesKey;
        this.recordHmacKey = recordHmacKey;
        this.confirmKey = confirmKey;
    }

    /** DH, ECDH ve ML-KEM: uc anahtar da ortak sirdan turetilir. Secilen methoda göre s-c secilir olumsuzdurumda exception firlatr. */
    static SessionKeys fromSharedSecret(Method method, byte[] secret)
            throws GeneralSecurityException {
        int expectedLength = switch (method) {
            case DH_2048 -> 256;
            case ECDH, ML_KEM_768 -> 32;
            case RSA_2048 -> throw new IllegalArgumentException("RSA transports the AES key");
        };
        if (secret.length != expectedLength) {
            throw new InvalidKeyException("Unexpected shared secret length");
        }
        return new SessionKeys(method,
            KeyUtils.deriveAesKey(secret, method),
            KeyUtils.deriveRecordHmacKey(secret, method),
            KeyUtils.deriveConfirmKey(secret, method));
    }

    /** RSA: tasinan 16 bayt dogrudan AES anahtaridir, diger ikisi ondan turetilir. */
    static SessionKeys fromRsaKey(SecretKey key) throws GeneralSecurityException {
        Objects.requireNonNull(key, "key");
        if (!"AES".equals(key.getAlgorithm())) {
            throw new IllegalArgumentException("Expected an AES key");
        }
        byte[] encoded = key.getEncoded();
        if (encoded == null) {
            throw new IllegalArgumentException("The AES key must be exportable");
        }
        if (encoded.length != KeyUtils.AES_BYTES) {
            throw new IllegalArgumentException("Expected a 16-byte AES key");
        }
        return new SessionKeys(Method.RSA_2048, encoded,
            KeyUtils.deriveRecordHmacKey(encoded, Method.RSA_2048),
            KeyUtils.deriveConfirmKey(encoded, Method.RSA_2048));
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

    /** Guvenli kayitlarin HMAC-SHA-256 etiketi icin 32 baytin kopyasi. */
    public byte[] recordHmacKey() {
        checkNotDestroyed();
        return recordHmacKey.clone();
    }

    /** KEY_READY etiketi icin 32 baytin kopyasi. */
    public byte[] confirmKey() {
        checkNotDestroyed();
        return confirmKey.clone();
    }

    /** Baglanti kapaninca anahtar baytlari sifirlanir. */
    public void destroy() {
        destroyed = true;
        Arrays.fill(aesKey, (byte) 0);
        Arrays.fill(recordHmacKey, (byte) 0);
        Arrays.fill(confirmKey, (byte) 0);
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
        // Anahtar baytlari loga dusmesin die.
        return "SessionKeys[" + method + (destroyed ? ", destroyed]" : "]");
    }
}
