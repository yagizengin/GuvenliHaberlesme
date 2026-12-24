package com.ktu.haberlesme.crypto;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;

import javax.crypto.interfaces.DHPrivateKey;
import javax.crypto.interfaces.DHPublicKey;
import javax.crypto.spec.DHParameterSpec;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

public final class DhKeyExchange {
    // RFC 3526, section 3: 2048-bit MODP Group 14.
    // Iki taraf da ayni sabit DH grubunu kullanir.
    private static final BigInteger PRIME = new BigInteger("""
        FFFFFFFF FFFFFFFF C90FDAA2 2168C234 C4C6628B 80DC1CD1
        29024E08 8A67CC74 020BBEA6 3B139B22 514A0879 8E3404DD
        EF9519B3 CD3A431B 302B0A6D F25F1437 4FE1356D 6D51C245
        E485B576 625E7EC6 F44C42E9 A637ED6B 0BFF5CB6 F406B7ED
        EE386BFB 5A899FA5 AE9F2411 7C4B1FE6 49286651 ECE45B3D
        C2007CB8 A163BF05 98DA4836 1C55D39A 69163FA8 FD24CF5F
        83655D23 DCA3AD96 1C62F356 208552BB 9ED52907 7096966D
        670C354E 4ABC9804 F1746C08 CA18217C 32905E46 2E36CE3B
        E39E772C 180E8603 9B2783A2 EC07A28F B5C55DF0 6F4C52C9
        DE2BCBF6 95581718 3995497C EA956AE5 15D22618 98FA0510
        15728E5A 8AACAA68 FFFFFFFF FFFFFFFF
        """.replaceAll("\\s", ""), 16);
    private static final BigInteger ORDER = PRIME.shiftRight(1);
    private static final BigInteger GENERATOR = BigInteger.TWO;
    private static final DHParameterSpec GROUP = new DHParameterSpec(PRIME, GENERATOR);

    private DhKeyExchange() {}

    public static KeyPair generateKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("DiffieHellman");
        generator.initialize(GROUP);
        return generator.generateKeyPair();
    }

    public static PublicKey decodePublicKey(byte[] encoded)
            throws GeneralSecurityException {
        PublicKey key = KeyUtils.decodePublicKey("DiffieHellman", encoded);
        validatePublicKey(key);
        return key;
    }

    public static SessionKeys deriveSessionKeys(PrivateKey ownKey, PublicKey peerKey)
            throws GeneralSecurityException {
        if (!(ownKey instanceof DHPrivateKey dhKey) || !matchesGroup(dhKey.getParams())) {
            throw new InvalidKeyException("Expected a DH Group 14 private key");
        }
        validatePublicKey(peerKey);
        return KeyUtils.agree("DiffieHellman", Method.DH_2048, ownKey, peerKey);
    }

    private static void validatePublicKey(PublicKey key) throws InvalidKeyException {
        if (!(key instanceof DHPublicKey dhKey) || !matchesGroup(dhKey.getParams())) {
            throw new InvalidKeyException("Expected a DH Group 14 public key");
        }
        // Acik degerin araligi ve alt grubu dogrulanir.
        BigInteger value = dhKey.getY();
        if (value.compareTo(BigInteger.TWO) < 0
                || value.compareTo(PRIME.subtract(BigInteger.TWO)) > 0
                || !value.modPow(ORDER, PRIME).equals(BigInteger.ONE)) {
            throw new InvalidKeyException("Invalid DH public value");
        }
    }

    private static boolean matchesGroup(DHParameterSpec parameters) {
        return PRIME.equals(parameters.getP()) && GENERATOR.equals(parameters.getG());
    }
}
