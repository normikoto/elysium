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
        Mastodon's Instance entity. There's no contact account, and `usage.users.active_month` \
        counts every local account when the admin doesn't publish how many are active.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record InstanceV2Response(
        String domain,
        @Schema(description = "The name admins set, or the domain if there's none.")
        String title,
        String version,
        String sourceUrl,
        @Schema(description = """
                A plain-text excerpt of up to 200 characters, or an empty string if no description is set.""")
        String description,
        Usage usage,
        @Schema(description = "The server's thumbnail, or null if admins haven't set one.")
        @Nullable Thumbnail thumbnail,
        @Schema(description = "The server's icon, in its one size, or empty if admins haven't set one.")
        List<Icon> icon,
        List<String> languages,
        Configuration configuration,
        Registrations registrations,
        Map<String, Integer> apiVersions,
        Contact contact,
        List<RuleResponse> rules
) {

    /**
     * @param blurhash always null, since a thumbnail's colors aren't worth decoding it again for
     * @param versions the one size there is, as {@code @1x}
     */
    record Thumbnail(String url, String description, @Nullable String blurhash, Map<String, String> versions) {

        static Thumbnail of(String url, String description) {
            return new Thumbnail(url, description, null, Map.of("@1x", url));
        }
    }

    /**
     * @param size width × height, written {@code 512x512}
     */
    record Icon(String src, String size) {
    }

    record Usage(Users users) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Users(long activeMonth) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Configuration(
            Urls urls,
            InstanceResponse.Accounts accounts,
            InstanceResponse.Statuses statuses,
            InstanceResponse.MediaAttachments mediaAttachments,
            InstanceResponse.Polls polls,
            Map<String, Boolean> translation,
            Vapid vapid) {
    }

    @Schema(name = "InstanceV2Urls")
    record Urls(
            String streaming,
            @Schema(description = "The server's status page, or null if the admin hasn't set one.")
            @Nullable String status) {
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
