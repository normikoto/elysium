package dev.biribiri.elysium.actor;

import org.jspecify.annotations.Nullable;

import java.net.URI;

/**
 * What's stored about an actor on another server.
 *
 * @param domain         the host of {@code uri}, plus its port if it isn't the default
 * @param outboxUri      the actor's outbox, or null if it doesn't have one
 * @param sharedInboxUri the actor's shared inbox, or null if it doesn't have one
 * @param publicKeyPem   the actor's public key, or null if its document doesn't include one
 * @param followersUri   the actor's followers collection, or null if it doesn't have one
 * @param featuredUri    the collection of the actor's pinned statuses, or null if it doesn't have one
 * @param featuredTagsUri the collection of the hashtags the actor features, or null if it doesn't have one
 * @param profile        what the actor shows about itself
 * @param webfinger      the actor's verified WebFinger address, or null if none was verified
 */
public record RemoteActorProfile(
        URI uri,
        String username,
        String domain,
        URI inboxUri,
        @Nullable URI outboxUri,
        @Nullable URI sharedInboxUri,
        @Nullable String publicKeyPem,
        @Nullable URI followersUri,
        @Nullable URI featuredUri,
        @Nullable URI featuredTagsUri,
        RemoteProfile profile,
        @Nullable String webfinger
) {

    public RemoteActorProfile(
            URI uri, String username, String domain, URI inboxUri, @Nullable URI outboxUri, @Nullable URI sharedInboxUri,
            @Nullable String publicKeyPem, @Nullable URI followersUri, @Nullable URI featuredUri,
            @Nullable URI featuredTagsUri, RemoteProfile profile) {
        this(uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, followersUri, featuredUri,
                featuredTagsUri, profile, null);
    }

    /**
     * An actor with no featured tags collection.
     */
    public RemoteActorProfile(
            URI uri, String username, String domain, URI inboxUri, @Nullable URI outboxUri, @Nullable URI sharedInboxUri,
            @Nullable String publicKeyPem, @Nullable URI followersUri, @Nullable URI featuredUri, RemoteProfile profile) {
        this(uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, followersUri, featuredUri, null,
                profile);
    }

    /**
     * An actor with an empty profile.
     */
    public RemoteActorProfile(
            URI uri, String username, String domain, URI inboxUri, @Nullable URI outboxUri, @Nullable URI sharedInboxUri,
            @Nullable String publicKeyPem, @Nullable URI followersUri, @Nullable URI featuredUri) {
        this(uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, followersUri, featuredUri,
                RemoteProfile.EMPTY);
    }

    /**
     * An actor with no followers collection.
     */
    public RemoteActorProfile(
            URI uri, String username, String domain, URI inboxUri, @Nullable URI outboxUri, @Nullable URI sharedInboxUri,
            @Nullable String publicKeyPem) {
        this(uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, null, null);
    }

    /**
     * An actor with no featured collection.
     */
    public RemoteActorProfile(
            URI uri, String username, String domain, URI inboxUri, @Nullable URI outboxUri, @Nullable URI sharedInboxUri,
            @Nullable String publicKeyPem, @Nullable URI followersUri) {
        this(uri, username, domain, inboxUri, outboxUri, sharedInboxUri, publicKeyPem, followersUri, null);
    }
}
