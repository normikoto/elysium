package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.ActiveAccounts;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Mastodon's Admin::Cohort entity: the accounts created in one day or month, and how many were still used later.
 */
@Schema(name = "AdminCohort", description = "Mastodon's Admin::Cohort entity.")
record AdminCohortResponse(
        @Schema(description = "When the day or month the accounts were created in starts.", example = "2026-01-01T00:00:00Z")
        String period,
        @Schema(allowableValues = {"day", "month"})
        String frequency,
        @Schema(description = "That period, and each one after it.")
        List<Data> data) {

    static AdminCohortResponse from(ActiveAccounts.Cohort cohort, String frequency) {
        return new AdminCohortResponse(ApiTimestamps.format(cohort.period()), frequency, cohort.retained().stream()
                .map(retained -> new Data(ApiTimestamps.format(retained.period()), retained.rate(),
                        Long.toString(retained.accounts())))
                .toList());
    }

    @Schema(name = "AdminCohortData")
    record Data(
            @Schema(example = "2026-01-01T00:00:00Z")
            String date,
            @Schema(description = "The part of the cohort's accounts used in this period or later, from 0 to 1.")
            double rate,
            @Schema(description = "How many accounts that is.")
            String value) {
    }
}
