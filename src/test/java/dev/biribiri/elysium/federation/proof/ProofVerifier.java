package dev.biribiri.elysium.federation.proof;

import tools.jackson.databind.node.ObjectNode;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Verifies an {@code eddsa-jcs-2022} or {@code mldsa44-jcs-2024} proof by the steps of the specs' Verify Proof
 * algorithms, written apart from {@link DataIntegrityProofs}, so that a test of signing doesn't only check that it agrees
 * with itself.
 */
final class ProofVerifier {

    private ProofVerifier() {
    }

    /**
     * @param secured a document with one proof
     */
    static boolean verifies(ObjectNode secured, String publicKeyPem) throws Exception {
        return verifies(secured, (ObjectNode) secured.get("proof"), publicKeyPem);
    }

    /**
     * @param proof one of the document's proofs, which was made without the others, as a proof set's are
     */
    static boolean verifies(ObjectNode secured, ObjectNode proof, String publicKeyPem) throws Exception {
        var unsecured = secured.deepCopy();
        unsecured.remove("proof");
        var options = proof.deepCopy();
        var proofValue = options.remove("proofValue").stringValue();
        if (!options.get("type").stringValue().equals("DataIntegrityProof")) {
            return false;
        }
        String algorithm;
        byte[] signature;
        switch (options.get("cryptosuite").stringValue()) {
            case "eddsa-jcs-2022" -> {
                if (!proofValue.startsWith("z")) {
                    return false;
                }
                algorithm = "Ed25519";
                signature = decodeBase58(proofValue.substring(1));
            }
            case "mldsa44-jcs-2024" -> {
                if (!proofValue.startsWith("u")) {
                    return false;
                }
                algorithm = "ML-DSA-44";
                signature = Base64.getUrlDecoder().decode(proofValue.substring(1));
                // The spec's Proof Configuration takes the document's when the proof doesn't have its own.
                if (!options.has("@context") && unsecured.has("@context")) {
                    options.set("@context", unsecured.get("@context"));
                }
            }
            default -> {
                return false;
            }
        }
        if (options.has("@context")) {
            var context = secured.get("@context");
            var expected = options.get("@context");
            for (var i = 0; i < expected.size(); i++) {
                if (!context.isArray() || i >= context.size() || !context.get(i).equals(expected.get(i))) {
                    return false;
                }
            }
            unsecured.set("@context", expected);
        }
        var hashData = new byte[64];
        System.arraycopy(sha256(Jcs.canonicalize(options)), 0, hashData, 0, 32);
        System.arraycopy(sha256(Jcs.canonicalize(unsecured)), 0, hashData, 32, 32);
        var verifier = Signature.getInstance(algorithm);
        verifier.initVerify(publicKey(publicKeyPem, algorithm));
        verifier.update(hashData);
        return verifier.verify(signature);
    }

    private static byte[] sha256(String text) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    }

    private static PublicKey publicKey(String pem, String algorithm) throws Exception {
        var der = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
        return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(der));
    }

    private static byte[] decodeBase58(String text) {
        var alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
        var value = BigInteger.ZERO;
        var zeros = 0;
        while (zeros < text.length() && text.charAt(zeros) == '1') {
            zeros++;
        }
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            value = value.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(alphabet.indexOf(c)));
        }
        var bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        var result = new byte[zeros + bytes.length];
        System.arraycopy(bytes, 0, result, zeros, bytes.length);
        return result;
    }
}
