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
 * @param roles           the admin role, if the account is an admin that shows it, and otherwise empty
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
        @Schema(description = "The full user@domain address, including the account domain for local users.")
        String fqn,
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
        @Schema(description = """
                The roles shown on the profile, as Mastodon's highlighted roles are. Only an admin has one, `Admin`, \
                and only once its user has chosen to show it, with `show_role` or at `/settings`. Empty for an \
                account on another server, since servers don't send roles.""")
        List<Role> roles,
        Pleroma pleroma
) {


    private static final String PLACEHOLDER_IMAGE_PATH = "/images/missing.png";

    /**
     * Mastodon's AccountRole entity, for a role shown on a profile.
     */
    @Schema(name = "AccountRole", description = "A role shown on the account's profile.")
    record Role(
            @Schema(description = "`admin` or `moderator`, since regular users have no badge.",
                    allowableValues = {"admin", "moderator"})
            String id,
            @Schema(allowableValues = {"Admin", "Moderator"})
            String name,
            @Schema(description = "Always empty, since roles have no color.")
            String color) {

        static final Role ADMIN = new Role("admin", "Admin", "");
        static final Role MODERATOR = new Role("moderator", "Moderator", "");

        /**
         * @return null for a role without a badge
         */
        static @Nullable Role of(dev.biribiri.elysium.auth.@Nullable Role role) {
            if (role == null) {
                return null;
            }
            return switch (role) {
                case ADMIN -> ADMIN;
                case MODERATOR -> MODERATOR;
                case USER -> null;
            };
        }
    }

    /**
     * Pleroma's extensions.
     *
     * @param backgroundImage null if there isn't one
     * @param settingsStore   null unless it's being shown to the account itself
     * @param isAdmin          null unless the account shows its role, or it's being shown to the account itself
     * @param isModerator      null whenever {@code isAdmin} is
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
            @Schema(description = "The viewer's relationship when requested with `with_relationships`.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable RelationshipResponse relationship,
            @Schema(description = "Whether this server hides the following list. False for remote accounts.")
            boolean hideFollows,
            @Schema(description = "The same as `hide_follows`.")
            boolean hideFollowers,
            @Schema(description = "Always false, since the counts are always shown.")
            boolean hideFollowsCount,
            @Schema(description = "Always false, as `hide_follows_count` is.")
            boolean hideFollowersCount,
            @Schema(description = "Always true, since only the user can see what they've favourited.")
            boolean hideFavorites,
            @Schema(description = """
                    Always true, since the user follows the account that someone they follow moves to. Only for the \
                    user's own account.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean allowFollowingMove,
            @Schema(description = "Always false, since there are no chats. Only for the user's own account.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean acceptsChatMessages,
            @Schema(description = "Always false, since accounts have no birthday. Only for the user's own account.")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean showBirthday,
            @Schema(description = """
                    Whether the account is an admin. Only true for an admin that shows its role, as `roles` does, and \
                    left out for accounts that don't show one, except the user's own.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean isAdmin,
            @Schema(description = """
                    Whether the account is a moderator, in the same way as `is_admin`. Left out whenever `is_admin` \
                    is.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean isModerator,
            @Schema(description = """
                    The settings changed with `PUT /api/pleroma/notification_settings`. Only for the user's own account, \
                    and left out otherwise.""")
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable NotificationSettings notificationSettings) {

        static final Pleroma NONE = new Pleroma(null, null, null, null, false, false, false, false, true,
                null, null, null, null, null, null);
    }

    /**
     * Pleroma's notification settings.
     */
    @Schema(name = "AccountPleromaNotificationSettings", description = "Pleroma's notification settings.")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record NotificationSettings(
            @Schema(description = """
                    Whether notifications from accounts the user doesn't follow are kept out, which is true while the \
                    notification policy's `for_not_following` is `filter` or `drop`.""")
            boolean blockFromStrangers,
            @Schema(description = "Whether push notifications leave out who sent them and what they say.")
            boolean hideNotificationContents) {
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
     * @param shownRole the role the account shows, or null if it shows none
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
            dev.biribiri.elysium.auth.@Nullable Role shownRole,
            @Nullable RelationshipResponse relationship,
            InstanceProperties instance) {
        var hidden = Boolean.TRUE.equals(hideCollections);
        var badge = Role.of(shownRole);
        var placeholder = instance.resolve(PLACEHOLDER_IMAGE_PATH).toString();
        var remote = profile.remote();
        return new AccountResponse(
                actor.id().toString(),
                actor.username(),
                acct,
                actor.address(),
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
                badge == null ? List.of() : List.of(badge),
                new Pleroma(profile.background() == null ? null : profile.background().url(instance, false).toString(),
                        profile.background() == null ? null : profile.background().description(), null,
                        relationship, hidden, hidden, false, false, true, null, null, null,
                        badge == null ? null : shownRole == dev.biribiri.elysium.auth.Role.ADMIN,
                        badge == null ? null : shownRole == dev.biribiri.elysium.auth.Role.MODERATOR, null));
    }

    /**
     * The account that a sign-up waiting for approval would become, for admins, as Mastodon shows one that hasn't been
     * approved. It has no actor yet, so it has the URLs that it will have, and nothing in its profile.
     */
    static AccountResponse forSignUp(PendingAccount signUp, InstanceProperties instance) {
        var placeholder = instance.resolve(PLACEHOLDER_IMAGE_PATH).toString();
        var uri = instance.resolve("/users/" + signUp.username()).toString();
        return new AccountResponse(signUp.id().toString(), signUp.username(), signUp.username(),
                signUp.username() + "@" + instance.accountDomain(), "", false, false, false,
                false, false, false, signUp.createdAt().toString(), "", uri, uri, placeholder, placeholder, "", placeholder,
                placeholder, "", 0, 0, 0, null, List.of(), List.of(), false, null, null, List.of(), Pleroma.NONE);
    }

    AccountResponse withMoved(AccountResponse moved) {
        return new AccountResponse(id, username, acct, fqn, displayName, locked, bot, group, discoverable, indexable, isCat,
                createdAt, note, url, uri, avatar, avatarStatic, avatarDescription, header, headerStatic, headerDescription,
                followersCount, followingCount, statusesCount,
                lastStatusAt, emojis, fields, hideCollections, moved, limited, roles, pleroma);
    }

    /**
     * Only for a response to the account itself, since its settings are private.
     *
     * @param settings what apps keep with the account, or null to leave them out
     * @param role     the account's role, which its user sees whether or not they show it
     */
    AccountResponse asOwn(@Nullable Map<String, Object> settings, dev.biribiri.elysium.auth.Role role,
                          NotificationSettings notificationSettings) {
        return new AccountResponse(id, username, acct, fqn, displayName, locked, bot, group, discoverable, indexable, isCat,
                createdAt, note, url, uri, avatar, avatarStatic, avatarDescription, header, headerStatic, headerDescription,
                followersCount, followingCount, statusesCount,
                lastStatusAt, emojis, fields, hideCollections, moved, limited, roles,
                new Pleroma(pleroma.backgroundImage(), pleroma.backgroundImageDescription(), settings, null,
                        pleroma.hideFollows(), pleroma.hideFollowers(), false, false, true, true, false, false,
                        role == dev.biribiri.elysium.auth.Role.ADMIN, role == dev.biribiri.elysium.auth.Role.MODERATOR,
                        notificationSettings));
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
