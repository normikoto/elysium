package dev.biribiri.elysium.federation.proof;

import dev.biribiri.elysium.federation.vocab.Base58;
import dev.biribiri.elysium.actor.signing.SigningKey;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Adds and checks integrity proofs with the {@code eddsa-jcs-2022} cryptosuite, from W3C's Data Integrity EdDSA
 * Cryptosuites, which FEP-8b32 recommends, and with {@code mldsa44-jcs-2024}, from W3C's draft Quantum-Resistant
 * Cryptosuites. Both canonicalize with JCS and hash with SHA-256, and differ only in the signature and how it's written.
 */
final class DataIntegrityProofs {

    /**
     * The cryptosuites this server makes and checks proofs with.
     */
    enum Cryptosuite {
        // An Ed25519 signature is 64 bytes, which is at most 88 characters of base58btc.
        EDDSA_JCS_2022("eddsa-jcs-2022", "Ed25519", "Ed25519", "EdDSA", 'z', 100, false),
        // An ML-DSA-44 signature is 2420 bytes, which is 3227 characters of base64url.
        MLDSA44_JCS_2024("mldsa44-jcs-2024", "ML-DSA-44", "ML-DSA-44", "ML-DSA", 'u', 3227, true);

        final String id;
        private final String signatureAlgorithm;

        /**
         * What {@link Key#getAlgorithm()} says for this suite's keys, which depends on how the key was made.
         */
        private final String keyAlgorithm;
        private final String keyAlgorithmAlias;

        /**
         * The multibase header of {@code proofValue}, which each suite's spec fixes.
         */
        private final char multibase;

        /**
         * The longest {@code proofValue} to decode, after its header.
         */
        private final int maxProofValue;

        /**
         * Whether a proof without a {@code @context} is hashed with the document's. The Data Integrity specs say it is,
         * and the W3C test vector for {@code mldsa44-jcs-2024} has such a proof. Proofs this server makes always have one,
         * so it only matters for checking others'. {@code eddsa-jcs-2022} proofs are still checked without it, as they
         * have been.
         */
        private final boolean documentContext;

        Cryptosuite(String id, String signatureAlgorithm, String keyAlgorithm, String keyAlgorithmAlias, char multibase,
                    int maxProofValue, boolean documentContext) {
            this.id = id;
            this.signatureAlgorithm = signatureAlgorithm;
            this.keyAlgorithm = keyAlgorithm;
            this.keyAlgorithmAlias = keyAlgorithmAlias;
            this.multibase = multibase;
            this.maxProofValue = maxProofValue;
            this.documentContext = documentContext;
        }

        boolean accepts(Key key) {
            return keyAlgorithm.equals(key.getAlgorithm()) || keyAlgorithmAlias.equals(key.getAlgorithm());
        }

        static Optional<Cryptosuite> named(@Nullable String id) {
            return Arrays.stream(values()).filter(suite -> suite.id.equals(id)).findFirst();
        }

        static Cryptosuite forKey(Key key) {
            return Arrays.stream(values())
                    .filter(suite -> suite.accepts(key))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("No cryptosuite for " + key.getAlgorithm() + " keys"));
        }

        String encode(byte[] signature) {
            return multibase == 'z'
                    ? "z" + Base58.encode(signature)
                    : "u" + Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        }

