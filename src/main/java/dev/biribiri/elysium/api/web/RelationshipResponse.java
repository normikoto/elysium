package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.graph.Relationship;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Relationship entity.
 */
@Schema(name = "Relationship", description = "Mastodon's Relationship entity.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record RelationshipResponse(
        String id,
        boolean following,
        @Schema(description = "Whether the user's follow or request lets the account's boosts into the user's feeds.")
        boolean showingReblogs,
        @Schema(description = "Whether the user's follow or request notifies the user of the account's new statuses.")
        boolean notifying,
        @Schema(description = """
                The only languages whose statuses by the account reach the user's feeds, or null for every language.""")
        @Nullable List<String> languages,
        boolean followedBy,
        boolean blocking,
        boolean blockedBy,
        boolean muting,
        boolean mutingNotifications,
        boolean requested,
        boolean requestedBy,
        boolean domainBlocking,
        boolean endorsed,
        @Schema(description = "The user's private note about the account, as plain text, or empty if there's none.")
        String note
) {

    static RelationshipResponse from(Relationship relationship) {
        return new RelationshipResponse(
                relationship.otherId().toString(),
                relationship.following(),
                relationship.showingReblogs(),
                relationship.notifying(),
                relationship.languages().isEmpty() ? null : relationship.languages(),
                relationship.followedBy(),
                relationship.blocking(),
                relationship.blockedBy(),
                relationship.muting(),
                relationship.mutingNotifications(),
                relationship.requested(),
                relationship.requestedBy(),
                relationship.domainBlocking(),
                relationship.endorsed(),
                relationship.memo());
    }
}
