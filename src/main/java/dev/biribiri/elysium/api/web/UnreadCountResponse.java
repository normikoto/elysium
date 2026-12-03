package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The number of unread notifications or notification groups, as Mastodon's {@code unread_count} endpoints return it.
 */
@Schema(name = "UnreadCount")
record UnreadCountResponse(long count) {
}
