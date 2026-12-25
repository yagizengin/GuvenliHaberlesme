package com.ktu.haberlesme.crypto;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.Objects;

import javax.crypto.SecretKey;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

/**
 * Secilen yontemle bir baglantinin uc oturum anahtarini kurar.
 *
 * <p>Sinif soketi ve MessageType'i bilmez. Mesajlari {@link Channel} uzerinden
 * yollar. Sunucu ve istemci entegrasyonunda Channel, {@link Step#PUBLIC} icin
 * KEY_PUBLIC, {@link Step#DATA} icin KEY_DATA cercevesini yazip okuyacak.
 * KEY_START ve KEY_READY bu arayuzun disinda, baglanti katmaninda kalir.
 *
 * <p>Akis (KEY_EXCHANGE.md ile ayni sirada):
 * <pre>
 * RSA_2048    sunucu PUBLIC(RSA acik anahtar)   istemci DATA(OAEP ile sifreli AES anahtari, 256 bayt)
 * DH_2048     sunucu PUBLIC(DH acik anahtar)    istemci PUBLIC(DH acik anahtar)
 * ECDH        sunucu PUBLIC(EC acik anahtar)    istemci PUBLIC(EC acik anahtar)
 * ML_KEM_768  sunucu PUBLIC(ML-KEM acik anahtar) istemci DATA(kapsul, 1088 bayt)
 * </pre>
 */
public interface KeyExchange {

    /** Ag uzerinde tasinan anahtar degisimi mesajinin turu. */
    enum Step {
        /** Acik anahtar, onerilen cerceve adi KEY_PUBLIC. */
        PUBLIC,
        /** Sifreli AES anahtari veya kapsul, onerilen cerceve adi KEY_DATA. */
        DATA
    }

    /** Anahtar degisimi mesajlarini karsi uca tasiyan katman. */
    interface Channel {
        void send(Step step, byte[] payload) throws IOException;

        /**
         * Siradaki mesaji okur. Gelen mesajin turu {@code expected} degilse
         * {@link java.net.ProtocolException} atar.
         */
        byte[] receive(Step expected) throws IOException;

        /**
         * Bu ucun kendi anahtar uretiminin suresi, uretim biter bitmez bildirilir.
         * Sunucuda her yontemde anahtar cifti uretimidir. Istemcide RSA icin AES
         * anahtari, DH ve ECDH icin anahtar cifti, ML-KEM icin kapsullemedir
         * (ortak sirdan oturum anahtarlarinin turetilmesi dahil).
         */
        default void keyGenerated(long nanos) {}
    }

    Method method();

    SessionKeys establishServer(Channel channel) throws IOException, GeneralSecurityException;

    SessionKeys establishClient(Channel channel) throws IOException, GeneralSecurityException;

    static KeyExchange forMethod(Method method) {
        Objects.requireNonNull(method, "method");
        return switch (method) {
            case RSA_2048 -> Rsa.INSTANCE;
            case DH_2048 -> Dh.INSTANCE;
            case ECDH -> Ecdh.INSTANCE;
            case ML_KEM_768 -> MlKem.INSTANCE;
        };
    }

    // Yontemlerin akislari. Durum tutmazlar, her cagri yeni anahtar uretir.

    enum Rsa implements KeyExchange {
        INSTANCE;

        @Override
        public Method method() {
            return Method.RSA_2048;
        }

        @Override
        public SessionKeys establishServer(Channel channel)
                throws IOException, GeneralSecurityException {
            long start = System.nanoTime();
            KeyPair pair = RsaKeyExchange.generateKeyPair();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.PUBLIC, pair.getPublic().getEncoded());
            byte[] encryptedKey = channel.receive(Step.DATA);
            SecretKey aesKey = RsaKeyExchange.decryptAesKey(encryptedKey, pair.getPrivate());
            return SessionKeys.fromRsaKey(aesKey);
        }

        @Override
        public SessionKeys establishClient(Channel channel)
                throws IOException, GeneralSecurityException {
            PublicKey serverKey = RsaKeyExchange.decodePublicKey(channel.receive(Step.PUBLIC));
            long start = System.nanoTime();
            SecretKey aesKey = KeyUtils.generateAesKey();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.DATA, RsaKeyExchange.encryptAesKey(aesKey, serverKey));
            return SessionKeys.fromRsaKey(aesKey);
        }
    }

    enum Dh implements KeyExchange {
        INSTANCE;

        @Override
        public Method method() {
            return Method.DH_2048;
        }

        @Override
        public SessionKeys establishServer(Channel channel)
                throws IOException, GeneralSecurityException {
            long start = System.nanoTime();
            KeyPair pair = DhKeyExchange.generateKeyPair();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.PUBLIC, pair.getPublic().getEncoded());
            PublicKey clientKey = DhKeyExchange.decodePublicKey(channel.receive(Step.PUBLIC));
            return DhKeyExchange.deriveSessionKeys(pair.getPrivate(), clientKey);
        }

        @Override
        public SessionKeys establishClient(Channel channel)
                throws IOException, GeneralSecurityException {
            PublicKey serverKey = DhKeyExchange.decodePublicKey(channel.receive(Step.PUBLIC));
            long start = System.nanoTime();
            KeyPair pair = DhKeyExchange.generateKeyPair();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.PUBLIC, pair.getPublic().getEncoded());
            return DhKeyExchange.deriveSessionKeys(pair.getPrivate(), serverKey);
        }
    }

    enum Ecdh implements KeyExchange {
        INSTANCE;

        @Override
        public Method method() {
            return Method.ECDH;
        }

        @Override
        public SessionKeys establishServer(Channel channel)
                throws IOException, GeneralSecurityException {
            long start = System.nanoTime();
            KeyPair pair = EcdhKeyExchange.generateKeyPair();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.PUBLIC, pair.getPublic().getEncoded());
            PublicKey clientKey = EcdhKeyExchange.decodePublicKey(channel.receive(Step.PUBLIC));
            return EcdhKeyExchange.deriveSessionKeys(pair.getPrivate(), clientKey);
        }

        @Override
        public SessionKeys establishClient(Channel channel)
                throws IOException, GeneralSecurityException {
            PublicKey serverKey = EcdhKeyExchange.decodePublicKey(channel.receive(Step.PUBLIC));
            long start = System.nanoTime();
            KeyPair pair = EcdhKeyExchange.generateKeyPair();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.PUBLIC, pair.getPublic().getEncoded());
            return EcdhKeyExchange.deriveSessionKeys(pair.getPrivate(), serverKey);
        }
    }

    enum MlKem implements KeyExchange {
        INSTANCE;

        @Override
        public Method method() {
            return Method.ML_KEM_768;
        }

        @Override
        public SessionKeys establishServer(Channel channel)
                throws IOException, GeneralSecurityException {
            long start = System.nanoTime();
            KeyPair pair = MlKemKeyExchange.generateKeyPair();
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.PUBLIC, pair.getPublic().getEncoded());
            byte[] ciphertext = channel.receive(Step.DATA);
            return MlKemKeyExchange.decapsulate(pair.getPrivate(), ciphertext);
        }

        @Override
        public SessionKeys establishClient(Channel channel)
                throws IOException, GeneralSecurityException {
            PublicKey serverKey = MlKemKeyExchange.decodePublicKey(channel.receive(Step.PUBLIC));
            long start = System.nanoTime();
            MlKemKeyExchange.Encapsulation result = MlKemKeyExchange.encapsulate(serverKey);
            channel.keyGenerated(System.nanoTime() - start);
            channel.send(Step.DATA, result.ciphertext());
            return result.sessionKeys();
        }
    }
}
