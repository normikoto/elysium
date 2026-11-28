package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.notification.NotificationGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.util.List;

@Schema(name = "NotificationGroup")
@JsonInclude(JsonInclude.Include.NON_NULL)
record NotificationGroupResponse(
        @JsonProperty("group_key") String groupKey,
        @JsonProperty("notifications_count") long notificationsCount,
        String type,
        @JsonProperty("most_recent_notification_id") String mostRecentNotificationId,
        @JsonProperty("page_min_id") @Nullable String pageMinId,
        @JsonProperty("page_max_id") @Nullable String pageMaxId,
        @JsonProperty("latest_page_notification_at") @Nullable String latestPageNotificationAt,
        @JsonProperty("sample_account_ids") List<String> sampleAccountIds,
        @JsonProperty("status_id") @Nullable String statusId,
        @Nullable ReportResponse report) {
    static NotificationGroupResponse from(NotificationGroup group, List<String> accounts, @Nullable ReportResponse report) {
        return new NotificationGroupResponse(group.groupKey(), group.notificationsCount(), group.type(),
                group.mostRecentNotificationId().toString(), group.pageMinId() == null ? null : group.pageMinId().toString(),
                group.pageMaxId() == null ? null : group.pageMaxId().toString(),
                group.latestPageNotificationAt() == null ? null : ApiTimestamps.format(group.latestPageNotificationAt()),
                accounts, group.statusId() == null ? null : group.statusId().toString(), report);
    }
}
