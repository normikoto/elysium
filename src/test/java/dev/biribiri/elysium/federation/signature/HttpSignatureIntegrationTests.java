package dev.biribiri.elysium.federation.signature;

import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.signing.ActorSigningKeys;
import dev.biribiri.elysium.actor.signing.SigningKey;
import dev.biribiri.elysium.federation.vocab.Multikey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Signs a request with a real local actor's key from the database, and checks it with the application's own beans. The
 * base URL gives this class its own context, and so its own database.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://signatures.example")
class HttpSignatureIntegrationTests {

    private static final byte[] BODY = "{\"type\":\"Create\"}".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private ActorService actors;

    @Autowired
    private ActorSigningKeys signingKeys;

    @Autowired
    private CavageRequestSigner signer;

    @Autowired
    private Rfc9421RequestSigner rfc9421Signer;

    @Autowired
    private List<RequestSigner> signers;

    @Autowired
    private SignatureVerifier verifier;

    /**
     * A spy, so that only the documents a test stubs are made up, and other fetches still go through the real client.
     */
    @MockitoSpyBean
    private ActivityDocuments documents;

    @ParameterizedTest
    @CsvSource({"alice, false", "grace, true"})
    void verifiesARequestSignedWithALocalActorsKeyInEitherFormat(String username, boolean rfc9421) {
        var actor = actors.createLocalIfAbsent(username, created -> {
        }).orElseThrow();
        var key = signingKeys.forActor(actor).orElseThrow();
        RequestSigner format = rfc9421 ? rfc9421Signer : signer;
        var headers = new HttpHeaders();
        headers.addAll(format.sign("POST", URI.create("https://signatures.example/users/bob/inbox"), BODY, key));

        var verified = verifier.verify(
                new HttpRequestData("POST", "/users/bob/inbox", headers, BODY), SignatureFixtures.UNLIMITED);

        assertThat(verified).isEqualTo(new VerifiedSignature(actor.publicKeyId(), actor.uri()));
    }

    /**
     * Fetches the key from a remote actor's {@code assertionMethod}, as FEP-521a lists it, since that's the only place
     * actors publish these keys.
     */
    @ParameterizedTest
    @CsvSource({"Ed25519, ed25519, ed25519-key", "ML-DSA-44, ml-dsa-44, mldsa44-key"})
    void verifiesAnRfc9421SignatureWithAKeyFromARemoteActorsAssertionMethod(
            String keyType, String algorithm, String fragment) throws Exception {
        var actor = URI.create("https://" + UUID.randomUUID() + ".test/users/carol");
        var pair = KeyPairGenerator.getInstance(keyType).generateKeyPair();
        var keyId = actor + "#" + fragment;
        DocumentStubs.actor(documents, actor, actorDocument(actor, keyId, pair));

        var verified = verifier.verify(
                rfc9421Signed(keyId, algorithm, SignatureAlgorithm.fromRfc9421(algorithm).orElseThrow(), pair),
                SignatureFixtures.UNLIMITED);

        assertThat(verified).isEqualTo(new VerifiedSignature(keyId, actor));
    }

    @Test
    void rejectsASignatureWhoseAlgorithmIsntTheKeys() throws Exception {
        var actor = URI.create("https://" + UUID.randomUUID() + ".test/users/carol");
        var pair = KeyPairGenerator.getInstance("ML-DSA-44").generateKeyPair();
        var keyId = actor + "#mldsa44-key";
        DocumentStubs.actor(documents, actor, actorDocument(actor, keyId, pair));
        var request = rfc9421Signed(keyId, "ed25519", SignatureAlgorithm.ML_DSA_44, pair);

        assertThatThrownBy(() -> verifier.verify(request, SignatureFixtures.UNLIMITED))
                .isInstanceOfSatisfying(SignatureVerificationException.class,
                        e -> assertThat(e.failure()).isEqualTo(SignatureVerificationException.Failure.REJECTED));
    }

    @Test
    void rejectsOneActorSigningWithAnothersKeyId() {
        var dave = actors.createLocalIfAbsent("dave", actor -> {
        }).orElseThrow();
        var erin = actors.createLocalIfAbsent("erin", actor -> {
        }).orElseThrow();
        var forged = new SigningKey(erin.publicKeyId(), signingKeys.forActor(dave).orElseThrow().privateKey());

        assertThatThrownBy(() -> verifier.verify(signed("/users/bob/inbox", BODY, forged), SignatureFixtures.UNLIMITED))
                .isInstanceOfSatisfying(SignatureVerificationException.class,
                        e -> assertThat(e.failure()).isEqualTo(SignatureVerificationException.Failure.REJECTED));
    }

