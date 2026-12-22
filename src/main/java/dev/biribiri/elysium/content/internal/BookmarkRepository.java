package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.NumberPage;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SimplePropertyRowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Local accounts' bookmarks of statuses.
 */
@Repository
public class BookmarkRepository {
    private final JdbcClient jdbc;

    BookmarkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<Row> ROW = new SimplePropertyRowMapper<>(Row.class);

    /**
     * @param folderId the folder it's in, or null for none
     */
    public record Row(long id, UUID statusId, @Nullable UUID folderId) {
    }

    /**
     * Leaves a status that's bookmarked already in its folder.
     */
    public void insert(UUID actorId, UUID statusId) {
        jdbc.sql("""
                        INSERT INTO status_bookmark (actor_id, status_id) VALUES (:actor, :status)
                        ON CONFLICT (actor_id, status_id) DO NOTHING
                        """).param("actor", actorId).param("status", statusId).update();
    }

    /**
     * Moves a status that's bookmarked already to the folder. The bookmark keeps its ID, and so its place in the list.
     */
    public void insertInFolder(UUID actorId, UUID statusId, @Nullable UUID folderId) {
        jdbc.sql("""
                        INSERT INTO status_bookmark (actor_id, status_id, folder_id) VALUES (:actor, :status, :folder)
                        ON CONFLICT (actor_id, status_id) DO UPDATE SET folder_id = excluded.folder_id
                        """).param("actor", actorId).param("status", statusId).param("folder", folderId).update();
    }

    public void delete(UUID actorId, UUID statusId) {
        jdbc.sql("DELETE FROM status_bookmark WHERE actor_id = :actor AND status_id = :status")
                .param("actor", actorId).param("status", statusId).update();
    }

    public List<Row> find(UUID actorId, Collection<UUID> statusIds) {
        if (statusIds.isEmpty()) return List.of();
        return jdbc.sql("SELECT id, status_id, folder_id FROM status_bookmark WHERE actor_id = :actor AND status_id IN (:ids)")
                .param("actor", actorId).param("ids", statusIds).query(ROW).list();
    }

    /**
     * @param folderId the folder to list, or empty for every bookmark
     * @return the actor's bookmarks, the most recent first, paged by the bookmarks' own IDs
     */
    public List<Row> page(UUID actorId, Optional<UUID> folderId, NumberPage page) {
        var sql = new StringBuilder("SELECT id, status_id, folder_id FROM status_bookmark WHERE actor_id = :actor");
        var parameters = new HashMap<String, Object>();
        parameters.put("actor", actorId);
        folderId.ifPresent(folder -> {
            sql.append(" AND folder_id = :folder");
            parameters.put("folder", folder);
        });
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return page.newestFirst(jdbc.sql(sql.toString()).params(parameters).query(ROW).list());
    }

    public void removeForActor(UUID actorId) {
        jdbc.sql("DELETE FROM status_bookmark WHERE actor_id = :actor").param("actor", actorId).update();
    }
}
