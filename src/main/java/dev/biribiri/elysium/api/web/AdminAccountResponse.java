package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * The parts of Mastodon's Admin::Account entity that exist here. There are no stored IP addresses to report. Sign-ups waiting for approval aren't accounts yet, so they aren't
 * listed.
 *
 * @param domain null for a local account
 * @param email  null for an account that didn't give one
 * @param role   null for a remote account
 */
@Schema(name = "AdminAccount", description = """
        The parts of Mastodon's Admin::Account entity that exist here. There are no IP addresses to report. Sign-ups \
        waiting for approval aren't listed.""")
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
        boolean suspended,
        @Schema(description = "Whether an admin has limited the account or its server, as Mastodon's `silenced` says.")
        boolean silenced,
        AccountResponse account
) {

    @Schema(name = "AdminAccountRole", description = "Only has a `name`.")
    record Role(@Schema(allowableValues = {"Admin", "User"}) String name) {
    }
}
