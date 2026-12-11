package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's V1 Instance entity, plus Pleroma's {@code max_toot_chars}, {@code background_image}, and {@code pleroma}.
 * Clients read the post length limit from one or the other, so both are included. Fields with no setting yet are
 * empty, because some clients fail to parse a response with fields missing.
 */
@Schema(name = "Instance", description = """
        Mastodon's V1 Instance entity, plus Pleroma's `max_toot_chars`, `background_image`, and `pleroma`. The contact \
        account is null.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record InstanceResponse(
        String uri,
        @Schema(description = "The name admins set, or the domain if there's none.")
        String title,
        @Schema(description = """
                The short description admins set, or a plain-text excerpt of the full description if there's none. \
                It's an empty string if neither is set.""")
        String shortDescription,
        @Schema(description = "The full description as HTML, or an empty string if it is unset.")
        String description,
        String email,
        String version,
        Urls urls,
        Stats stats,
        @Schema(description = "The URL of the server's thumbnail, or null if admins haven't set one.")
        @Nullable String thumbnail,
        @Schema(description = "The languages set in `elysium.instance.languages`, the first one being the main one.")
        List<String> languages,
        boolean registrations,
        boolean approvalRequired,
        boolean invitesEnabled,
        @Schema(description = "The length limit for statuses, the same as `configuration.statuses.max_characters`.")
        int maxTootChars,
        Configuration configuration,
        @Nullable Object contactAccount,
        List<RuleResponse> rules,
        @Schema(description = """
                The URL of the server's background, which admins set on the `/admin/background` page, or null if \
                there isn't one. Pleroma sends this.""")
        @Nullable String backgroundImage,
        @Schema(description = """
                Pleroma's extensions, which pleroma-fe and akkoma-fe read when they start. Without them, they skip the \
                rest of this response.""")
        Pleroma pleroma
) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Pleroma(
            PleromaMetadata metadata,
            PleromaStats stats,
            @Schema(description = "The same key as `configuration.vapid.public_key` in `GET /api/v2/instance`.")
            String vapidPublicKey) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PleromaMetadata(
            @Schema(description = "Whether a sign-up without an invite has to confirm its email address first.")
            boolean accountActivationRequired,
            @Schema(description = "The same features as `metadata.features` in NodeInfo.")
            List<String> features,
            @Schema(description = "Only `enabled`, which is always true. Elysium has no MRF policies to describe.")
            Federation federation,
            FieldsLimits fieldsLimits,
            @Schema(description = "The same as `configuration.statuses.supported_mime_types`.")
            List<String> postFormats) {
    }

    record Federation(boolean enabled) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record FieldsLimits(int maxFields, int nameLength, int valueLength) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PleromaStats(
            @Schema(description = "The same count as `usage.users.active_month` in `GET /api/v2/instance`.")
            long mau) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Urls(String streamingApi) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Stats(
            long userCount,
            long statusCount,
            long domainCount
    ) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Configuration(Accounts accounts, Statuses statuses,
                         MediaAttachments mediaAttachments, Polls polls) {
    }

    /**
     * @param maxProfileFields not in Mastodon's entity, which has no setting for it
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Accounts(
            int maxFeaturedTags,
            int maxPinnedStatuses,
            @Schema(description = "How many fields a profile can have. Mastodon doesn't send this, and allows 4.")
            int maxProfileFields) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Statuses(
            int maxCharacters,
            int maxMediaAttachments,
            int charactersReservedPerUrl,
            @Schema(description = """
                    What a status's text can be written in, for `content_type`, as glitch-soc gives it. Mastodon \
                    doesn't send this.""")
            List<String> supportedMimeTypes
    ) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record MediaAttachments(
            List<String> supportedMimeTypes,
            long imageSizeLimit,
            long imageMatrixLimit,
            long videoSizeLimit,
            int videoFrameRateLimit,
            long videoMatrixLimit
    ) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Polls(
            int maxOptions,
            int maxCharactersPerOption,
            int minExpiration,
            int maxExpiration
    ) {
    }
}
