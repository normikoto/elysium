package dev.biribiri.elysium.federation.signature;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Optional;

/**
 * The signature algorithms this server can check. A key only verifies with the algorithm for its type, so which one
 * checks a signature comes from the key, and a request can only narrow it down.
 */
enum SignatureAlgorithm {

    /** RSASSA-PKCS1-v1_5 with SHA-256. */
    RSA_SHA256("rsa-v1_5-sha256", "SHA256withRSA", "RSA", "RSA"),

    /** Ed25519, as RFC 9421 defines it, with keys from an actor's {@code assertionMethod}. */
    ED25519("ed25519", "Ed25519", "EdDSA", "Ed25519"),

    /**
     * Pure ML-DSA-44 with an empty context, as c2sp's httpsig-pq defines it, with keys from an actor's
     * {@code assertionMethod}. The JDK's {@code ML-DSA-44} signature is exactly that.
     */
    ML_DSA_44("ml-dsa-44", "ML-DSA-44", "ML-DSA", "ML-DSA-44");

    private final String rfc9421Name;

    /**
     * Named for the parameter set rather than the family, so that the JDK refuses an Ed448 key, or an ML-DSA-65 or
     * ML-DSA-87 one.
     */
    private final String jcaName;

    /**
     * What {@link java.security.Key#getAlgorithm()} says for this algorithm's keys, which depends on how the key was made.
     */
    private final String keyAlgorithm;
    private final String keyAlgorithmAlias;

    SignatureAlgorithm(String rfc9421Name, String jcaName, String keyAlgorithm, String keyAlgorithmAlias) {
        this.rfc9421Name = rfc9421Name;
        this.jcaName = jcaName;
        this.keyAlgorithm = keyAlgorithm;
        this.keyAlgorithmAlias = keyAlgorithmAlias;
    }

    /**
     * @return the algorithm with this name in RFC 9421's {@code alg} parameter, or empty if this server doesn't check it
     */
    static Optional<SignatureAlgorithm> fromRfc9421(String name) {
        return Arrays.stream(values()).filter(algorithm -> algorithm.rfc9421Name.equals(name)).findFirst();
    }

    /**
     * @return the value of RFC 9421's {@code alg} parameter for this algorithm
     */
    String rfc9421Name() {
        return rfc9421Name;
    }

    /**
     * @return whether the signature is valid. A key of the wrong type isn't valid for this algorithm.
     */
    boolean verify(PublicKey key, byte[] signatureBase, byte[] signature) {
        if (!suits(key)) {
            return false;
        }
        try {
            var verifier = Signature.getInstance(jcaName);
            verifier.initVerify(key);
            verifier.update(signatureBase);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /**
     * @return whether the key's type is this algorithm's. The JDK can still refuse a key of another parameter set when
     *         it's used.
     */
    boolean suits(PublicKey key) {
        return keyAlgorithm.equals(key.getAlgorithm()) || keyAlgorithmAlias.equals(key.getAlgorithm());
    }

    byte[] sign(PrivateKey key, byte[] signatureBase) {
        try {
            var signer = Signature.getInstance(jcaName);
            signer.initSign(key);
            signer.update(signatureBase);
            return signer.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Couldn't sign with " + jcaName, e);
        }
    }
}
