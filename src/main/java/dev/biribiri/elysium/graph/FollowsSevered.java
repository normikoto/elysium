package dev.biribiri.elysium.graph;

import java.util.UUID;

/**
 * A local account lost follows to a block or a suspension.
 *
 * @param severanceId the {@link FollowSeverance}, which is gone once the account is deleted
 */
public record FollowsSevered(UUID severanceId, UUID accountId) {
}
