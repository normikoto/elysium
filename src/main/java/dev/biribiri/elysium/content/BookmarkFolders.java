package dev.biribiri.elysium.content;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.content.internal.BookmarkFolderRepository;
import dev.biribiri.elysium.text.Shortcodes;
import dev.biribiri.elysium.text.UnicodeEmoji;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The folders that local accounts sort their bookmarks into. {@link BookmarkService} files bookmarks in them.
 * <p>
 * Every method takes the account that owns the folder, and one that another account owns reads as missing.
 */
@Service
public class BookmarkFolders {

    /**
     * The same as for lists, since neither is paged. Pleroma has no limit.
     */
    public static final int MAX_FOLDERS = 50;

    /**
     * As on Pleroma.
     */
    public static final int MAX_NAME_LENGTH = 255;

    private final BookmarkFolderRepository folders;
    private final CustomEmojis emojis;
    private final ActorService actors;

    BookmarkFolders(BookmarkFolderRepository folders, CustomEmojis emojis, ActorService actors) {
        this.folders = folders;
        this.emojis = emojis;
        this.actors = actors;
    }

    /**
     * A new emoji for a folder.
     *
     * @param emoji null or empty for none
     */
    public record EmojiChange(@Nullable String emoji) {
    }

    /**
     * @return the owner's folders, oldest first
     */
    public List<BookmarkFolder> all(UUID ownerId) {
        var rows = folders.findByOwner(ownerId);
        var custom = emojis.findLocalIn(rows.stream().map(BookmarkFolderRepository.Row::emoji).filter(Objects::nonNull)
                .toList());
        return rows.stream().map(row -> folder(row, custom)).toList();
    }

    /**
     * @param emoji null or empty for none
     * @return empty if the owner isn't an active local account
     * @throws InvalidBookmarkFolderException if the name or emoji is refused, or the owner has as many folders as they can
     */
    @Transactional
    public Optional<BookmarkFolder> create(UUID ownerId, @Nullable String name, @Nullable String emoji) {
        if (actors.findLocalById(ownerId).isEmpty()) return Optional.empty();
        var row = new BookmarkFolderRepository.Row(UUID.randomUUID(), name(name), emoji(emoji));
        folders.lockOwner(ownerId);
        if (folders.countByOwner(ownerId) >= MAX_FOLDERS) {
            throw new InvalidBookmarkFolderException("You have reached the maximum number of bookmark folders");
        }
        requireUnusedName(ownerId, row);
        folders.insert(ownerId, row);
        return Optional.of(folder(row));
    }

    /**
     * Changes what isn't null.
     *
     * @return the folder as changed, or empty if the owner has no such folder
     * @throws InvalidBookmarkFolderException if the name or emoji is refused
     */
    @Transactional
    public Optional<BookmarkFolder> update(
            UUID ownerId, UUID folderId, @Nullable String name, @Nullable EmojiChange emoji) {
        folders.lockOwner(ownerId);
        return folders.find(ownerId, folderId).map(old -> {
            var changed = new BookmarkFolderRepository.Row(folderId, name == null ? old.name() : name(name),
                    emoji == null ? old.emoji() : emoji(emoji.emoji()));
            requireUnusedName(ownerId, changed);
            folders.update(ownerId, changed);
            return folder(changed);
        });
    }

    /**
     * Keeps the bookmarks in the folder, which are then in none.
     *
     * @return the folder as it was, or empty if the owner had no such folder
     */
    @Transactional
    public Optional<BookmarkFolder> delete(UUID ownerId, UUID folderId) {
        return folders.delete(ownerId, folderId).map(this::folder);
    }

    private void requireUnusedName(UUID ownerId, BookmarkFolderRepository.Row row) {
        if (folders.hasOtherNamed(ownerId, row.name(), row.id())) {
            throw new InvalidBookmarkFolderException("Name has already been taken");
        }
    }

    private BookmarkFolder folder(BookmarkFolderRepository.Row row) {
        return folder(row, row.emoji() == null ? Map.of() : emojis.findLocalIn(List.of(row.emoji())));
    }

    /**
     * A custom emoji that's been removed leaves the folder with none, as on Pleroma.
     */
    private static BookmarkFolder folder(BookmarkFolderRepository.Row row, Map<String, CustomEmoji> custom) {
        var emoji = row.emoji();
        if (emoji == null || UnicodeEmoji.isOne(emoji)) {
            return new BookmarkFolder(row.id(), row.name(), emoji, null);
        }
        var found = custom.get(emoji.substring(1, emoji.length() - 1));
        return new BookmarkFolder(row.id(), row.name(), found == null ? null : emoji, found);
    }

    private static String name(@Nullable String name) {
        var stripped = name == null ? "" : name.strip();
        if (stripped.isEmpty()) throw new InvalidBookmarkFolderException("Name can't be blank");
        if (!StatusService.isStorable(stripped)) {
            throw new InvalidBookmarkFolderException("Name contains invalid characters");
        }
        if (stripped.codePointCount(0, stripped.length()) > MAX_NAME_LENGTH) {
            throw new InvalidBookmarkFolderException(
                    "Name is too long (maximum is " + MAX_NAME_LENGTH + " characters)");
        }
        return stripped;
    }

    /**
     * Unlike a reaction's, a custom emoji has to be this server's, as on Pleroma.
     */
    private @Nullable String emoji(@Nullable String value) {
        var given = value == null ? "" : value.strip();
        if (given.isEmpty()) return null;
        if (UnicodeEmoji.isOne(given)) return UnicodeEmoji.normalize(given);
        var bare = given.length() > 2 && given.startsWith(":") && given.endsWith(":")
                ? given.substring(1, given.length() - 1) : given;
        return Shortcodes.parse(bare)
                .filter(shortcode -> emojis.findLocal(List.of(shortcode)).containsKey(shortcode))
                .map(shortcode -> ":" + shortcode + ":")
                .orElseThrow(() -> new InvalidBookmarkFolderException("Emoji is not valid"));
    }
}
