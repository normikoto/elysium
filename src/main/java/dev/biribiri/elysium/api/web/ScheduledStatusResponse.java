package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.NewPoll;
import dev.biribiri.elysium.content.ScheduledStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.UUID;

/**
 * Mastodon's ScheduledStatus entity.
 */
@Schema(name = "ScheduledStatus", description = """
        Mastodon's ScheduledStatus entity. `params` has what the status is to be posted with, as the request gave it. \
        `idempotency`, `scheduled_at`, and `application_id` in it are always null.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ScheduledStatusResponse(
        String id,
        String scheduledAt,
        Params params,
        List<MediaAttachmentResponse> mediaAttachments
) {

    @Schema(name = "ScheduledStatusParams")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Params(
            @Nullable String text,
            @Nullable PollParams poll,
            @Nullable List<String> mediaIds,
            Boolean sensitive,
            @Nullable String spoilerText,
            String visibility,
            @Nullable String inReplyToId,
            @Nullable String language,
            @Nullable String applicationId,
            @Nullable String scheduledAt,
            @Nullable String idempotency,
            boolean withRateLimit,
            @Nullable String quotedStatusId,
            @Nullable String quoteApprovalPolicy,
            boolean localOnly,
            String contentType,
            @Nullable String quoteOthers
    ) {
    }

    @Schema(name = "ScheduledStatusPoll")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PollParams(
            List<String> options,
            String expiresIn,
            boolean multiple,
            boolean hideTotals
    ) {

        static @Nullable PollParams from(@Nullable NewPoll poll) {
            return poll == null ? null
                    : new PollParams(poll.options(), Long.toString(poll.expiresIn()), poll.multiple(), poll.hideTotals());
        }
    }

    static ScheduledStatusResponse from(ScheduledStatus scheduled, InstanceProperties instance) {
        var draft = scheduled.draft();
        var params = new Params(
                draft.text(),
                PollParams.from(draft.poll()),
                draft.mediaIds().isEmpty() ? null : draft.mediaIds().stream().map(UUID::toString).toList(),
                draft.sensitive(),
                draft.spoilerText(),
                draft.visibility().value(),
                draft.inReplyToId() == null ? null : draft.inReplyToId().toString(),
                draft.language(),
                null,
                null,
                null,
                false,
                draft.quotedStatusId() == null ? null : draft.quotedStatusId().toString(),
                draft.quotePolicy() == null ? null : draft.quotePolicy().value(),
                draft.localOnly(),
                draft.contentType().value(),
                draft.quoteOthers() == null ? null : draft.quoteOthers().value());
        return new ScheduledStatusResponse(
                scheduled.id().toString(),
                ApiTimestamps.format(scheduled.scheduledAt()),
                params,
                scheduled.media().stream().map(attachment -> MediaAttachmentResponse.from(attachment, instance)).toList());
    }
}
