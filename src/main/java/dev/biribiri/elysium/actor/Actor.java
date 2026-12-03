package dev.biribiri.elysium.actor;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A local or remote account. The URI is its global identity.
 *
 * @param outboxUri    its outbox. This can be null for a remote actor, whose document doesn't have to include one.
 * @param sharedInboxUri its shared inbox, or null if it doesn't have one. It's always null for a local actor, whose shared
 *                     inbox is {@link InstanceProperties#sharedInboxUri}.
 * @param publicKeyPem its public key. This can be null for a remote actor, whose document doesn't have to include one, and
 *                     for a local actor that was deleted long enough ago.
 * @param updatedAt    when this was last written, which for a remote actor says how old the copy is
 * @param suspendedAt  when it was suspended, or null if it isn't
 * @param deletedAt    when it was deleted, or null if it isn't. Only local actors can be.
 * @param webfinger    a remote actor's verified WebFinger address, or null to use its username and domain
 */
public record Actor(
        UUID id,
        URI uri,
        String username,
        String domain,
        URI inboxUri,
        @Nullable URI outboxUri,
        @Nullable URI sharedInboxUri,
        @Nullable String publicKeyPem,
        Instant createdAt,
        Instant updatedAt,
        @Nullable Instant suspendedAt,
        @Nullable Instant deletedAt,
        @Nullable String webfinger
) {

    private static final Pattern VALID_LOCAL_USERNAME = Pattern.compile("[A-Za-z0-9_]{1,30}");

    /**
     * An actor that's neither suspended nor deleted.
     */
    public Actor(
            UUID id,
            URI uri,
            String username,
            String domain,
            URI inboxUri,
            @Nullable URI outboxUri,
            @Nullable URI sharedInboxUri,
            @Nullable String publicKeyPem,
            Instant createdAt,
            Instant updatedAt) {
        this(id, uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, createdAt, updatedAt, null, null);
    }

    public Actor(
            UUID id, URI uri, String username, String domain, URI inboxUri, @Nullable URI outboxUri,
            @Nullable URI sharedInboxUri, @Nullable String publicKeyPem, Instant createdAt, Instant updatedAt,
            @Nullable Instant suspendedAt, @Nullable Instant deletedAt) {
        this(id, uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, createdAt, updatedAt,
                suspendedAt, deletedAt, null);
    }

    public String address() {
        return webfinger != null ? webfinger : username + "@" + domain;
    }

    /**
     * The domain of a remote actor's verified address, in lowercase, or null if it has none. Instance domain blocks cover
     * it as well as the actor's own domain.
     */
    public @Nullable String addressDomain() {
        return webfinger == null ? null : webfinger.substring(webfinger.indexOf('@') + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * The host of a remote actor's own server, when its verified address shows another domain, or null. A domain block on
     * either one covers the actor, so admins are shown both.
     */
    public @Nullable String serverNotInAddress() {
        var address = addressDomain();
        var server = domain.replaceFirst(":[0-9]+$", "");
        return address == null || address.replaceFirst(":[0-9]+$", "").equalsIgnoreCase(server) ? null : server;
    }

    public boolean isSuspended() {
        return suspendedAt != null;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public boolean isActive() {
        return !isSuspended() && !isDeleted();
    }

    /**
     * The ID of this actor's public key, which other servers use to find the key that checks its signatures.
     */
    public String publicKeyId() {
        return uri + "#main-key";
    }

    /**
     * The ID of the Ed25519 key that checks this actor's integrity proofs. It's separate from {@link #publicKeyId()},
     * because servers that only know {@code publicKey} expect an RSA key there.
     */
    public String proofKeyId() {
        return uri + "#ed25519-key";
    }

    /**
     * The ID of the ML-DSA-44 key that checks this actor's {@code mldsa44-jcs-2024} integrity proofs.
     */
    public String mlDsaProofKeyId() {
        return uri + "#mldsa44-key";
    }

    public static boolean isValidLocalUsername(String username) {
        return VALID_LOCAL_USERNAME.matcher(username).matches();
    }
}
