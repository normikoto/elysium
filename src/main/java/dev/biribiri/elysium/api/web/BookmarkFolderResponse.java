package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.BookmarkFolder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Pleroma's BookmarkFolder entity.
 */
@Schema(name = "BookmarkFolder")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record BookmarkFolderResponse(
        String id,
        String name,
        @Schema(description = """
                A Unicode emoji, or a custom emoji's shortcode in colons. Null if the folder has none, or its custom \
                emoji has been removed.""")
        @Nullable String emoji,
        @Schema(description = "A custom emoji's image, or null.")
        @Nullable String emojiUrl) {

    static BookmarkFolderResponse from(BookmarkFolder folder, InstanceProperties instance) {
        var custom = folder.customEmoji();
        return new BookmarkFolderResponse(folder.id().toString(), folder.name(), folder.emoji(),
                custom == null ? null : custom.url(instance).toString());
    }
}
