package dev.biribiri.elysium.federation.signature;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.federation.signature.StructuredFields.InnerList;
import dev.biribiri.elysium.federation.vocab.Multikey;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks each algorithm against the test vectors of the spec that defines it, so that they're not only checked against
 * signatures this project made.
 */
class SignatureAlgorithmTests {

    /**
     * RFC 9421's test-key-ed25519, from Appendix B.1.4.
     */
    private static final String RFC_TEST_KEY_ED25519 = "MCowBQYDK2VwAyEAJrQLj5P/89iXES9+vFgrIy29clF9CC/oPPsw3c5D0bs=";

    private static final String RFC_CONTENT_DIGEST =
            "sha-512=:WZDPaVn/7XgHaAy8pmojAkGWoRx2UFChF41A2svX+TaPm+AbwAgBWnrIiYllu7BNNyealdVLvRwEmTHWXvJwew==:";

    /**
     * The varint of the mldsa-44-pub multicodec, which {@link Multikey#parse} expects ahead of the raw key.
     */
    private static final byte[] ML_DSA_44_MULTICODEC = {(byte) 0x90, 0x24};

    /**
     * RFC 9421's example in Appendix B.2.6. It doesn't cover the query, so this server wouldn't accept the request, but the
     * base built here has to be what the RFC's key signed.
     */
    @Test
    void verifiesTheRfcsEd25519Example() {
        var headers = new HttpHeaders();
        headers.set("Date", "Tue, 20 Apr 2021 02:07:55 GMT");
        headers.set("Content-Type", "application/json");
        headers.set("Content-Digest", RFC_CONTENT_DIGEST);
        headers.set("Content-Length", "18");
        var request = new HttpRequestData(
                "POST", "/foo?param=Value&Pet=dog", headers, "{\"hello\": \"world\"}".getBytes(StandardCharsets.UTF_8));
        var input = (InnerList) requireNonNull(StructuredFields.parseDictionary("sig-b26=(\"date\" \"@method\" \"@path\" "
                + "\"@authority\" \"content-type\" \"content-length\");created=1618884473;keyid=\"test-key-ed25519\"")
                .get("sig-b26"));
        var signature = Base64.getDecoder().decode(
                "wqcAqbmYJ2ji2glfAMaRy4gruYYnx2nEFN2HN6jrnDnQCK1u02Gb04v9EDgwUPiu4A0w6vuQv5lIp5WPpBKRCw==");
        var base = new Rfc9421SignatureScheme(new InstanceProperties(URI.create("https://example.com")))
                .signatureBase(request, input);
        var key = ed25519Key(RFC_TEST_KEY_ED25519);

        assertThat(SignatureAlgorithm.ED25519.verify(key, base, signature)).isTrue();
        assertThat(SignatureAlgorithm.ED25519.verify(key, altered(base), signature)).isFalse();
        assertThat(SignatureAlgorithm.RSA_SHA256.verify(key, base, signature)).isFalse();
        assertThat(SignatureAlgorithm.ML_DSA_44.verify(key, base, signature)).isFalse();
    }

    /**
     * httpsig-pq's {@code ml-dsa-44-deterministic} vector, read through the scheme as a request would be.
     */
    @Test
    void verifiesHttpsigPqsMlDsa44Vector() throws IOException {
        var vector = vector();
        var key = mlDsa44Key(vector);
        var signature = Base64.getDecoder().decode(vector.path("deterministic_signature_base64").asString());
        var headers = new HttpHeaders();
        headers.set("Host", "example.com");
        headers.set("Date", "Mon, 06 Jul 2026 20:00:00 GMT");
        headers.set("Signature-Input",
                vector.path("serialized_signature_input").asString().substring("Signature-Input: ".length()));
        headers.set("Signature", "sig1=:" + Base64.getEncoder().encodeToString(signature) + ":");
        var request = new HttpRequestData("GET", "/foo?param=Value&Pet=dog", headers, new byte[0]);

        var claim = new Rfc9421SignatureScheme(new InstanceProperties(URI.create("https://example.com"))).parse(request);

        assertThat(claim.signatureBase())
                .isEqualTo(Base64.getDecoder().decode(vector.path("signature_base_base64").asString()));
        assertThat(claim.algorithms()).containsExactly(SignatureAlgorithm.ML_DSA_44);
        assertThat(SignatureFixtures.verifies(claim, key)).isTrue();
    }