        /**
         * @throws IllegalArgumentException if it isn't in this suite's multibase, or it's too long
         */
        byte[] decode(String proofValue) {
            if (proofValue.isEmpty() || proofValue.charAt(0) != multibase) {
                throw new IllegalArgumentException("Not in " + id + "'s multibase");
            }
            var text = proofValue.substring(1);
            if (multibase == 'z') {
                return Base58.decode(text, maxProofValue);
            }
            // Java's decoder accepts padding, which multibase's base64url leaves out.
            if (text.length() > maxProofValue || text.endsWith("=")) {
                throw new IllegalArgumentException("Not base64url for a proof");
            }
            return Base64.getUrlDecoder().decode(text);
        }
    }

    /**
     * How far ahead of this server's clock a proof's {@code created} can be, as for HTTP signatures.
     */
    private static final Duration CLOCK_SKEW = Duration.ofHours(1);

    private DataIntegrityProofs() {
    }

    /**
     * @param unsecured the document, without a {@code proof}. It isn't changed.
     * @param key       an Ed25519 or ML-DSA-44 key, whose ID is the proof's {@code verificationMethod}
     * @return a copy of the document with a {@code proof}
     */
    static ObjectNode addProof(ObjectNode unsecured, SigningKey key, Instant created) {
        return addProofs(unsecured, List.of(key), created);
    }

    /**
     * Adds a proof for each key, as a Data Integrity proof set: each one covers the document without the others, so a
     * verifier can check any of them alone.
     *
     * @param unsecured the document, without a {@code proof}. It isn't changed.
     * @param keys      Ed25519 or ML-DSA-44 keys, each of whose IDs is its proof's {@code verificationMethod}, in the order
     *                  the proofs are listed
     * @return a copy of the document with a {@code proof}, which is an array if there's more than one key
     */
    static ObjectNode addProofs(ObjectNode unsecured, List<SigningKey> keys, Instant created) {
        if (unsecured.has("proof")) {
            throw new IllegalArgumentException("The document already has a proof");
        }
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("No keys to sign with");
        }
        var proofs = JsonNodeFactory.instance.arrayNode();
        for (var key : keys) {
            proofs.add(proof(unsecured, key, created));
        }
        var secured = unsecured.deepCopy();
        secured.set("proof", proofs.size() == 1 ? proofs.get(0) : proofs);
        return secured;
    }

    private static ObjectNode proof(ObjectNode unsecured, SigningKey key, Instant created) {
        var suite = Cryptosuite.forKey(key.privateKey());
        var proof = JsonNodeFactory.instance.objectNode()
                .put("type", "DataIntegrityProof")
                .put("cryptosuite", suite.id)
                .put("created", DateTimeFormatter.ISO_INSTANT.format(created.truncatedTo(ChronoUnit.SECONDS)))
                .put("verificationMethod", key.keyId())
                .put("proofPurpose", "assertionMethod");
        // The spec makes this optional, but strongly advises it, as verifiers check the document's @context against it.
        if (unsecured.has("@context")) {
            proof.set("@context", unsecured.get("@context").deepCopy());
        }
        proof.put("proofValue", suite.encode(sign(hashData(proof, unsecured), key, suite)));
        return proof;
    }

    /**
     * A proof whose key still has to be found.
     *
     * @param verificationMethod the ID of the key that made it
     * @param created            when it says it was made, or null if it doesn't say
     * @param signature          whether a key made it
     */
    record Candidate(String verificationMethod, @Nullable Instant created, Predicate<PublicKey> signature) {
    }

    /**
     * Reads the document's proofs by the spec's Verify Proof steps, as far as they go without the key. Any that can't be
     * checked, such as one made with another cryptosuite, or one that's expired, is left out, as FEP-8b32 says to ignore
     * them.
     */
    static List<Candidate> candidates(ObjectNode secured, Instant now) {
        var proofs = secured.path("proof");
        var unsecured = secured.deepCopy();
        unsecured.remove("proof");
        // FEP-8b32 has a Linked Data Signature made after the proof, so the proof doesn't cover it.
        unsecured.remove("signature");
        var candidates = new ArrayList<Candidate>();
        for (var proof : proofs.isArray() ? proofs.valueStream().toList() : List.of(proofs)) {
            if (proof instanceof ObjectNode object) {
                candidate(object, secured, unsecured, now).ifPresent(candidates::add);
            }
        }
        return candidates;
    }

    private static Optional<Candidate> candidate(ObjectNode proof, ObjectNode secured, ObjectNode unsecured, Instant now) {
        var suite = Cryptosuite.named(proof.path("cryptosuite").stringValue(null));
        if (!"DataIntegrityProof".equals(proof.path("type").stringValue(null))
                || suite.isEmpty()
                || !"assertionMethod".equals(proof.path("proofPurpose").stringValue(null))
                || !proof.path("verificationMethod").isString()
                || !proof.path("proofValue").isString()) {
            return Optional.empty();
        }
        if (!isCurrent(proof, now)) {
            return Optional.empty();
        }
        var options = proof.deepCopy();
        var proofValue = options.remove("proofValue").stringValue();
        if (options.has("@context") && !startsWith(secured.get("@context"), options.get("@context"))) {
            return Optional.empty();
        }
        byte[] signature;
        try {
            signature = suite.get().decode(proofValue);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (suite.get().documentContext && !options.has("@context") && unsecured.has("@context")) {
            options.set("@context", unsecured.get("@context").deepCopy());
        }
        var verificationMethod = options.get("verificationMethod").stringValue();
        var hashData = lazyHashData(options, unsecured);
        return Optional.of(new Candidate(
                verificationMethod,
                created(proof),
                key -> hashData.get().filter(data -> verifies(data, signature, key, suite.get())).isPresent()));
    }

    /**
     * Each hash covers the whole document, and a document can list any number of proofs, so it's only worked out for one
     * whose key has been found, and only once.
     *
     * @return the hash, or empty for JSON that RFC 8785 can't canonicalize, which the signer couldn't have signed either
     */
    private static Supplier<Optional<byte[]>> lazyHashData(ObjectNode options, ObjectNode unsecured) {
        var result = new AtomicReference<Optional<byte[]>>();
        return () -> {
            if (result.get() == null) {
                var document = unsecured;
                if (options.has("@context")) {
                    document = unsecured.deepCopy();
                    document.set("@context", options.get("@context"));
                }
                try {
                    result.set(Optional.of(hashData(options, document)));
                } catch (IllegalArgumentException e) {
                    result.set(Optional.empty());
                }
            }
            return result.get();
        };
    }

    /**
     * @return the proof's {@code created}, which {@link #isCurrent} has already found to be valid if it's there
     */
    private static @Nullable Instant created(ObjectNode proof) {
        return proof.has("created") ? OffsetDateTime.parse(proof.get("created").asString()).toInstant() : null;
    }

    /**
     * The spec requires {@code created} to be a valid date and time when it's there. {@code expires} is from Data
     * Integrity, and FEP-8b32 says to ignore a proof that's past it.
     */
    private static boolean isCurrent(ObjectNode proof, Instant now) {
        try {
            if (proof.has("created")
                    && OffsetDateTime.parse(proof.get("created").asString()).toInstant().isAfter(now.plus(CLOCK_SKEW))) {
                return false;
            }
            return !proof.has("expires")
                    || !OffsetDateTime.parse(proof.get("expires").asString()).toInstant().isBefore(now.minus(CLOCK_SKEW));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    /**
     * The spec has a verifier check this, so that the proof's {@code @context} can't change what the document means.
     */
    private static boolean startsWith(@Nullable JsonNode documentContext, JsonNode proofContext) {
        var document = documentContext == null ? List.<JsonNode>of() : asList(documentContext);
        var proof = asList(proofContext);
        return document.size() >= proof.size() && document.subList(0, proof.size()).equals(proof);
    }

    private static List<JsonNode> asList(JsonNode context) {
        return context.isArray() ? context.valueStream().toList() : List.of(context);
    }

    private static byte[] hashData(ObjectNode options, ObjectNode document) {
        var hashData = new byte[64];
        System.arraycopy(sha256(Jcs.canonicalize(options)), 0, hashData, 0, 32);
        System.arraycopy(sha256(Jcs.canonicalize(document)), 0, hashData, 32, 32);
        return hashData;
    }

    /**
     * A key of another suite's type never verifies, so that a key can't be used with a suite its owner didn't list it for.
     */
    private static boolean verifies(byte[] data, byte[] signature, PublicKey key, Cryptosuite suite) {
        if (!suite.accepts(key)) {
            return false;
        }
        try {
            var verifier = Signature.getInstance(suite.signatureAlgorithm);
            verifier.initVerify(key);
            verifier.update(data);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static byte[] sign(byte[] data, SigningKey key, Cryptosuite suite) {
        try {
            var signer = Signature.getInstance(suite.signatureAlgorithm);
            signer.initSign(key.privateKey());
            signer.update(data);
            return signer.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Not a key for " + suite.id + ": " + key, e);
        }
    }
}
