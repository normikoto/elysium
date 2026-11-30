package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Map;

/**
 * Mastodon's V2 Instance entity, with what this server has. Clients read {@code api_versions} from it to decide which
 * newer parts of the API to use.
 */
@Schema(name = "InstanceV2", description = """
        Mastodon's Instance entity. There's no thumbnail or contact account, and `usage.users.active_month` \
        counts every local account when the admin doesn't publish how many are active.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record InstanceV2Response(
        String domain,
        String title,
        String version,
        String sourceUrl,
        @Schema(description = "A plain-text excerpt of the description, or an empty string if it is unset.")
        String description,
        Usage usage,
        @Nullable Object thumbnail,
        List<Object> icon,
        List<String> languages,
        Configuration configuration,
        Registrations registrations,
        Map<String, Integer> apiVersions,
        Contact contact,
        List<RuleResponse> rules
) {

    record Usage(Users users) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Users(long activeMonth) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Configuration(
            Map<String, String> urls,
            InstanceResponse.Accounts accounts,
            InstanceResponse.Statuses statuses,
            InstanceResponse.MediaAttachments mediaAttachments,
            InstanceResponse.Polls polls,
            Map<String, Boolean> translation,
            Vapid vapid) {
    }

    /**
     * @param publicKey the server's key, which clients give the push service when they subscribe
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Vapid(String publicKey) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Registrations(boolean enabled, boolean approvalRequired,
                         @Nullable String message) {
    }

    record Contact(String email, @Nullable Object account) {
    }
}