    /**
     * The negative cases httpsig-pq asks for, applied to its vector.
     */
    @Test
    void refusesHttpsigPqsAlteredMlDsa44Vectors() throws IOException {
        var vector = vector();
        var key = mlDsa44Key(vector);
        var base = Base64.getDecoder().decode(vector.path("signature_base_base64").asString());
        var signature = Base64.getDecoder().decode(vector.path("deterministic_signature_base64").asString());
        var text = new String(base, StandardCharsets.US_ASCII);
        var flipped = signature.clone();
        flipped[100] ^= 1;

        assertThat(SignatureAlgorithm.ML_DSA_44.verify(key, base, signature)).isTrue();
        assertThat(SignatureAlgorithm.ML_DSA_44.verify(key, altered(base), signature)).isFalse();
        assertThat(verifies(key, text.replace("alg=\"ml-dsa-44\"", "alg=\"ml-dsa-65\""), signature)).isFalse();
        assertThat(verifies(key, text.replace("\n", "\r\n"), signature)).isFalse();
        assertThat(verifies(key, text + "\n", signature)).isFalse();
        assertThat(SignatureAlgorithm.ML_DSA_44.verify(key, base, flipped)).isFalse();
        assertThat(SignatureAlgorithm.ML_DSA_44.verify(key, base, Arrays.copyOf(signature, signature.length - 1)))
                .isFalse();
        assertThat(SignatureAlgorithm.ML_DSA_44.verify(key, base, Arrays.copyOf(signature, signature.length + 1)))
                .isFalse();
        assertThat(SignatureAlgorithm.ML_DSA_44.verify(newKey("ML-DSA-44"), base, signature)).isFalse();
        assertThat(SignatureAlgorithm.ED25519.verify(key, base, signature)).isFalse();
        assertThat(SignatureAlgorithm.RSA_SHA256.verify(key, base, signature)).isFalse();
    }

    /**
     * The JDK would check an ML-DSA-65 key with a generic ML-DSA signature, and an Ed448 key with a generic EdDSA one.
     */
    @Test
    void refusesKeysOfOtherParameterSets() {
        var base = "signed text".getBytes(StandardCharsets.UTF_8);

        assertThat(SignatureAlgorithm.ML_DSA_44.verify(newKey("ML-DSA-65"), base, new byte[2420])).isFalse();
        assertThat(SignatureAlgorithm.ED25519.verify(newKey("Ed448"), base, new byte[64])).isFalse();
    }

    @Test
    void findsAlgorithmsByTheirRfc9421Names() {
        for (var algorithm : SignatureAlgorithm.values()) {
            assertThat(SignatureAlgorithm.fromRfc9421(algorithm.rfc9421Name())).contains(algorithm);
        }
        assertThat(SignatureAlgorithm.fromRfc9421("ML-DSA-44")).isEmpty();
    }

    private static boolean verifies(PublicKey key, String base, byte[] signature) {
        return SignatureAlgorithm.ML_DSA_44.verify(key, base.getBytes(StandardCharsets.US_ASCII), signature);
    }

    private static byte[] altered(byte[] base) {
        var altered = base.clone();
        altered[0] ^= 1;
        return altered;
    }

    private static JsonNode vector() throws IOException {
        try (var in = SignatureAlgorithmTests.class.getResourceAsStream("/signatures/httpsig-pq-ml-dsa-44.json")) {
            return JsonMapper.builder().build().readTree(requireNonNull(in, "The vector is a test resource"));
        }
    }

    private static PublicKey mlDsa44Key(JsonNode vector) {
        var raw = Base64.getDecoder().decode(vector.path("public_key_base64").asString());
        var prefixed = new byte[ML_DSA_44_MULTICODEC.length + raw.length];
        System.arraycopy(ML_DSA_44_MULTICODEC, 0, prefixed, 0, ML_DSA_44_MULTICODEC.length);
        System.arraycopy(raw, 0, prefixed, ML_DSA_44_MULTICODEC.length, raw.length);
        return Multikey.parse("u" + Base64.getUrlEncoder().withoutPadding().encodeToString(prefixed));
    }

    private static PublicKey ed25519Key(String spki) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(spki)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PublicKey newKey(String algorithm) {
        try {
            return KeyPairGenerator.getInstance(algorithm).generateKeyPair().getPublic();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
