package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Admin::Report entity.
 */
@Schema(name = "AdminReport", description = """
        Mastodon's Admin::Report entity. `rules` is always empty, since reports can't cite rules yet, and `statuses` \
        leaves out statuses that have been deleted since. For a report from another server, `account` is whoever sent \
        it, usually that server's instance actor.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AdminReportResponse(
        String id,
        boolean actionTaken,
        @Nullable String actionTakenAt,
        @Schema(allowableValues = {"spam", "legal", "other"}) String category,
        String comment,
        boolean forwarded,
        String createdAt,
        String updatedAt,
        AdminAccountResponse account,
        AdminAccountResponse targetAccount,
        @Schema(description = "Null if no admin is handling it.")
        @Nullable AdminAccountResponse assignedAccount,
        @Schema(description = "Null while it's open, or once that admin's account is gone.")
        @Nullable AdminAccountResponse actionTakenByAccount,
        List<StatusResponse> statuses,
        List<Object> rules) {
}
