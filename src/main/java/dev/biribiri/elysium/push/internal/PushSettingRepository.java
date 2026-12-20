package dev.biribiri.elysium.push.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * The settings an account has for all of its push subscriptions.
 */
@Repository
public class PushSettingRepository {

    private final JdbcClient jdbc;

    PushSettingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean hidesContents(UUID actorId) {
        return jdbc.sql("SELECT hide_contents FROM push_setting WHERE account_id = :actor").param("actor", actorId)
                .query(Boolean.class).optional().orElse(false);
    }

    public void hideContents(UUID actorId, boolean hide) {
        jdbc.sql("""
                        INSERT INTO push_setting (account_id, hide_contents) VALUES (:actor, :hide)
                        ON CONFLICT (account_id) DO UPDATE SET hide_contents = EXCLUDED.hide_contents
                        """)
                .param("actor", actorId).param("hide", hide).update();
    }

    public void remove(UUID actorId) {
        jdbc.sql("DELETE FROM push_setting WHERE account_id = :actor").param("actor", actorId).update();
    }
}
