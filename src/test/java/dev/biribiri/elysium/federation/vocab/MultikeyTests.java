package dev.biribiri.elysium.federation.vocab;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MultikeyTests {

    private static final URI ALICE = URI.create("https://elysium.example/users/alice");

    @Test
    void encodesAnEd25519KeyAsFep521aDescribes() throws Exception {
        var publicKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic();

        var key = Multikey.ed25519(ALICE + "#ed25519-key", ALICE, pem(publicKey.getEncoded()));

        assertThat(key.id()).isEqualTo(ALICE + "#ed25519-key");
        assertThat(key.type()).isEqualTo("Multikey");
        assertThat(key.controller()).isEqualTo(ALICE);
        // Every Ed25519 key starts like this once it has its prefix.
        assertThat(key.publicKeyMultibase()).startsWith("z6Mk");
        var decoded = decodeBase58(key.publicKeyMultibase().substring(1));
        var spki = publicKey.getEncoded();
        assertThat(decoded).hasSize(34);
        assertThat(Arrays.copyOf(decoded, 2)).containsExactly(0xed, 0x01);
        assertThat(Arrays.copyOfRange(decoded, 2, 34)).isEqualTo(Arrays.copyOfRange(spki, spki.length - 32, spki.length));
    }

    @Test
    void refusesAnRsaKey() throws Exception {
        var rsa = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();

        assertThatThrownBy(() -> Multikey.ed25519(ALICE + "#ed25519-key", ALICE, pem(rsa.getEncoded())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readsBackTheKeyItEncodes() throws Exception {
        var publicKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic();
        var key = Multikey.ed25519(ALICE + "#ed25519-key", ALICE, pem(publicKey.getEncoded()));

        assertThat(Multikey.parse(key.publicKeyMultibase())).isEqualTo(publicKey);
    }

    /**
     * The key from the test vectors in W3C's Data Integrity EdDSA Cryptosuites, and FEP-521a's example.
     */
    @Test
    void readsAKeyFromAnotherImplementation() {
        var key = Multikey.parse("z6MkrJVnaZkeFzdQyMZu1cgjg7k1pZZ6pvBQ7XJPt4swbTQ2");

        var spki = key.getEncoded();
        assertThat(HexFormat.of().formatHex(Arrays.copyOfRange(spki, spki.length - 32, spki.length)))
                .isEqualTo("b00d8d938e7f773d51565aad36a623f5344f7f5d1960f9cf3e8e12620ea2810f");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "6MkrJVnaZkeFzdQyMZu1cgjg7k1pZZ6pvBQ7XJPt4swbTQ2",
            "z6MkrJVnaZkeFzdQyMZu1cgjg7k1pZZ6pvBQ7XJPt4swbTQ",
            "z0MkrJVnaZkeFzdQyMZu1cgjg7k1pZZ6pvBQ7XJPt4swbTQ2",
            // A secp256k1 key, whose multicodec prefix is 0xe7.
            "zQ3shokFTS3brHcDQrn82RUDfCZESWL1ZdCEJwekUDPQiYBme"
    })
    void refusesAnythingButAnEd25519OrMlDsa44Key(String multibase) {
        assertThatThrownBy(() -> Multikey.parse(multibase)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void encodesAnMlDsa44KeyInBase64url() throws Exception {
        var publicKey = KeyPairGenerator.getInstance("ML-DSA-44").generateKeyPair().getPublic();

        var key = Multikey.mlDsa44(ALICE + "#mldsa44-key", ALICE, pem(publicKey.getEncoded()));

        assertThat(key.id()).isEqualTo(ALICE + "#mldsa44-key");
        assertThat(key.type()).isEqualTo("Multikey");
        assertThat(key.controller()).isEqualTo(ALICE);
        assertThat(key.publicKeyMultibase()).startsWith("u").hasSize(1753).doesNotContain("=", "+", "/");
        var decoded = Base64.getUrlDecoder().decode(key.publicKeyMultibase().substring(1));
        var spki = publicKey.getEncoded();
        assertThat(decoded).hasSize(1314);
        assertThat(Arrays.copyOf(decoded, 2)).containsExactly(0x90, 0x24);
        assertThat(Arrays.copyOfRange(decoded, 2, 1314))
                .isEqualTo(Arrays.copyOfRange(spki, spki.length - 1312, spki.length));
        assertThat(Multikey.parse(key.publicKeyMultibase())).isEqualTo(publicKey);
    }

    /**
     * The key in the {@code did:key} of the {@code mldsa44-jcs-2024} test vector in W3C's Quantum-Resistant Cryptosuites.
     */
    @Test
    void readsAnMlDsa44KeyFromAnotherImplementation() throws Exception {
        var vector = new String(MultikeyTests.class.getResourceAsStream("/proof/w3c-mldsa44-signed.json").readAllBytes(),
                StandardCharsets.UTF_8);
        var matcher = Pattern.compile("did:key:(u[A-Za-z0-9_-]+)").matcher(vector);
        assertThat(matcher.find()).isTrue();

        var key = Multikey.parse(matcher.group(1));

        assertThat(key.getAlgorithm()).startsWith("ML-DSA");
        assertThat(key.getEncoded()).hasSize(1334);
    }

    @Test
    void refusesAnMlDsa44KeyThatIsNotOne() throws Exception {
        var rsa = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        var ed25519 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic();

        assertThatThrownBy(() -> Multikey.mlDsa44(ALICE + "#mldsa44-key", ALICE, pem(rsa.getEncoded())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Multikey.mlDsa44(ALICE + "#mldsa44-key", ALICE, pem(ed25519.getEncoded())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesAnMlDsa44KeyInAnotherEncodingOrOfAnotherSize() throws Exception {
        var publicKey = KeyPairGenerator.getInstance("ML-DSA-44").generateKeyPair().getPublic();
        var multibase = Multikey.mlDsa44(ALICE + "#mldsa44-key", ALICE, pem(publicKey.getEncoded())).publicKeyMultibase();
        var prefixed = Base64.getUrlDecoder().decode(multibase.substring(1));
        var wrongPrefix = prefixed.clone();
        wrongPrefix[1] = 0x25;
        var bigger = KeyPairGenerator.getInstance("ML-DSA-65").generateKeyPair().getPublic().getEncoded();

        for (var refused : new String[]{
                "z" + Base58.encode(prefixed),
                multibase + "=",
                multibase.substring(0, multibase.length() - 4),
                multibase + "AAAA",
                "u" + Base64.getUrlEncoder().withoutPadding().encodeToString(wrongPrefix),
                "u" + Base64.getUrlEncoder().withoutPadding().encodeToString(bigger),
                "m" + Base64.getEncoder().withoutPadding().encodeToString(prefixed)
        }) {
            assertThatThrownBy(() -> Multikey.parse(refused)).as(refused.substring(0, 8))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static String pem(byte[] der) {
        return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(der) + "\n-----END PUBLIC KEY-----\n";
    }

    /**
     * Written separately from {@link Base58}, so that this test doesn't only check that it agrees with itself.
     */
    private static byte[] decodeBase58(String text) {
        var alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
        var value = BigInteger.ZERO;
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            value = value.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(alphabet.indexOf(c)));
        }
        var bytes = value.toByteArray();
        // BigInteger adds a zero byte when the top bit is set. A key's first byte, 0xed, has it set.
        return bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }
}
