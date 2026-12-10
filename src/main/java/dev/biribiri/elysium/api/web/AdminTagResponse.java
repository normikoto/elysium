package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Admin::Tag entity, for reviewing trending tags.
 *
 * @param id the normalized name, which is how a tag is found here
 */
@Schema(name = "AdminTag", description = """
        Mastodon's Admin::Tag entity. `id` is the normalized name, as tags have no other ID here. `usable` is always \
        true, since tags can't be disabled.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AdminTagResponse(
        String id,
        String name,
        String url,
        List<TagResponse.History> history,
        @Schema(description = "Whether the tag can appear in trends.")
        boolean trendable,
        boolean usable,
        @Schema(description = "Whether the tag is waiting for an admin to approve it before it can trend.")
        boolean requiresReview) {

    static AdminTagResponse of(TagResponse tag, boolean trendable, boolean requiresReview) {
        return new AdminTagResponse(tag.name(), tag.name(), tag.url(), tag.history(), trendable, true, requiresReview);
    }
}
