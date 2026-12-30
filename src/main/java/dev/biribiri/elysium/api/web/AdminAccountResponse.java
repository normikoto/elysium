package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.Permission;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * The parts of Mastodon's Admin::Account entity that exist here. There are no stored IP addresses to report. A sign-up
 * waiting for approval is shown as the account it would become.
 *
 * @param domain        null for a local account
 * @param email         null for an account that didn't give one
 * @param role          null for a remote account
 * @param inviteRequest why a sign-up waiting for approval wants to join, and null for an account
 */
@Schema(name = "AdminAccount", description = """
        The parts of Mastodon's Admin::Account entity that exist here. There are no IP addresses to report. A sign-up \
        waiting for approval is shown as the account it would become, with `approved` false.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AdminAccountResponse(
        String id,
        String username,
        @Schema(description = """
                The host of the actor URL, or null for a local account. It can differ from the domain in `account.acct`, \
                which uses a verified WebFinger address. Domain blocks cover both.""")
        @Nullable String domain,
        @Schema(description = "Null for an account that signed up with an invite, was made with a command, or is on another "
                + "server, since only accounts that confirmed an address have one.")
        @Nullable String email,
        String createdAt,
        @Schema(description = "Null for an account on another server.")
        @Nullable Role role,
        @Schema(description = """
                Always true, since a sign-up is only shown once its address is confirmed, and accounts made otherwise \
                had none to confirm.""")
        boolean confirmed,
        @Schema(description = "False for a sign-up waiting for approval.")
        boolean approved,
        @Schema(description = "Whether an admin has disabled the account's logins.")
        boolean disabled,
        boolean suspended,
        @Schema(description = "Whether an admin has limited the account or its server, as Mastodon's `silenced` says.")
        boolean silenced,
        @Schema(description = """
                Whether an admin has had the media in the account's new statuses marked sensitive. The account's own \
                choice to do that isn't shown.""")
        boolean sensitized,
        @Schema(description = "Why a sign-up waiting for approval wants to join, or null.")
        @Nullable String inviteRequest,
        AccountResponse account
) {

    /**
     * Mastodon's Role entity.
     */
    @Schema(name = "AdminAccountRole", description = "The account's role. One without a role has `User`.")
    record Role(
            @Schema(description = "`admin`, `moderator`, `user`, or a custom role's UUID.")
            String id,
            String name,
            @Schema(description = "Such as `#1f6feb`, or empty for none.")
            String color,
            @Schema(description = """
                    Mastodon's permission flags, as a decimal number. Flags for what doesn't exist here are never set, \
                    and an admin always has `Administrator`.""")
            String permissions,
            @Schema(description = """
                    Whether accounts can show the role on their profile. Each one also has to choose to.""")
            boolean highlighted) {

        private static final int ADMINISTRATOR = 1;

        static Role of(dev.biribiri.elysium.auth.Role role) {
            var flags = role.isAdmin() ? ADMINISTRATOR : 0;
            for (var permission : role.permissions()) {
                flags |= flag(permission);
            }
            return new Role(role.id(), role.name(), role.color(), Integer.toString(flags), role.badge());
        }

        private static int flag(Permission permission) {
            return switch (permission) {
                case VIEW_DEVOPS -> 1 << 1;
                case VIEW_DASHBOARD -> 1 << 3;
                case MANAGE_REPORTS -> 1 << 4;
                case MANAGE_FEDERATION -> 1 << 5;
                case MANAGE_SETTINGS -> 1 << 6;
                case MANAGE_BLOCKS -> 1 << 7;
                case MANAGE_TAXONOMIES -> 1 << 8;
                case MANAGE_USERS -> 1 << 10;
                case MANAGE_INVITES -> 1 << 11;
                case MANAGE_RULES -> 1 << 12;
                case MANAGE_ANNOUNCEMENTS -> 1 << 13;
                case MANAGE_CUSTOM_EMOJIS -> 1 << 14;
                case MANAGE_ROLES -> 1 << 17;
                case DELETE_USER_DATA -> 1 << 19;
            };
        }
    }
}
