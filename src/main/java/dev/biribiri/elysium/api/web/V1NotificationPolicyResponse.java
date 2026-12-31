package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.notification.NotificationPolicy;
import dev.biribiri.elysium.notification.NotificationRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's V1_NotificationPolicy, where each kind of sender is filtered or not. One whose notifications are dropped
 * counts as filtered.
 */
@Schema(name = "V1_NotificationPolicy")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record V1NotificationPolicyResponse(
        boolean filterNotFollowing,
        boolean filterNotFollowers,
        boolean filterNewAccounts,
        boolean filterPrivateMentions,
        boolean filterBots,
        NotificationPolicyResponse.Summary summary) {

    static V1NotificationPolicyResponse from(NotificationPolicy policy, NotificationRequest.Summary summary) {
        return new V1NotificationPolicyResponse(policy.forNotFollowing().keepsOut(), policy.forNotFollowers().keepsOut(),
                policy.forNewAccounts().keepsOut(), policy.forPrivateMentions().keepsOut(), policy.forBots().keepsOut(),
                new NotificationPolicyResponse.Summary(summary.requests(), summary.notifications()));
    }
}
