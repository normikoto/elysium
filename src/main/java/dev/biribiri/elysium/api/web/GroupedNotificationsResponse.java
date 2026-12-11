package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's GroupedNotificationsResults entity.
 *
 * @param partialAccounts null unless the client asks for partial accounts. Then only each group's first account is whole,
 *                        and the rest are here
 */
@Schema(name = "GroupedNotificationsResults")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record GroupedNotificationsResponse(
        List<AccountResponse> accounts,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Nullable List<PartialAccount> partialAccounts,
        List<StatusResponse> statuses,
        List<NotificationGroupResponse> notificationGroups) {

    @Schema(name = "PartialAccountWithAvatar")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PartialAccount(String id, String acct, boolean locked, boolean bot, String url, String avatar,
                          String avatarStatic,
                          String avatarDescription) {
        static PartialAccount from(AccountResponse account) {
            return new PartialAccount(account.id(), account.acct(), account.locked(), account.bot(), account.url(),
                    account.avatar(), account.avatarStatic(), account.avatarDescription());
        }
    }
}
