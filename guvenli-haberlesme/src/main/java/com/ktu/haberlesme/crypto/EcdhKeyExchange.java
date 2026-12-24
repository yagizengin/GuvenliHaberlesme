package com.ktu.haberlesme.crypto;

import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

public final class EcdhKeyExchange {
    // Her iki taraf da ayni eliptik egriyi kullanir.
    private static final ECGenParameterSpec CURVE = new ECGenParameterSpec("secp256r1");

    private EcdhKeyExchange() {}

    public static KeyPair generateKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(CURVE);
        return generator.generateKeyPair();
    }

    public static PublicKey decodePublicKey(byte[] encoded)
            throws GeneralSecurityException {
        PublicKey key = KeyUtils.decodePublicKey("EC", encoded);
        validateCurve(key, curveParameters());
        return key;
    }

    public static SessionKeys deriveSessionKeys(PrivateKey ownKey, PublicKey peerKey)
            throws GeneralSecurityException {
        ECParameterSpec expected = curveParameters();
        validateCurve(ownKey, expected);
        validateCurve(peerKey, expected);
        // Ortak gizli degerden uc oturum anahtari turetilir.
        return KeyUtils.agree("ECDH", Method.ECDH, ownKey, peerKey);
    }

    private static ECParameterSpec curveParameters() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(CURVE);
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    private static void validateCurve(Key key, ECParameterSpec expected)
            throws InvalidKeyException {
        if (!(key instanceof ECKey ecKey)) {
            throw new InvalidKeyException("Expected an EC key");
        }
        ECParameterSpec actual = ecKey.getParams();
        if (actual == null
                || !expected.getCurve().equals(actual.getCurve())
                || !expected.getGenerator().equals(actual.getGenerator())
                || !expected.getOrder().equals(actual.getOrder())
                || expected.getCofactor() != actual.getCofactor()) {
            throw new InvalidKeyException("Expected a secp256r1 key");
        }
    }
}
