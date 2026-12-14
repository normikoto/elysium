package dev.biribiri.elysium.actor.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * The settings that apps keep with each local account, as one JSON object for each account.
 */
@Repository
public class AppSettingsRepository {

    private final JdbcClient jdbc;

    AppSettingsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Locks the actor rather than its settings, which might not exist yet. Deleting the account waits for the lock too, so
     * its cleanup can't miss settings that are being saved.
     *
     * @return false if there's no such local account, or it's been deleted
     */
    public boolean lockAccount(UUID actorId) {
        return jdbc.sql("""
                        SELECT 1 FROM actor WHERE id = :actorId AND is_local AND deleted_at IS NULL
                        FOR NO KEY UPDATE
                        """)
                .param("actorId", actorId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    public Optional<String> find(UUID actorId) {
        return jdbc.sql("SELECT settings FROM app_settings WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query(String.class)
                .optional();
    }

    public void save(UUID actorId, String settings) {
        jdbc.sql("""
                        INSERT INTO app_settings (actor_id, settings) VALUES (:actorId, CAST(:settings AS json))
                        ON CONFLICT (actor_id) DO UPDATE SET settings = EXCLUDED.settings
                        """)
                .param("actorId", actorId)
                .param("settings", settings)
                .update();
    }

    public void delete(UUID actorId) {
        jdbc.sql("DELETE FROM app_settings WHERE actor_id = :actorId").param("actorId", actorId).update();
    }
}
