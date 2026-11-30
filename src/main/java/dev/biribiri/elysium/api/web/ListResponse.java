package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.graph.AccountList;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's List entity.
 */
@Schema(name = "List")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ListResponse(
        String id,
        String title,
        @Schema(allowableValues = {"followed", "list", "none"}) String repliesPolicy,
        @Schema(description = "Whether its members' statuses are excluded of the home timeline.") boolean exclusive) {

    static ListResponse from(AccountList list) {
        return new ListResponse(list.id().toString(), list.title(), list.repliesPolicy().value(), list.exclusive());
    }
}
