package dev.biribiri.elysium.content.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * How each local account wants statuses shown. An account without a row has the defaults.
 */
@Repository
public class ReadingPreferenceRepository {

    private final JdbcClient jdbc;

    ReadingPreferenceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A row of {@code reading_preference}.
     */
    public record Row(String expandMedia, boolean expandSpoilers) {
    }

    public Optional<Row> find(UUID actorId) {
        return jdbc.sql("SELECT expand_media, expand_spoilers FROM reading_preference WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query((rs, row) -> new Row(rs.getString("expand_media"), rs.getBoolean("expand_spoilers")))
                .optional();
    }

    public void set(UUID actorId, String expandMedia, boolean expandSpoilers) {
        jdbc.sql("""
                        INSERT INTO reading_preference (actor_id, expand_media, expand_spoilers)
                        VALUES (:actorId, :expandMedia, :expandSpoilers)
                        ON CONFLICT (actor_id) DO UPDATE
                            SET expand_media = excluded.expand_media, expand_spoilers = excluded.expand_spoilers
                        """)
                .param("actorId", actorId).param("expandMedia", expandMedia).param("expandSpoilers", expandSpoilers)
                .update();
    }

    public void removeFor(UUID actorId) {
        jdbc.sql("DELETE FROM reading_preference WHERE actor_id = :actorId").param("actorId", actorId).update();
    }
}