    /**
     * The other tests use made-up clients and resolvers to reach a loopback server, so this checks what the application
     * actually runs with.
     */
    @Test
    void neverConnectsToAKeyIdOnAPrivateAddress() throws Exception {
        var frank = actors.createLocalIfAbsent("frank", actor -> {
        }).orElseThrow();
        var privateKey = signingKeys.forActor(frank).orElseThrow().privateKey();

        try (var server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(500);
            var keyId = "https://127.0.0.1:" + server.getLocalPort() + "/users/frank#main-key";

            var request = signed("/users/bob/inbox", BODY, new SigningKey(keyId, privateKey));

            assertThatThrownBy(() -> verifier.verify(request, SignatureFixtures.UNLIMITED))
                    .isInstanceOfSatisfying(SignatureVerificationException.class,
                            e -> assertThat(e.failure()).isEqualTo(SignatureVerificationException.Failure.REJECTED));
            assertThatThrownBy(server::accept).isInstanceOf(SocketTimeoutException.class);
        }
    }

    @Test
    void hasNoSigningKeyForAnActorThatIsNotLocal() {
        var remote = new Actor(
                UUID.randomUUID(), URI.create("https://remote.example/users/bob"), "bob", "remote.example",
                URI.create("https://remote.example/users/bob/inbox"),
                URI.create("https://remote.example/users/bob/outbox"),
                null, "unused", Instant.EPOCH, Instant.EPOCH);

        assertThat(signingKeys.forActor(remote)).isEmpty();
    }

    @Test
    void injectsTheCavageSignerFirstAndThenRfc9421s() {
        assertThat(signers).containsExactly(signer, rfc9421Signer);
    }

    @Test
    void signsWithTheInstanceActorsPublishedKey() {
        var instanceActor = actors.instanceActor();
        var key = signingKeys.forInstance();
        var signature = SignatureAlgorithm.RSA_SHA256.sign(key.privateKey(), BODY);

        assertThat(key.keyId()).isEqualTo("https://signatures.example/actor#main-key");
        assertThat(SignatureAlgorithm.RSA_SHA256.verify(PublicKeyPem.parse(instanceActor.publicKeyPem()), BODY, signature))
                .isTrue();
    }

    private static JsonNode actorDocument(URI actor, String keyId, KeyPair pair) {
        var pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
        var key = pair.getPublic().getAlgorithm().startsWith("ML-DSA")
                ? Multikey.mlDsa44(keyId, actor, pem)
                : Multikey.ed25519(keyId, actor, pem);
        var document = JsonNodeFactory.instance.objectNode()
                .put("id", actor.toString())
                .put("type", "Person")
                .put("inbox", actor + "/inbox");
        document.putArray("assertionMethod").addObject()
                .put("id", key.id())
                .put("type", key.type())
                .put("controller", key.controller().toString())
                .put("publicKeyMultibase", key.publicKeyMultibase());
        return document;
    }

    /**
     * Signed as Rfc9421RequestSigner signs, which only uses RSA, but with another algorithm.
     *
     * @param name what the signature says its algorithm is
     */
    private static HttpRequestData rfc9421Signed(
            String keyId, String name, SignatureAlgorithm algorithm, KeyPair pair) {
        var path = "/users/bob/inbox";
        var digest = "sha-256=:" + Base64.getEncoder().encodeToString(Digests.sha256(BODY)) + ":";
        var params = "(\"@method\" \"@target-uri\" \"content-digest\");created=%d;keyid=\"%s\";alg=\"%s\""
                .formatted(Instant.now().getEpochSecond(), keyId, name);
        var base = """
                "@method": POST
                "@target-uri": https://signatures.example%s
                "content-digest": %s
                "@signature-params": %s""".formatted(path, digest, params);
        var signature = algorithm.sign(pair.getPrivate(), base.getBytes(StandardCharsets.ISO_8859_1));
        var headers = new HttpHeaders();
        headers.set("Content-Digest", digest);
        headers.set("Signature-Input", "sig1=" + params);
        headers.set("Signature", "sig1=:" + Base64.getEncoder().encodeToString(signature) + ":");
        return new HttpRequestData("POST", path, headers, BODY);
    }

    private HttpRequestData signed(String path, byte[] body, SigningKey key) {
        var headers = new HttpHeaders();
        headers.addAll(signer.sign("POST", URI.create("https://signatures.example" + path), body, key));
        return new HttpRequestData("POST", path, headers, body);
    }
}
