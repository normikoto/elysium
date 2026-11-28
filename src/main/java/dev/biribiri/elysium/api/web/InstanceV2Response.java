package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Mastodon's V2 Instance entity, with what this server has. Clients read {@code api_versions} from it to decide which
 * newer parts of the API to use.
 */
@Schema(name = "InstanceV2", description = """
        Mastodon's Instance entity. There's no thumbnail or contact account, and `usage.users.active_month` \
        counts every local account when the admin doesn't publish how many are active.""")
record InstanceV2Response(
        String domain,
        String title,
        String version,
        @JsonProperty("source_url") String sourceUrl,
        String description,
        Usage usage,
        @Nullable Object thumbnail,
        List<Object> icon,
        List<String> languages,
        Configuration configuration,
        Registrations registrations,
        @JsonProperty("api_versions") Map<String, Integer> apiVersions,
        Contact contact,
        List<RuleResponse> rules
) {

    record Usage(Users users) {
    }

    record Users(@JsonProperty("active_month") long activeMonth) {
    }

    record Configuration(
            Map<String, String> urls,
            InstanceResponse.Accounts accounts,
            InstanceResponse.Statuses statuses,
            @JsonProperty("media_attachments") InstanceResponse.MediaAttachments mediaAttachments,
            InstanceResponse.Polls polls,
            Map<String, Boolean> translation,
            Vapid vapid) {
    }

    /**
     * @param publicKey the server's key, which clients give the push service when they subscribe
     */
    record Vapid(@JsonProperty("public_key") String publicKey) {
    }

    record Registrations(boolean enabled, @JsonProperty("approval_required") boolean approvalRequired,
                         @Nullable String message) {
    }

    record Contact(String email, @Nullable Object account) {
    }
}
