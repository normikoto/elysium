package dev.biribiri.elysium.federation.signature;

import dev.biribiri.elysium.federation.signature.SignatureVerificationException.Failure;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.DomainBlocks;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Uses a made-up signature format throughout, which shows that the verifier doesn't depend on the format.
 */
class SignatureVerifierTests {

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    private static final String KEY_ID = "https://remote.example/users/bob#main-key";
    private static final URI OWNER = URI.create("https://remote.example/users/bob");
    private static final byte[] BASE = "signed text".getBytes(StandardCharsets.UTF_8);
    private static final HttpRequestData REQUEST =
            new HttpRequestData("POST", "/inbox", new HttpHeaders(), new byte[0]);
    private static final InstanceProperties INSTANCE = new InstanceProperties(URI.create("https://example.test"));

    private final PublicKeyResolver keys = mock();
    private final DomainBlocks blocks = mock();
    private final ActorService actors = mock();
    private final ResolvedKey key = new ResolvedKey(KEY_ID, OWNER, SignatureFixtures.publicKey(), ResolvedKey.Use.HTTP_SIGNATURES);

    @BeforeEach
    void resolvesTheKey() {
        when(keys.resolve(any(), any())).thenReturn(key);
    }

    @Test
    void acceptsAValidSignatureWithoutRefreshingTheKey() {
        assertThat(verifier(scheme(claim(NOW, null))).verify(REQUEST, SignatureFixtures.UNLIMITED)).isEqualTo(new VerifiedSignature(KEY_ID, OWNER));
        verify(keys, never()).refresh(any(), any(), any());
    }

    /**
     * As an actor lists them in assertionMethod, for a signature that doesn't name its algorithm.
     */
    @ParameterizedTest
    @CsvSource({"Ed25519, ED25519", "ML-DSA-44, ML_DSA_44"})
    void acceptsAnAssertionMethodKeyWithTheAlgorithmForItsType(String keyType, SignatureAlgorithm algorithm) {
        var pair = keyPair(keyType);
        when(keys.resolve(any(), any()))
                .thenReturn(new ResolvedKey(KEY_ID, OWNER, pair.getPublic(), ResolvedKey.Use.INTEGRITY_PROOFS));
        var claim = new SignatureClaim(KEY_ID, EnumSet.allOf(SignatureAlgorithm.class), BASE,
                algorithm.sign(pair.getPrivate(), BASE), NOW, null);

        assertThat(verifier(scheme(claim)).verify(REQUEST, SignatureFixtures.UNLIMITED))
                .isEqualTo(new VerifiedSignature(KEY_ID, OWNER));
        verify(keys, never()).refresh(any(), any(), any());
    }

    /**
     * A draft-cavage signature is RSA only, so even a valid Ed25519 signature doesn't pass as one.
     */
    @Test
    void rejectsAKeyOfAnotherTypeThanTheClaimsAlgorithms() {
        var pair = keyPair("Ed25519");
        when(keys.resolve(any(), any()))
                .thenReturn(new ResolvedKey(KEY_ID, OWNER, pair.getPublic(), ResolvedKey.Use.INTEGRITY_PROOFS));
        when(keys.refresh(any(), any(), any())).thenReturn(Optional.empty());
        var claim = new SignatureClaim(KEY_ID, Set.of(SignatureAlgorithm.RSA_SHA256), BASE,
                SignatureAlgorithm.ED25519.sign(pair.getPrivate(), BASE), NOW, null);

        assertFails(verifier(scheme(claim)), Failure.REJECTED);
    }

    @Test
    void rejectsAnMlDsa44KeyForASignatureThatNamesEd25519() {
        var pair = keyPair("ML-DSA-44");
        when(keys.resolve(any(), any()))
                .thenReturn(new ResolvedKey(KEY_ID, OWNER, pair.getPublic(), ResolvedKey.Use.INTEGRITY_PROOFS));
        when(keys.refresh(any(), any(), any())).thenReturn(Optional.empty());
        var claim = new SignatureClaim(KEY_ID, Set.of(SignatureAlgorithm.ED25519), BASE,
                SignatureAlgorithm.ML_DSA_44.sign(pair.getPrivate(), BASE), NOW, null);

        assertFails(verifier(scheme(claim)), Failure.REJECTED);
    }

