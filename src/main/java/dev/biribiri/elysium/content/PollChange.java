package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;
/**
 * What an edit does to a status's poll.
 *
 * @param poll the poll it's to have, or null to remove the one it has
 */
public record PollChange(@Nullable NewPoll poll) {
}
