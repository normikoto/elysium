package dev.biribiri.elysium.content;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.NumberPage;
import dev.biribiri.elysium.content.internal.BookmarkFolderRepository;
import dev.biribiri.elysium.content.internal.BookmarkRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Statuses that local accounts saved for themselves. Only the account that made a bookmark ever learns of it. */
@Service
public class BookmarkService {
    private final BookmarkRepository bookmarks;
    private final BookmarkFolderRepository folders;
    private final StatusService statuses;
    private final ActorService actors;
    private final StatusHolds holds;

    BookmarkService(BookmarkRepository bookmarks, BookmarkFolderRepository folders, StatusService statuses,
                    ActorService actors, StatusHolds holds) {
        this.folders = folders;
        this.bookmarks = bookmarks;
        this.statuses = statuses;
        this.actors = actors;
        this.holds = holds;
    }

    /**
     * Leaves a status that's bookmarked already in its folder, so that repeating it does nothing.
     *
     * @return the status, or empty if the account can't see it
     */
    @Transactional
    public Optional<Status> bookmark(UUID statusId, UUID actorId) {
        if (actors.findLocalById(actorId).isEmpty()) return Optional.empty();
        // Held, so that the status can't be deleted before the insert, which would then fail on its foreign key.
        var found = holds.holdVisible(statusId, actorId);
        found.ifPresent(status -> bookmarks.insert(actorId, status.id()));
        return found;
    }

    /**
     * Bookmarks a status in a folder, or moves its bookmark there.
     *
     * @param folderId empty for no folder
     * @return the status, or empty if the account can't see it or has no such folder
     */
    @Transactional
    public Optional<Status> bookmark(UUID statusId, UUID actorId, Optional<UUID> folderId) {
        if (actors.findLocalById(actorId).isEmpty()) return Optional.empty();
        // Both are held, so that neither can be deleted before the insert, which would then fail on its foreign keys.
        var found = holds.holdVisible(statusId, actorId);
        if (found.isEmpty() || folderId.filter(folder -> !folders.hold(actorId, folder)).isPresent()) {
            return Optional.empty();
        }
        bookmarks.insertInFolder(actorId, found.get().id(), folderId.orElse(null));
        return found;
    }

    /**
     * Removes the bookmark even when the account can no longer see the status, as on Mastodon, since it would otherwise
     * stay with no way to clear it.
     *
     * @return the status, or empty if the account can't see it
     */
    @Transactional
    public Optional<Status> unbookmark(UUID statusId, UUID actorId) {
        if (actors.findLocalById(actorId).isEmpty()) return Optional.empty();
        bookmarks.delete(actorId, statusId);
        return statuses.findVisible(statusId, Optional.of(actorId));
    }

    /**
     * @return the folder of each status that the viewer bookmarked, which is empty for one in no folder. Statuses that
     * aren't bookmarked are left out
     */
    public Map<UUID, Optional<UUID>> foldersByBookmarked(Collection<UUID> statusIds, Optional<UUID> viewer) {
        var found = new HashMap<UUID, Optional<UUID>>();
        viewer.ifPresent(id -> bookmarks.find(id, statusIds)
                .forEach(row -> found.put(row.statusId(), Optional.ofNullable(row.folderId()))));
        return found;
    }

    /**
     * @param folderId the folder to list, or empty for every bookmark
     * @return empty if the account has no such folder
     */
    public Optional<BookmarkPage> page(UUID actorId, Optional<UUID> folderId, NumberPage page) {
        if (folderId.filter(folder -> folders.find(actorId, folder).isEmpty()).isPresent()) return Optional.empty();
        var rows = bookmarks.page(actorId, folderId, page);
        var visible = statuses.findVisible(rows.stream().map(BookmarkRepository.Row::statusId).toList(), actorId).stream()
                .collect(Collectors.toMap(Status::id, Function.identity()));
        return Optional.of(new BookmarkPage(
                rows.stream().map(BookmarkRepository.Row::id).toList(),
                rows.stream().map(row -> visible.get(row.statusId())).filter(Objects::nonNull).toList()));
    }

    /**
     * Removes the account's folders too.
     */
    public void removeForActor(UUID actorId) {
        bookmarks.removeForActor(actorId);
        folders.removeForActor(actorId);
    }
}
