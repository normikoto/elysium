package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.Report;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.UUID;

/**
 * Mastodon's Report entity.
 */
@Schema(name = "Report", description = """
        Mastodon's Report entity. `rule_ids` is always null, since reports can't cite rules yet, and `status_ids` leaves \
        out statuses that have been deleted since.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ReportResponse(
        String id,
        boolean actionTaken,
        @Nullable String actionTakenAt,
        @Schema(allowableValues = {"spam", "legal", "other"}) String category,
        String comment,
        boolean forwarded,
        String createdAt,
        List<String> statusIds,
        @Nullable List<String> ruleIds,
        AccountResponse targetAccount) {

    static ReportResponse from(Report report, AccountResponse target) {
        return new ReportResponse(
                report.id().toString(),
                report.isResolved(),
                report.resolvedAt() == null ? null : ApiTimestamps.format(report.resolvedAt()),
                report.category().value(),
                report.comment(),
                report.forwarded(),
                ApiTimestamps.format(report.createdAt()),
                report.statusIds().stream().map(UUID::toString).toList(),
                null,
                target);
    }
}