    @Test
    void refreshesAnAssertionMethodKeyThatChanged() {
        var stale = keyPair("ML-DSA-44");
        var current = keyPair("ML-DSA-44");
        var staleKey = new ResolvedKey(KEY_ID, OWNER, stale.getPublic(), ResolvedKey.Use.INTEGRITY_PROOFS);
        when(keys.resolve(any(), any())).thenReturn(staleKey);
        when(keys.refresh(any(), any(), any())).thenReturn(
                Optional.of(new ResolvedKey(KEY_ID, OWNER, current.getPublic(), ResolvedKey.Use.INTEGRITY_PROOFS)));
        var claim = new SignatureClaim(KEY_ID, Set.of(SignatureAlgorithm.ML_DSA_44), BASE,
                SignatureAlgorithm.ML_DSA_44.sign(current.getPrivate(), BASE), NOW, null);

        assertThat(verifier(scheme(claim)).verify(REQUEST, SignatureFixtures.UNLIMITED))
                .isEqualTo(new VerifiedSignature(KEY_ID, OWNER));
        verify(keys).refresh(any(), eq(staleKey), any());
    }

    @Test
    void refusesAKeyOnABlockedServerWithoutLookingItUp() {
        when(blocks.isBlocked("remote.example")).thenReturn(true);

        assertFails(verifier(scheme(claim(NOW, null))), Failure.DOMAIN_BLOCKED);

        verify(keys, never()).resolve(any(), any());
        verify(keys, never()).refresh(any(), any(), any());
    }

    @Test
    void usesTheFirstSchemeThatApplies() {
        var skipped = new FakeScheme(false, invalidClaim(NOW));
        var preferred = scheme(claim(NOW, null));
        var fallback = new FakeScheme(true, invalidClaim(NOW));

        assertThat(verifier(skipped, preferred, fallback).verify(REQUEST, SignatureFixtures.UNLIMITED).keyId()).isEqualTo(KEY_ID);
    }

    @Test
    void failsIfNoSchemeApplies() {
        assertFails(verifier(new FakeScheme(false, claim(NOW, null))), Failure.NO_SUPPORTED_SIGNATURE);
    }

    @Test
    void passesOnAFailureFromTheScheme() {
        var malformed = new SignatureScheme() {
            @Override
            public boolean appliesTo(HttpRequestData request) {
                return true;
            }

            @Override
            public SignatureClaim parse(HttpRequestData request) {
                throw new SignatureVerificationException(Failure.MALFORMED, "bad");
            }
        };

        assertFails(verifier(malformed), Failure.MALFORMED);
        verify(keys, never()).resolve(any(), any());
    }

    /**
     * Seconds from now. The clock skew allowed is an hour, the default lifetime five minutes, and the longest a
     * signature can claim twelve hours.
     */
    @ParameterizedTest
    @CsvSource(textBlock = """
            # created, expires, accepted
            3600,     ,         true
            3601,     ,         false
            -3900,    ,         true
            -3901,    ,         false
            -7200,    -3600,    true
            -7200,    -3601,    false
            -46800,   31536000, true
            -46801,   31536000, false
            """)
    void acceptsOnlyWithinTheLifetimeAndClockSkew(long created, @Nullable Long expires, boolean accepted) {
        var expiry = expires == null ? null : NOW.plusSeconds(expires);
        var verifier = verifier(scheme(claim(NOW.plusSeconds(created), expiry)));

        if (accepted) {
            assertThat(verifier.verify(REQUEST, SignatureFixtures.UNLIMITED)).isNotNull();
        } else {
            assertFails(verifier, Failure.REJECTED);
            verify(keys, never()).resolve(any(), any());
        }
    }

    @Test
    void rejectsAKeyIdItWontLookUpWithoutAskingForTheKey() {
        var claim = new SignatureClaim(
                "acct:bob@remote.example", Set.of(SignatureAlgorithm.RSA_SHA256), BASE, sign(BASE), NOW, null);

        assertFails(verifier(scheme(claim)), Failure.REJECTED);
        verify(keys, never()).resolve(any(), any());
    }

