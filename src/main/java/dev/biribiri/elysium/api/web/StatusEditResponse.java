package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.StatusVersion;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's StatusEdit entity.
 */
@Schema(name = "StatusEdit", description = """
        Mastodon's StatusEdit entity: one version of a status. Only the current version has its \
        `media_attachments`, since earlier ones don't keep theirs. `poll` only has the options a version's poll had, \
        and is null for one without a poll, or from before the upgrade that added polls. `emojis` only has the \
        custom emoji that are still on this server, and is empty for a version from before the upgrade that added \
        them. `quote` is null for a version that quoted nothing, or from before the upgrade that added it. It's the \
        status's own `quote` for a version that quoted what the status quotes now. For one whose quote has been \
        replaced or removed since, it's `pending`, with no `quoted_status`.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record StatusEditResponse(
        String content,
        String spoilerText,
        boolean sensitive,
        String createdAt,
        AccountResponse account,
        PollResponse.@Nullable Version poll,
        List<MediaAttachmentResponse> mediaAttachments,
        List<CustomEmojiResponse> emojis,
        StatusResponse.@Nullable QuoteResponse quote
) {

    static StatusEditResponse from(
            StatusVersion version, AccountResponse account, List<MediaAttachmentResponse> mediaAttachments,
            List<CustomEmojiResponse> emojis, StatusResponse.@Nullable QuoteResponse quote) {
        return new StatusEditResponse(
                version.content(),
                version.spoilerText(),
                version.sensitive(),
                ApiTimestamps.format(version.since()),
                account,
                version.pollOptions() == null ? null : new PollResponse.Version(version.pollOptions().stream()
                        .map(PollResponse.VersionOption::new).toList()),
                mediaAttachments,
                emojis,
                quote);
    }
}
