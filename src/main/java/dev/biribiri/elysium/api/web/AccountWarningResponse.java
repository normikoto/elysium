package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.AccountWarning;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.UUID;

/**
 * Mastodon's AccountWarning entity.
 */
@Schema(name = "AccountWarning")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AccountWarningResponse(
        String id,
        @Schema(allowableValues = {"none", "disable", "delete_statuses", "sensitive", "silence", "suspend"})
        String action,
        @Schema(description = "What staff wrote, as plain text, or empty.")
        String text,
        @Schema(description = """
                The status that was removed, or those in the report that the warning came of. Null if it isn't about \
                any. They can be deleted.""")
        @Nullable List<String> statusIds,
        AccountResponse targetAccount,
        @Schema(description = "Null unless the account appealed, which is done on the server's website.")
        @Nullable Appeal appeal,
        String createdAt) {

    static AccountWarningResponse from(AccountWarning warning, AccountResponse target) {
        var statusIds = warning.statusIds();
        var appeal = warning.appeal();
        return new AccountWarningResponse(warning.id().toString(), warning.action().value(), warning.text(),
                statusIds == null ? null : statusIds.stream().map(UUID::toString).toList(), target,
                appeal == null ? null : new Appeal(appeal.text(), appeal.state()),
                ApiTimestamps.format(warning.createdAt()));
    }

    /**
     * Mastodon's Appeal entity.
     */
    @Schema(name = "Appeal")
    record Appeal(String text, @Schema(allowableValues = {"pending", "approved", "rejected"}) String state) {
    }
}