    @Test
    void passesOnAKeyFailure() {
        when(keys.resolve(any(), any())).thenThrow(new SignatureVerificationException(Failure.KEY_UNAVAILABLE, "down"));

        assertFails(verifier(scheme(claim(NOW, null))), Failure.KEY_UNAVAILABLE);
    }

    @Test
    void refreshesTheKeyWhenTheSignatureDoesNotMatch() {
        var staleKey = new ResolvedKey(KEY_ID, OWNER, otherKey(), ResolvedKey.Use.HTTP_SIGNATURES);
        when(keys.resolve(any(), any())).thenReturn(staleKey);
        when(keys.refresh(any(), any(), any())).thenReturn(Optional.of(key));

        assertThat(verifier(scheme(claim(NOW, null))).verify(REQUEST, SignatureFixtures.UNLIMITED)).isEqualTo(new VerifiedSignature(KEY_ID, OWNER));
        verify(keys).refresh(any(), eq(staleKey), any());
    }

    @Test
    void rejectsIfThereIsNoDifferentKeyToTry() {
        when(keys.resolve(any(), any())).thenReturn(new ResolvedKey(KEY_ID, OWNER, otherKey(), ResolvedKey.Use.HTTP_SIGNATURES));
        when(keys.refresh(any(), any(), any())).thenReturn(Optional.empty());

        assertFails(verifier(scheme(claim(NOW, null))), Failure.REJECTED);
    }

    @Test
    void rejectsIfTheRefreshedKeyDoesNotMatchEither() {
        when(keys.resolve(any(), any())).thenReturn(new ResolvedKey(KEY_ID, OWNER, otherKey(), ResolvedKey.Use.HTTP_SIGNATURES));
        when(keys.refresh(any(), any(), any())).thenReturn(Optional.of(new ResolvedKey(KEY_ID, OWNER, otherKey(), ResolvedKey.Use.HTTP_SIGNATURES)));

        assertFails(verifier(scheme(invalidClaim(NOW))), Failure.REJECTED);
    }

    @Test
    void passesOnAFailureFromARefresh() {
        when(keys.resolve(any(), any())).thenReturn(new ResolvedKey(KEY_ID, OWNER, otherKey(), ResolvedKey.Use.HTTP_SIGNATURES));
        when(keys.refresh(any(), any(), any())).thenThrow(new SignatureVerificationException(Failure.KEY_UNAVAILABLE, "down"));

        assertFails(verifier(scheme(claim(NOW, null))), Failure.KEY_UNAVAILABLE);
    }

    private SignatureVerifier verifier(SignatureScheme... schemes) {
        return new SignatureVerifier(List.of(schemes), keys, INSTANCE, blocks, actors, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void assertFails(SignatureVerifier verifier, Failure failure) {
        assertThatThrownBy(() -> verifier.verify(REQUEST, SignatureFixtures.UNLIMITED))
                .isInstanceOfSatisfying(SignatureVerificationException.class,
                        e -> assertThat(e.failure()).isEqualTo(failure));
    }

    private static FakeScheme scheme(SignatureClaim claim) {
        return new FakeScheme(true, claim);
    }

    private static SignatureClaim claim(Instant created, @Nullable Instant expires) {
        return new SignatureClaim(KEY_ID, Set.of(SignatureAlgorithm.RSA_SHA256), BASE, sign(BASE), created, expires);
    }

    private static SignatureClaim invalidClaim(Instant created) {
        return new SignatureClaim(KEY_ID, Set.of(SignatureAlgorithm.RSA_SHA256), BASE, new byte[256], created, null);
    }

    private static byte[] sign(byte[] base) {
        return SignatureAlgorithm.RSA_SHA256.sign(SignatureFixtures.privateKey(), base);
    }

    private static KeyPair keyPair(String algorithm) {
        try {
            return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PublicKey otherKey() {
        return PublicKeyPem.parse(SignatureFixtures.newPublicKeyPem(2048));
    }

    /**
     * A signature format that always gives the same claim.
     */
    private record FakeScheme(boolean applies, SignatureClaim claim) implements SignatureScheme {

        @Override
        public boolean appliesTo(HttpRequestData request) {
            return applies;
        }

        @Override
        public SignatureClaim parse(HttpRequestData request) {
            return claim;
        }
    }
}
