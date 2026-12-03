package dev.biribiri.elysium.notification;

import java.util.List;
import java.util.UUID;

/**
 * A thread of direct statuses as one account sees it, as Mastodon's conversations are.
 *
 * @param accountIds   the other accounts in it, not counting its owner
 * @param lastStatusId the newest status in it that the owner can still see
 */
public record Conversation(UUID id, boolean unread, List<UUID> accountIds, UUID lastStatusId) {
}
