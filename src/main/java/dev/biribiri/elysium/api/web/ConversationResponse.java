package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Conversation entity.
 */
@Schema(name = "Conversation", description = "A direct-message thread for one participant set. Its ID is distinct from its pagination cursors.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ConversationResponse(String id, boolean unread, List<AccountResponse> accounts,
                            StatusResponse lastStatus) {
}
