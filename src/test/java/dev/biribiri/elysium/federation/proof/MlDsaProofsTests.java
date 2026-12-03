package dev.biribiri.elysium.federation.proof;

import dev.biribiri.elysium.actor.signing.SigningKey;
import dev.biribiri.elysium.federation.vocab.Multikey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static dev.biribiri.elysium.federation.proof.JcsTests.resource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks {@code mldsa44-jcs-2024} proofs against the test vector in W3C's Quantum-Resistant Cryptosuites, from
 * https://github.com/w3c/vc-di-quantum-resistant/tree/main/testVectors/mldsa44-jcs-2024. ML-DSA signatures are randomized,
 * so a proof made here can't match theirs, and the vector can only be verified.
 */
class MlDsaProofsTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Instant CREATED = Instant.parse("2023-02-24T23:36:38Z");
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    private static final String DOCUMENT = """
            {"@context":["https://www.w3.org/ns/activitystreams","https://w3id.org/security/data-integrity/v2"],
             "id":"https://elysium.example/users/alice/statuses/1#create","type":"Create",
             "actor":"https://elysium.example/users/alice","object":{"type":"Note","content":"<p>Héllo</p>"}}
            """;

    @Test
    void verifiesTheTestVectorsProof() throws Exception {
        var signed = vector();

        assertThat(DataIntegrityProofs.candidates(signed, CREATED)).singleElement().satisfies(candidate -> {
            assertThat(candidate.verificationMethod()).isEqualTo(vectorKeyId());
            assertThat(candidate.signature().test(vectorKey())).isTrue();
        });
    }

    /**
     * So that the tests that use {@link ProofVerifier} can rely on it.
     */
    @Test
    void theTestsVerifierAcceptsTheTestVectorsProof() throws Exception {
        var changed = vector();
        changed.put("name", "Another Credential");

        assertThat(ProofVerifier.verifies(vector(), pem(vectorKey()))).isTrue();
        assertThat(ProofVerifier.verifies(changed, pem(vectorKey()))).isFalse();
    }

    @Test
    void anyChangeFailsTheTestVectorsSignature() throws Exception {
        var changed = vector();
        changed.put("name", "Another Credential");

        assertThat(DataIntegrityProofs.candidates(changed, NOW).getFirst().signature().test(vectorKey())).isFalse();
    }

    @Test
    void signsWithAnMlDsa44KeyInBase64url() throws Exception {
        var keys = mlDsa44();

        var signed = DataIntegrityProofs.addProof(document(), new SigningKey("https://elysium.example/k", keys.getPrivate()),
                NOW);

        var proof = (ObjectNode) signed.get("proof");
        assertThat(proof.get("cryptosuite").stringValue()).isEqualTo("mldsa44-jcs-2024");
        assertThat(proof.get("proofValue").stringValue()).startsWith("u").hasSize(3228);
        assertThat(ProofVerifier.verifies(signed, pem(keys.getPublic()))).isTrue();
        assertThat(DataIntegrityProofs.candidates(signed, NOW)).singleElement()
                .satisfies(candidate -> assertThat(candidate.signature().test(keys.getPublic())).isTrue());
    }

    @Test
    void makesAProofSetThatCanBeCheckedOneProofAtATime() throws Exception {
        var ed25519 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var mlDsa = mlDsa44();

        var signed = DataIntegrityProofs.addProofs(document(), List.of(
                new SigningKey("https://elysium.example/users/alice#ed25519-key", ed25519.getPrivate()),
                new SigningKey("https://elysium.example/users/alice#mldsa44-key", mlDsa.getPrivate())), NOW);

        var proofs = (ArrayNode) signed.get("proof");
        assertThat(proofs.valueStream().map(proof -> proof.get("cryptosuite").stringValue()))
                .containsExactly("eddsa-jcs-2022", "mldsa44-jcs-2024");
        assertThat(ProofVerifier.verifies(signed, (ObjectNode) proofs.get(0), pem(ed25519.getPublic()))).isTrue();
        assertThat(ProofVerifier.verifies(signed, (ObjectNode) proofs.get(1), pem(mlDsa.getPublic()))).isTrue();
        var candidates = DataIntegrityProofs.candidates(signed, NOW);
        assertThat(candidates).hasSize(2);
        assertThat(candidates.get(0).signature().test(ed25519.getPublic())).isTrue();
        assertThat(candidates.get(1).signature().test(mlDsa.getPublic())).isTrue();
    }

    @Test
    void aKeyOnlyChecksItsOwnSuitesProofs() throws Exception {
        var ed25519 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var mlDsa = mlDsa44();
        var signed = DataIntegrityProofs.addProofs(document(), List.of(
                new SigningKey("https://elysium.example/k1", ed25519.getPrivate()),
                new SigningKey("https://elysium.example/k2", mlDsa.getPrivate())), NOW);

        var candidates = DataIntegrityProofs.candidates(signed, NOW);

        assertThat(candidates.get(0).signature().test(mlDsa.getPublic())).isFalse();
        assertThat(candidates.get(1).signature().test(ed25519.getPublic())).isFalse();
        assertThat(candidates.get(1).signature().test(mlDsa44().getPublic())).as("another ML-DSA key").isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"zSignatureInBase58", "uAAAA=", "u!!!!"})
    void leavesOutAProofValueThatIsNotBase64url(String proofValue) throws Exception {
        var signed = vector();
        ((ObjectNode) signed.get("proof")).put("proofValue", proofValue);

        assertThat(DataIntegrityProofs.candidates(signed, CREATED)).isEmpty();
    }

    @Test
    void leavesOutAProofValueLongerThanAnyMlDsa44Signature() throws Exception {
        var signed = vector();
        ((ObjectNode) signed.get("proof")).put("proofValue", "u" + "A".repeat(3228));

        assertThat(DataIntegrityProofs.candidates(signed, CREATED)).isEmpty();
    }

    private static ObjectNode vector() throws Exception {
        return (ObjectNode) JSON.readTree(resource("w3c-mldsa44-signed.json"));
    }

    private static String vectorKeyId() throws Exception {
        return vector().get("proof").get("verificationMethod").stringValue();
    }

    /**
     * The vector's {@code verificationMethod} is a {@code did:key} that holds the key's multibase.
     */
    private static PublicKey vectorKey() throws Exception {
        var multibase = vectorKeyId().substring("did:key:".length());
        var fragment = multibase.indexOf('#');
        return Multikey.parse(fragment == -1 ? multibase : multibase.substring(0, fragment));
    }

    private static ObjectNode document() {
        return (ObjectNode) JSON.readTree(DOCUMENT);
    }

    private static KeyPair mlDsa44() throws Exception {
        return KeyPairGenerator.getInstance("ML-DSA-44").generateKeyPair();
    }

    private static String pem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }
}
