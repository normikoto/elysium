package dev.biribiri.elysium.federation.vocab;

import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * A public key in an actor's {@code assertionMethod}, as FEP-521a describes, which checks the actor's integrity proofs,
 * and RFC 9421 signatures from other servers' actors. It's either an Ed25519 key, for {@code eddsa-jcs-2022} and
 * {@code ed25519}, or an ML-DSA-44 key, for {@code mldsa44-jcs-2024} and {@code ml-dsa-44}.
 *
 * @param controller         the actor, which FEP-521a requires
 * @param publicKeyMultibase the multibase header, then the key's multicodec prefix and its raw bytes. That's {@code z},
 *                           for base58btc, for an Ed25519 key, and {@code u}, for base64url, for an ML-DSA-44 key, as
 *                           each key type's spec requires.
 */
public record Multikey(String id, String type, URI controller, String publicKeyMultibase) {

    private static final KeyType ED25519 = new KeyType(
            "Ed25519",
            // The DER that comes before the key in SubjectPublicKeyInfo form (RFC 8410).
            new byte[]{0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00},
            // The varint of the ed25519-pub multicodec, 0xed.
            new byte[]{(byte) 0xed, 0x01},
            32);

    private static final KeyType ML_DSA_44 = new KeyType(
            "ML-DSA-44",
            // The DER that comes before the key in SubjectPublicKeyInfo form (RFC 9881), with ML-DSA-44's OID.
            new byte[]{
                    0x30, (byte) 0x82, 0x05, 0x32, 0x30, 0x0b, 0x06, 0x09, 0x60, (byte) 0x86, 0x48, 0x01, 0x65, 0x03,
                    0x04, 0x03, 0x11, 0x03, (byte) 0x82, 0x05, 0x21, 0x00
            },
            // The varint of the mldsa-44-pub multicodec, 0x1210.
            new byte[]{(byte) 0x90, 0x24},
            1312);

    /**
     * An ML-DSA-44 key with its prefix is 1314 bytes, which is 1752 characters of base64url.
     */
    private static final int MAX_BASE64URL_LENGTH = 1752;

    /**
     * An Ed25519 key with its prefix is 34 bytes, which is at most 47 characters of base58btc. Decoding base58 takes time
     * that grows with the square of its length, so an ML-DSA key isn't accepted in it.
     */
    private static final int MAX_BASE58_LENGTH = 64;

    /**
     * @param publicKeyPem an Ed25519 key in SubjectPublicKeyInfo form, as {@code actor} stores it
     * @throws IllegalArgumentException if it isn't one
     */
    public static Multikey ed25519(String id, URI controller, String publicKeyPem) {
        return new Multikey(id, "Multikey", controller, "z" + Base58.encode(ED25519.prefixed(publicKeyPem)));
    }

    /**
     * @param publicKeyPem an ML-DSA-44 key in SubjectPublicKeyInfo form, as {@code actor} stores it
     * @throws IllegalArgumentException if it isn't one
     */
    public static Multikey mlDsa44(String id, URI controller, String publicKeyPem) {
        return new Multikey(id, "Multikey", controller,
                "u" + Base64.getUrlEncoder().withoutPadding().encodeToString(ML_DSA_44.prefixed(publicKeyPem)));
    }

    /**
     * Reads an Ed25519 or ML-DSA-44 key from another server's {@code publicKeyMultibase}. Other key types aren't used
     * here, so they're refused.
     *
     * @return the key, whose {@link PublicKey#getAlgorithm()} says which of the two it is
     * @throws IllegalArgumentException if it isn't an Ed25519 key in base58btc or an ML-DSA-44 key in base64url
     */
    public static PublicKey parse(String publicKeyMultibase) {
        if (publicKeyMultibase.startsWith("z")) {
            return ED25519.parse(Base58.decode(publicKeyMultibase.substring(1), MAX_BASE58_LENGTH));
        }
        if (publicKeyMultibase.startsWith("u")) {
            if (publicKeyMultibase.length() - 1 > MAX_BASE64URL_LENGTH) {
                throw new IllegalArgumentException("Too long for an ML-DSA-44 key");
            }
            // Java's decoder accepts padding, which multibase's base64url leaves out.
            if (publicKeyMultibase.endsWith("=")) {
                throw new IllegalArgumentException("Multibase base64url has no padding");
            }
            return ML_DSA_44.parse(Base64.getUrlDecoder().decode(publicKeyMultibase.substring(1)));
        }
        throw new IllegalArgumentException("Neither base58btc nor base64url");
    }

    /**
     * @param spkiPrefix      the DER that comes before every key of this type in SubjectPublicKeyInfo form
     * @param multicodec      the varint of the key type's multicodec
     * @param keyBytes        the length of the raw key
     */
    private record KeyType(String algorithm, byte[] spkiPrefix, byte[] multicodec, int keyBytes) {

        byte[] prefixed(String publicKeyPem) {
            var der = Base64.getMimeDecoder().decode(publicKeyPem.replaceAll("-----[A-Z ]+-----", ""));
            if (der.length != spkiPrefix.length + keyBytes
                    || !Arrays.equals(der, 0, spkiPrefix.length, spkiPrefix, 0, spkiPrefix.length)) {
                throw new IllegalArgumentException("Not an " + algorithm + " public key");
            }
            var prefixed = new byte[multicodec.length + keyBytes];
            System.arraycopy(multicodec, 0, prefixed, 0, multicodec.length);
            System.arraycopy(der, spkiPrefix.length, prefixed, multicodec.length, keyBytes);
            return prefixed;
        }

        PublicKey parse(byte[] prefixed) {
            if (prefixed.length != multicodec.length + keyBytes
                    || !Arrays.equals(prefixed, 0, multicodec.length, multicodec, 0, multicodec.length)) {
                throw new IllegalArgumentException("Not an " + algorithm + " key");
            }
            var der = new byte[spkiPrefix.length + keyBytes];
            System.arraycopy(spkiPrefix, 0, der, 0, spkiPrefix.length);
            System.arraycopy(prefixed, multicodec.length, der, spkiPrefix.length, keyBytes);
            try {
                return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(der));
            } catch (GeneralSecurityException e) {
                throw new IllegalArgumentException("Not a valid " + algorithm + " key", e);
            }
        }
    }
}
