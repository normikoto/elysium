package dev.biribiri.elysium.federation.vocab;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProfileImage;
import dev.biribiri.elysium.actor.ProofPublicKeys;

import dev.biribiri.elysium.content.CustomEmoji;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * An ActivityPub actor document.
 *
 * @param context    null when this is part of an activity, which has the {@code @context} for both
 * @param type       {@code Service} for a bot, which is what Mastodon sends and reads as one, and {@code Person} otherwise
 * @param name       the display name, left out if there isn't one
 * @param summary    the bio as HTML, left out if there isn't one
 * @param backgroundUrl the profile's background, as Sharkey and Akkoma send it: an {@code Image}, despite its name. It's
 *                   left out if there isn't one
 * @param attachment the profile's fields, as Mastodon sends them
 * @param tag        the hashtags in the bio, and the custom emoji in the profile, as Mastodon sends them, left out if there
 *                   are none
 * @param assertionMethod the Ed25519 key, and the ML-DSA-44 key if it's published, that check the actor's integrity
 *                   proofs, as FEP-521a has them, or left out if the actor has none
 * @param featured   the collection of pinned statuses, left out while the actor is suspended, since it can't be read then
 * @param featuredTags the collection of featured hashtags, at the path Mastodon uses, left out while the actor is
 *                   suspended, as {@code featured} is
 * @param manuallyApprovesFollowers whether requests to follow the actor wait for it to approve them, left out of a
 *                   {@linkplain #minimal minimal} document, since a false one would say the actor isn't locked
 * @param indexable  whether any server's search may find the actor's public statuses, left out of a minimal or suspended
 *                   actor's document, whose context doesn't define it
 * @param discoverable whether the actor is listed in directories, as Mastodon's {@code discoverable} says, left out of a
 *                   minimal or suspended actor's document, as {@code indexable} is
 * @param isCat      Misskey's flag for an account that's a cat, always sent as Misskey sends it, but left out of a minimal or
 *                   suspended actor's document, as {@code indexable} is
 * @param updated    when the profile last changed, which tells a server that gets two {@code Update}s which is newer
 * @param alsoKnownAs the accounts that can move to this one, left out if there are none
 * @param movedTo    the account this one has moved to, left out if it hasn't. The account keeps working here, but other
 *                   servers treat it as moved, which is why FEP-7628's {@code copiedTo} isn't sent instead: they don't
 *                   read it.
 * @param suspended  true if the actor is suspended. Otherwise this is left out, as other servers treat a missing one as false.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Person(
        @JsonProperty("@context") @Nullable List<?> context,
        URI id,
        String type,
        String preferredUsername,
        String webfinger,
        @Nullable String name,
        @Nullable String summary,
        @Nullable URI url,
        URI inbox,
        URI outbox,
        URI followers,
        URI following,
        @Nullable URI featured,
        @Nullable URI featuredTags,
        Endpoints endpoints,
        PublicKey publicKey,
        @Nullable List<Multikey> assertionMethod,
        @Nullable Image icon,
        @Nullable Image image,
        @Nullable Image backgroundUrl,
        @Nullable List<PropertyValue> attachment,
        @Nullable List<Tag> tag,
        @Nullable Boolean manuallyApprovesFollowers,
        @Nullable Boolean indexable,
        @Nullable Boolean discoverable,
        @Nullable Boolean isCat,
        @Nullable String published,
        @Nullable String updated,
        @Nullable List<URI> alsoKnownAs,
        @Nullable URI movedTo,
        @Nullable Boolean suspended
) {

    /**
     * A profile image. They're always WebP, since every upload is re-encoded.
     *
     * @param name what it shows, as plain text, left out if it has no description
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Image(String type, String mediaType, URI url, @Nullable String name) {

        public Image(String type, String mediaType, URI url) {
            this(type, mediaType, url, null);
        }

        static @Nullable Image of(@Nullable ProfileImage image, InstanceProperties instance) {
            return image == null
                    ? null
                    : new Image("Image", "image/webp", image.url(instance, false), image.description());
        }
    }

    /**
     * @param value HTML
     */
    public record PropertyValue(String type, String name, String value) {
    }

    /**
     * @return the followers collection of a local actor
     */
    public static URI followersOf(Actor actor) {
        return URI.create(actor.uri() + "/followers");
    }

    /**
     * @return the following collection of a local actor
     */
    public static URI followingOf(Actor actor) {
        return URI.create(actor.uri() + "/following");
    }

    /**
     * @return the collection of a local actor's pinned statuses, at the path Mastodon uses
     */
    public static URI featuredOf(Actor actor) {
        return URI.create(actor.uri() + "/collections/featured");
    }

    /**
     * @return the collection of a local actor's featured hashtags, at the path Mastodon uses
     */
    private static String localKey(Actor actor) {
        return Objects.requireNonNull(actor.publicKeyPem(), "A local actor has a key");
    }

    public static URI featuredTagsOf(Actor actor) {
        return URI.create(actor.uri() + "/collections/tags");
    }

    /**
     * @param emojis       this server's custom emoji that the profile names
     * @param proofKeys    the actor's integrity proof keys, or null if it has none
     * @param withMlDsaKey whether to publish the ML-DSA-44 key, which Fedify can't read an actor document with
     */
    public static Person from(
            Actor actor, Profile profile, Collection<CustomEmoji> emojis, @Nullable ProofPublicKeys proofKeys,
            boolean withMlDsaKey, InstanceProperties instance) {
        var tags = new ArrayList<Tag>(Hashtag.of(profile.hashtags(), instance));
        tags.addAll(Emoji.of(emojis, instance));
        return new Person(
                ActivityStreams.PERSON_CONTEXT,
                actor.uri(),
                type(profile.bot()),
                actor.username(),
                actor.address(),
                profile.displayName().isEmpty() ? null : profile.displayName(),
                profile.note().isEmpty() ? null : profile.noteHtml(instance.baseUrl()),
                // Browsers get the profile page from the same URL as the actor document.
                actor.uri(),
                actor.inboxUri(),
                Objects.requireNonNull(actor.outboxUri(), "A local actor has an outbox"),
                followersOf(actor),
                followingOf(actor),
                featuredOf(actor),
                featuredTagsOf(actor),
                new Endpoints(instance.sharedInboxUri()),
                new PublicKey(actor.publicKeyId(), actor.uri(), localKey(actor)),
                assertionMethod(actor, proofKeys, withMlDsaKey),
                Image.of(profile.avatar(), instance),
                Image.of(profile.header(), instance),
                Image.of(profile.background(), instance),
                profile.fields().isEmpty()
                        ? null
                        : profile.fields().stream()
                        .map(field -> new PropertyValue("PropertyValue", field.name(), field.valueHtml()))
                        .toList(),
                tags.isEmpty() ? null : List.copyOf(tags),
                profile.manuallyApprovesFollowers(),
                profile.indexable(),
                profile.discoverable(),
                profile.cat(),
                ActivityStreams.time(actor.createdAt()),
                ActivityStreams.timeOrNull(profile.updatedAt()),
                profile.alsoKnownAs().isEmpty() ? null : profile.alsoKnownAs(),
                profile.movedTo(),
                null);
    }

    /**
     * What's served for a suspended actor. It keeps its key, so that other servers can check its signature on the activity
     * saying this, and so that the actor is still there to come back. Its profile isn't shown, as Mastodon does.
     */
    public static Person suspended(
            Actor actor, @Nullable ProofPublicKeys proofKeys, boolean withMlDsaKey, InstanceProperties instance) {
        return from(actor, Profile.EMPTY, List.of(), proofKeys, withMlDsaKey, instance)
                .with(ActivityStreams.SUSPENDED_ACTOR_CONTEXT, null, null, null, null, null, true);
    }

    /**
     * What's served to an unsigned request when signed fetches are required. It keeps the key, because some servers fetch
     * a key without signing, and this server's deliveries are only accepted once the key can be read. That goes for the
     * integrity proof keys too, which a server needs to check an activity's integrity proof. Otherwise it's what Mastodon serves
     * then, with the collections' URIs, which say nothing that the actor's URI doesn't. It keeps the type too, since a
     * server that reads this first would otherwise take a bot for a person until it fetches the actor again.
     *
     * @param bot whether the actor's profile says it's automated, which isn't shown while it's suspended, as the rest of
     *            its profile isn't
     */
    public static Person minimal(
            Actor actor, boolean bot, @Nullable ProofPublicKeys proofKeys, boolean withMlDsaKey,
            InstanceProperties instance) {
        return new Person(
                actor.isSuspended() ? ActivityStreams.SUSPENDED_ACTOR_CONTEXT : ActivityStreams.ACTOR_CONTEXT,
                actor.uri(),
                type(bot && !actor.isSuspended()),
                actor.username(),
                actor.address(),
                null,
                null,
                null,
                actor.inboxUri(),
                Objects.requireNonNull(actor.outboxUri(), "A local actor has an outbox"),
                followersOf(actor),
                followingOf(actor),
                null,
                null,
                new Endpoints(instance.sharedInboxUri()),
                new PublicKey(actor.publicKeyId(), actor.uri(), localKey(actor)),
                assertionMethod(actor, proofKeys, withMlDsaKey),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                actor.isSuspended() ? true : null);
    }

    private static String type(boolean bot) {
        return bot ? "Service" : "Person";
    }

    private static @Nullable List<Multikey> assertionMethod(
            Actor actor, @Nullable ProofPublicKeys proofKeys, boolean withMlDsaKey) {
        if (proofKeys == null) {
            return null;
        }
        var ed25519 = Multikey.ed25519(actor.proofKeyId(), actor.uri(), proofKeys.ed25519Pem());
        return withMlDsaKey
                ? List.of(ed25519, Multikey.mlDsa44(actor.mlDsaProofKeyId(), actor.uri(), proofKeys.mlDsa44Pem()))
                : List.of(ed25519);
    }

    /**
     * This document as part of an activity, which has the {@code @context} for both.
     */
    Person withoutContext() {
        return with(null, featured, featuredTags, indexable, discoverable, isCat, suspended);
    }

    private Person with(
            @Nullable List<?> context, @Nullable URI featured, @Nullable URI featuredTags, @Nullable Boolean indexable,
            @Nullable Boolean discoverable, @Nullable Boolean isCat, @Nullable Boolean suspended) {
        return new Person(
                context, id, type, preferredUsername, webfinger, name, summary, url, inbox, outbox, followers, following, featured,
                featuredTags, endpoints,
                publicKey, assertionMethod, icon, image, backgroundUrl, attachment, tag, manuallyApprovesFollowers, indexable,
                discoverable, isCat, published, updated, alsoKnownAs, movedTo, suspended);
    }
}
