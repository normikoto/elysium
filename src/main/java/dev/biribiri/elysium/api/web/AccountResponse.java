package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProfileField;
import dev.biribiri.elysium.actor.ProfileImage;
import dev.biribiri.elysium.auth.PendingAccount;
import dev.biribiri.elysium.content.AccountStats;
import dev.biribiri.elysium.graph.FollowCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Mastodon's Account entity. Clients need real image URLs, so a missing image is a bundled placeholder. Build these with
 * {@link AccountResponses}.
 *
 * @param followersCount for a remote account, only its followers on this server
 * @param followingCount for a remote account, only the accounts on this server it follows
 * @param hideCollections whether a local account hides its followers and following, or null for a remote account, whose
 *                        server decides
 * @param moved           the account this one moved to, without its own {@code moved}, or null
 */
@Schema(name = "Account", description = """
        Mastodon's Account entity. Remote profiles reflect the last fetched actor document. When an account has no \
        name, `display_name` uses its username.

        The `/media_proxy/` URLs download remote avatars, headers, and backgrounds on demand. If Elysium cannot cache \
        them or their media is rejected, the URLs point to the original files.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AccountResponse(
        String id,
        String username,
        @Schema(description = "The username for a local account, or the remote account's verified WebFinger address "
                + "when available. Otherwise, the remote account's username and actor host.")
        String acct,
        String displayName,
        @Schema(description = "Whether the account approves its followers by hand.")
        boolean locked,
        @Schema(description = """
                Whether the account is automated. A local account sets it itself, and an account on another server is \
                one when its actor is a `Service` or `Application`.""")
        boolean bot,
        boolean group,
        @Schema(description = """
                Whether the account is listed in the directory. For an account on another server, it's what its \
                server last said.""")
        boolean discoverable,
        @Schema(description = """
                Whether the account lets anyone's search find its public statuses. For an account on another server, \
                it's what its server last said.""")
        boolean indexable,
        @Schema(description = """
                Whether the account is a cat, as Misskey's `isCat` says. Mastodon has no such field, so this is \
                Elysium's own, and only clients that know it read it.""")
        boolean isCat,
        String createdAt,
        String note,
        String url,
        String uri,
        String avatar,
        String avatarStatic,
        @Schema(description = "What the avatar shows, as plain text, or empty if it has no description.")
        String avatarDescription,
        String header,
        String headerStatic,
        @Schema(description = "What the header shows, as plain text, or empty if it has no description.")
        String headerDescription,
        @Schema(description = "For an account on another server, only its followers on this server.")
        long followersCount,
        @Schema(description = "For an account on another server, only the accounts on this server that it follows.")
        long followingCount,
        long statusesCount,
        @Nullable String lastStatusAt,
        List<CustomEmojiResponse> emojis,
        List<Field> fields,
        @Schema(description = """
                Whether the account hides who's in its followers and following, or null for an account on another \
                server.""")
        @Nullable Boolean hideCollections,
        @Schema(description = """
                The account this one has moved to, which is omitted if it hasn't moved, or that account is \
                suspended, deleted, or on a blocked server. That account's own `moved` is always left out. A local \
                account that's moved keeps working.""")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable AccountResponse moved,
        @Schema(description = """
                True when an admin has limited the account or its server, and left out otherwise, as on Mastodon. \
                Clients hide a limited account's profile until the user asks to see it.""")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean limited,
        Pleroma pleroma
) {

    private static final String PLACEHOLDER_IMAGE_PATH = "/images/missing.png";

    /**
     * Pleroma's extensions.
     *
     * @param backgroundImage null if there isn't one
     * @param settingsStore   null unless it's being shown to the account itself
     * @param hideFollows     the same as {@code hide_collections}, since Elysium hides both lists or neither
     * @param hideFollowsCount null unless it's being shown to the account itself, as are the settings after it. They say
     *                         what Elysium always does, so that Pleroma's clients show them and send them back as they
     *                         are
     */
    @Schema(name = "AccountPleroma", description = "Pleroma's extensions.")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Pleroma(
            @Schema(description = """
                    The profile's background, or null if it has none. An account on another server has one when its \
                    actor document has Sharkey's `backgroundUrl`, as Sharkey and Akkoma send.""")
            @Nullable String backgroundImage,
            @Schema(description = """
                    What the background shows, as plain text, or null if it has none or no description. It's set with \
                    `pleroma_background_image_description`.""")
            @Nullable String backgroundImageDescription,
            @Schema(description = """
                    The settings that apps keep with the account, by app. Only for the user's own account, from \
                    `verify_credentials` with `read:accounts` and from changing the profile, and left out otherwise.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Map<String, Object> settingsStore,
            @Schema(description = """
                    The same as `hide_collections`, since an account hides both its followers and its following, or \
                    neither. Left out for an account on another server.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean hideFollows,
            @Schema(description = "The same as `hide_follows`.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean hideFollowers,
            @Schema(description = """
                    Always false, since the counts are always shown. Only for the user's own account.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean hideFollowsCount,
            @Schema(description = "Always false, as `hide_follows_count` is. Only for the user's own account.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean hideFollowersCount,
            @Schema(description = """
                    Always true, since only the user can see what they've favourited. Only for the user's own \
                    account.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean hideFavorites,
            @Schema(description = """
                    Always true, since the user follows the account that someone they follow moves to. Only for the \
                    user's own account.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean allowFollowingMove,
            @Schema(description = "Always false, since there are no chats. Only for the user's own account.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean acceptsChatMessages,
            @Schema(description = "Always false, since accounts have no birthday. Only for the user's own account.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean showBirthday) {

        static final Pleroma NONE = new Pleroma(null, null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * Mastodon's Field entity.
     *
     * @param value      HTML, with any link marked {@code rel="me"} for a local account
     * @param verifiedAt when the page the value links to was found to link back to the profile, or null
     */
    @Schema(name = "Field")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Field(
            String name,
            String value,
            @Schema(description = "When the linked page was found to link back to the account with `rel=\"me\"`. "
                    + "Remote fields are checked after the actor document is stored and can be null until then.")
            @Nullable String verifiedAt) {

        static Field of(ProfileField field, String value) {
            return new Field(
                    field.name(), value, field.verifiedAt() == null ? null : ApiTimestamps.format(field.verifiedAt()));
        }
    }

    /**
     * @param local   whether the account is on this server
     * @param acct    the username for a local account, and the address for a remote one
     * @param emojis  the custom emoji the profile names
     * @param limited whether an admin has limited the account or its server
     */
    static AccountResponse from(
            Actor actor,
            boolean local,
            String acct,
            Profile profile,
            AccountStats stats,
            FollowCounts follows,
            @Nullable Boolean hideCollections,
            List<CustomEmojiResponse> emojis,
            boolean limited,
            InstanceProperties instance) {
        var placeholder = instance.resolve(PLACEHOLDER_IMAGE_PATH).toString();
        var remote = profile.remote();
        return new AccountResponse(
                actor.id().toString(),
                actor.username(),
                acct,
                // Mastodon sends a local account's empty display name as it is, and clients show the username instead.
                // An account on another server without one has always been shown with its username here.
                !local && profile.displayName().isEmpty() ? actor.username() : profile.displayName(),
                profile.manuallyApprovesFollowers(),
                profile.bot(),
                remote != null && remote.group(),
                profile.discoverable(),
                profile.indexable(),
                profile.cat(),
                createdAt(actor, remote),
                profile.noteHtml(instance.baseUrl()),
                remote != null && remote.url() != null ? remote.url().toString() : actor.uri().toString(),
                actor.uri().toString(),
                url(profile.avatar(), false, placeholder, instance),
                url(profile.avatar(), true, placeholder, instance),
                description(profile.avatar()),
                url(profile.header(), false, placeholder, instance),
                url(profile.header(), true, placeholder, instance),
                description(profile.header()),
                follows.followers(),
                follows.following(),
                stats.statusesCount(),
                stats.lastStatusAt() == null
                        ? null
                        : LocalDate.ofInstant(stats.lastStatusAt(), ZoneOffset.UTC).toString(),
                emojis,
                profile.fields().stream().map(field -> Field.of(field, field.valueHtml())).toList(),
                hideCollections,
                null,
                limited ? Boolean.TRUE : null,
                new Pleroma(profile.background() == null ? null : profile.background().url(instance, false).toString(),
                        profile.background() == null ? null : profile.background().description(), null,
                        hideCollections, hideCollections, null, null, null, null, null, null));
    }

    /**
     * The account that a sign-up waiting for approval would become, for admins, as Mastodon shows one that hasn't been
     * approved. It has no actor yet, so it has the URLs that it will have, and nothing in its profile.
     */
    static AccountResponse forSignUp(PendingAccount signUp, InstanceProperties instance) {
        var placeholder = instance.resolve(PLACEHOLDER_IMAGE_PATH).toString();
        var uri = instance.resolve("/users/" + signUp.username()).toString();
        return new AccountResponse(signUp.id().toString(), signUp.username(), signUp.username(), "", false, false, false,
                false, false, false, signUp.createdAt().toString(), "", uri, uri, placeholder, placeholder, "", placeholder,
                placeholder, "", 0, 0, 0, null, List.of(), List.of(), false, null, null, Pleroma.NONE);
    }

    AccountResponse withMoved(AccountResponse moved) {
        return new AccountResponse(id, username, acct, displayName, locked, bot, group, discoverable, indexable, isCat,
                createdAt, note, url, uri, avatar, avatarStatic, avatarDescription, header, headerStatic, headerDescription,
                followersCount, followingCount, statusesCount,
                lastStatusAt, emojis, fields, hideCollections, moved, limited, pleroma);
    }

    /**
     * Only for a response to the account itself, since its settings are private.
     *
     * @param settings what apps keep with the account, or null to leave them out
     */
    AccountResponse asOwn(@Nullable Map<String, Object> settings) {
        return new AccountResponse(id, username, acct, displayName, locked, bot, group, discoverable, indexable, isCat,
                createdAt, note, url, uri, avatar, avatarStatic, avatarDescription, header, headerStatic, headerDescription,
                followersCount, followingCount, statusesCount,
                lastStatusAt, emojis, fields, hideCollections, moved, limited,
                new Pleroma(pleroma.backgroundImage(), pleroma.backgroundImageDescription(), settings,
                        pleroma.hideFollows(), pleroma.hideFollowers(), false, false, true, true, false, false));
    }

    /**
     * Mastodon sends an empty string rather than null.
     */
    private static String description(@Nullable ProfileImage image) {
        return image == null || image.description() == null ? "" : image.description();
    }

    private static String url(@Nullable ProfileImage image, boolean still, String placeholder, InstanceProperties instance) {
        if (image == null) {
            return placeholder;
        }
        return image.url(instance, still).toString();
    }

    /**
     * Mastodon shows when an account on another server says it was created, at midnight, as it does for its own.
     */
    private static String createdAt(Actor actor, Profile.@Nullable Remote remote) {
        if (remote == null || remote.published() == null) {
            return actor.createdAt().toString();
        }
        return LocalDate.ofInstant(remote.published(), ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC).toString();
    }
}
