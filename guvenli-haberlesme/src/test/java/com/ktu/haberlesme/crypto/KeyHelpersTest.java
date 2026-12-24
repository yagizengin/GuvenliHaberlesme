package com.ktu.haberlesme.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import javax.crypto.SecretKey;
import javax.crypto.interfaces.DHPublicKey;
import javax.crypto.spec.DHPublicKeySpec;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Yardimci siniflarin bozuk veya yanlis parametreli girdileri reddettigi denenir. */
class KeyHelpersTest {

    @Nested
    class Rsa {
        @Test
        void encryptedKeyIs256BytesAndRoundTrips() throws Exception {
            KeyPair server = RsaKeyExchange.generateKeyPair();
            SecretKey aesKey = KeyUtils.generateAesKey();
            byte[] wire = RsaKeyExchange.encryptAesKey(aesKey,
                RsaKeyExchange.decodePublicKey(server.getPublic().getEncoded()));
            assertEquals(256, wire.length);
            assertArrayEquals(aesKey.getEncoded(),
                RsaKeyExchange.decryptAesKey(wire, server.getPrivate()).getEncoded());
        }

        @Test
        void rejectsWrongCiphertextLength() throws Exception {
            KeyPair server = RsaKeyExchange.generateKeyPair();
            assertThrows(GeneralSecurityException.class,
                () -> RsaKeyExchange.decryptAesKey(new byte[255], server.getPrivate()));
        }

        @Test
        void rejectsNon2048BitPublicKey() throws Exception {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            byte[] encoded = generator.generateKeyPair().getPublic().getEncoded();
            assertThrows(GeneralSecurityException.class,
                () -> RsaKeyExchange.decodePublicKey(encoded));
        }

        @Test
        void rejectsGarbagePublicKey() {
            assertThrows(GeneralSecurityException.class,
                () -> RsaKeyExchange.decodePublicKey(new byte[] {1, 2, 3}));
        }
    }

    @Nested
    class Dh {
        private static final BigInteger P = ((DHPublicKey) generate().getPublic()).getParams().getP();
        private static final BigInteger G = BigInteger.TWO;

        private static KeyPair generate() {
            try {
                return DhKeyExchange.generateKeyPair();
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }

        private static byte[] encode(BigInteger y) throws GeneralSecurityException {
            return KeyFactory.getInstance("DiffieHellman")
                .generatePublic(new DHPublicKeySpec(y, P, G)).getEncoded();
        }

        @Test
        void usesRfc3526Group14() {
            assertEquals(2048, P.bitLength());
        }

        @Test
        void rejectsTrivialPublicValues() {
            // y = 1 ve y = p - 1 ortak sirri sabit bir degere zorlar.
            for (BigInteger y : new BigInteger[] {BigInteger.ONE, P.subtract(BigInteger.ONE)}) {
                assertThrows(GeneralSecurityException.class,
                    () -> DhKeyExchange.decodePublicKey(encode(y)), "y=" + y);
            }
        }

        @Test
        void rejectsValueOutsidePrimeOrderSubgroup() throws Exception {
            // q = (p-1)/2 mertebeli alt grubun disindaki ilk degeri bul.
            BigInteger q = P.shiftRight(1);
            BigInteger y = BigInteger.valueOf(3);
            while (y.modPow(q, P).equals(BigInteger.ONE)) {
                y = y.add(BigInteger.ONE);
            }
            byte[] encoded = encode(y);
            assertThrows(GeneralSecurityException.class, () -> DhKeyExchange.decodePublicKey(encoded));
        }

        @Test
        void rejectsKeyFromAnotherGroup() throws Exception {
            // 3072 bitlik baska bir grup. (JDK'nin varsayilan 2048 bit grubu
            // zaten Grup 14 oldugu icin burada kullanilamaz.)
            KeyPairGenerator generator = KeyPairGenerator.getInstance("DiffieHellman");
            generator.initialize(3072);
            byte[] encoded = generator.generateKeyPair().getPublic().getEncoded();
            assertThrows(GeneralSecurityException.class, () -> DhKeyExchange.decodePublicKey(encoded));
        }
    }

    @Nested
    class Ecdh {
        @Test
        void rejectsKeyOnAnotherCurve() throws Exception {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp384r1"));
            byte[] encoded = generator.generateKeyPair().getPublic().getEncoded();
            assertThrows(GeneralSecurityException.class, () -> EcdhKeyExchange.decodePublicKey(encoded));
        }

        @Test
        void rejectsPointNotOnCurve() throws Exception {
            byte[] encoded = EcdhKeyExchange.generateKeyPair().getPublic().getEncoded();
            encoded[encoded.length - 1] ^= 0x01;
            KeyPair own = EcdhKeyExchange.generateKeyPair();
            assertThrows(GeneralSecurityException.class, () -> EcdhKeyExchange.deriveSessionKeys(
                own.getPrivate(), EcdhKeyExchange.decodePublicKey(encoded)));
        }
    }

    @Nested
    class MlKem {
        @Test
        void sizesMatchMlKem768() throws Exception {
            KeyPair server = MlKemKeyExchange.generateKeyPair();
            MlKemKeyExchange.Encapsulation capsule = MlKemKeyExchange.encapsulate(
                MlKemKeyExchange.decodePublicKey(server.getPublic().getEncoded()));
            assertEquals(1088, capsule.ciphertext().length);
            assertArrayEquals(capsule.sessionKeys().aesKey(),
                MlKemKeyExchange.decapsulate(server.getPrivate(), capsule.ciphertext()).aesKey());
        }

        @Test
        void rejectsWrongCapsuleLength() throws Exception {
            KeyPair server = MlKemKeyExchange.generateKeyPair();
            byte[] capsule = MlKemKeyExchange.encapsulate(server.getPublic()).ciphertext();
            byte[] shortCapsule = Arrays.copyOf(capsule, capsule.length - 1);
            assertThrows(GeneralSecurityException.class,
                () -> MlKemKeyExchange.decapsulate(server.getPrivate(), shortCapsule));
        }

        @Test
        void rejectsMlKem512PublicKey() throws Exception {
            byte[] encoded = KeyPairGenerator.getInstance("ML-KEM-512")
                .generateKeyPair().getPublic().getEncoded();
            assertThrows(GeneralSecurityException.class, () -> MlKemKeyExchange.decodePublicKey(encoded));
        }

        @Test
        void rejectsTruncatedPublicKey() throws Exception {
            byte[] encoded = MlKemKeyExchange.generateKeyPair().getPublic().getEncoded();
            byte[] truncated = Arrays.copyOf(encoded, encoded.length - 1);
            assertThrows(GeneralSecurityException.class, () -> MlKemKeyExchange.decodePublicKey(truncated));
        }
    }
}
