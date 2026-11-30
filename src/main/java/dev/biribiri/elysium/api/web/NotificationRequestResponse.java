package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * @param notificationsCount a string, as Mastodon sends it
 * @param lastStatus         null once the newest status can't be seen
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record NotificationRequestResponse(
        String id,
        String createdAt,
        String updatedAt,
        AccountResponse account,
        String notificationsCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable StatusResponse lastStatus) {
}
