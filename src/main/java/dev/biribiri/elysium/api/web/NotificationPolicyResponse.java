package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.notification.NotificationPolicy;
import dev.biribiri.elysium.notification.NotificationRequest;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's v2 NotificationPolicy entity.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record NotificationPolicyResponse(
        String forNotFollowing,
        String forNotFollowers,
        String forNewAccounts,
        String forPrivateMentions,
        String forLimitedAccounts,
        String forBots,
        Summary summary) {

    static NotificationPolicyResponse from(NotificationPolicy policy, NotificationRequest.Summary summary) {
        return new NotificationPolicyResponse(policy.forNotFollowing().value(), policy.forNotFollowers().value(),
                policy.forNewAccounts().value(), policy.forPrivateMentions().value(), policy.forLimitedAccounts().value(),
                policy.forBots().value(), new Summary(summary.requests(), summary.notifications()));
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Summary(long pendingRequestsCount,
                   long pendingNotificationsCount) {
    }
}
