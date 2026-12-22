package dev.biribiri.elysium.content.internal;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SimplePropertyRowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Local accounts' bookmark folders.
 */
@Repository
public class BookmarkFolderRepository {

    private static final RowMapper<Row> ROW = new SimplePropertyRowMapper<>(Row.class);

    private final JdbcClient jdbc;

    BookmarkFolderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param emoji a Unicode emoji, or a shortcode in colons whose emoji might be gone
     */
    public record Row(UUID id, String name, @Nullable String emoji) {
    }

    /**
     * Makes another change to the owner's folders wait until this transaction ends, so that the limit is counted
     * correctly and two folders can't take the same name.
     */
    public void lockOwner(UUID ownerId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "bookmark_folder\n" + ownerId).query((rs, row) -> true).single();
    }

    /**
     * @return the owner's folders, oldest first
     */
    public List<Row> findByOwner(UUID ownerId) {
        return jdbc.sql("SELECT id, name, emoji FROM bookmark_folder WHERE actor_id = :owner ORDER BY created_at, id")
                .param("owner", ownerId).query(ROW).list();
    }

    public Optional<Row> find(UUID ownerId, UUID folderId) {
        return jdbc.sql("SELECT id, name, emoji FROM bookmark_folder WHERE actor_id = :owner AND id = :id")
                .param("owner", ownerId).param("id", folderId).query(ROW).optional();
    }

    /**
     * Keeps the folder from being deleted until this transaction ends.
     *
     * @return whether the owner has the folder
     */
    public boolean hold(UUID ownerId, UUID folderId) {
        return jdbc.sql("SELECT id FROM bookmark_folder WHERE actor_id = :owner AND id = :id FOR KEY SHARE")
                .param("owner", ownerId).param("id", folderId).query(UUID.class).optional().isPresent();
    }

    public int countByOwner(UUID ownerId) {
        return jdbc.sql("SELECT count(*) FROM bookmark_folder WHERE actor_id = :owner")
                .param("owner", ownerId).query(Integer.class).single();
    }

    /**
     * @return whether a folder of the owner's other than this one has the name
     */
    public boolean hasOtherNamed(UUID ownerId, String name, UUID folderId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM bookmark_folder
                                       WHERE actor_id = :owner AND name = :name AND id <> :id)""")
                .param("owner", ownerId).param("name", name).param("id", folderId).query(Boolean.class).single();
    }

    public void insert(UUID ownerId, Row folder) {
        jdbc.sql("""
                        INSERT INTO bookmark_folder (id, actor_id, name, emoji, created_at)
                        VALUES (:id, :owner, :name, :emoji, now())""")
                .param("id", folder.id())
                .param("owner", ownerId)
                .param("name", folder.name())
                .param("emoji", folder.emoji())
                .update();
    }

    public void update(UUID ownerId, Row folder) {
        jdbc.sql("UPDATE bookmark_folder SET name = :name, emoji = :emoji WHERE id = :id AND actor_id = :owner")
                .param("id", folder.id())
                .param("owner", ownerId)
                .param("name", folder.name())
                .param("emoji", folder.emoji())
                .update();
    }

    public Optional<Row> delete(UUID ownerId, UUID folderId) {
        return jdbc.sql("DELETE FROM bookmark_folder WHERE actor_id = :owner AND id = :id RETURNING id, name, emoji")
                .param("owner", ownerId).param("id", folderId).query(ROW).optional();
    }

    public void removeForActor(UUID actorId) {
        jdbc.sql("DELETE FROM bookmark_folder WHERE actor_id = :actor").param("actor", actorId).update();
    }
}
