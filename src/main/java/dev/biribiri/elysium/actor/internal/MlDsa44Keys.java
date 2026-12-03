package dev.biribiri.elysium.actor.internal;

import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;

/**
 * An ML-DSA-44 keypair in PEM form, which signs integrity proofs with the {@code mldsa44-jcs-2024} cryptosuite. Unlike
 * Ed25519, it's meant to resist quantum computers, and it's a separate key because each cryptosuite allows only one
 * algorithm.
 */
public record MlDsa44Keys(String publicKeyPem, String privateKeyPem) {

    /**
     * The name the JDK knows the parameter set by. Plain "ML-DSA" would also accept the larger ML-DSA-65 and ML-DSA-87.
     */
    static final String ALGORITHM = "ML-DSA-44";

    /**
     * Leaves out the private key, so that it can't end up in a log.
     */
    @Override
    public String toString() {
        return "MlDsa44Keys[publicKeyPem=" + publicKeyPem + "]";
    }

    public static MlDsa44Keys generate() {
        try {
            var keyPair = KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();
            return new MlDsa44Keys(
                    Pem.publicKey(keyPair.getPublic().getEncoded()),
                    Pem.privateKey(keyPair.getPrivate().getEncoded()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("ML-DSA-44 is not available", e);
        }
    }

    /**
     * Reads a private key in the form {@link #generate()} writes it.
     *
     * @throws IllegalArgumentException if it isn't one. The message doesn't include any of the value.
     */
    public static PrivateKey parsePrivateKey(String pem) {
        return Pem.parsePrivateKey(pem, ALGORITHM);
    }
}
