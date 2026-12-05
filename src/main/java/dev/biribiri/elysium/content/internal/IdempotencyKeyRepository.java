package dev.biribiri.elysium.content.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@code Idempotency-Key}s that accounts have posted statuses with, and what each made. A key counts for
 * {@link #LIFETIME}, and one that's older is treated as if it had never been used.
 */
@Repository
public class IdempotencyKeyRepository {

    /**
     * How long a key counts for, as on Mastodon.
     */
    public static final Duration LIFETIME = Duration.ofHours(1);

    /**
     * The database's clock, which sets {@code created_at}, so that a key's age doesn't depend on this server's clock.
     */
    private static final String SINCE = "now() - make_interval(secs => " + LIFETIME.toSeconds() + ")";

    private final JdbcClient jdbc;

    IdempotencyKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return what an account's key made, or empty if it hasn't been used, or not within {@link #LIFETIME}
     */
    public Optional<UUID> findTarget(UUID actorId, String key) {
        return jdbc.sql("""
                        SELECT target_id FROM idempotency_key
                        WHERE actor_id = :actorId AND key_hash = sha256(convert_to(:key, 'UTF8'))
                            AND target_id IS NOT NULL AND created_at > %s
                        """.formatted(SINCE))
                .param("actorId", actorId)
                .param("key", key)
                .query(UUID.class)
                .optional();
    }

    /**
     * Takes a key for what the transaction is about to make, and has to come before anything it writes. If another
     * transaction has taken it and hasn't committed yet, this waits for it.
     *
     * @return false if the key has been used within {@link #LIFETIME}, when {@link #findTarget} gives what it made
     */
    public boolean claim(UUID actorId, String key) {
        // An expired key is taken over, rather than waiting for the cleanup job to remove it.
        return jdbc.sql("""
                        INSERT INTO idempotency_key (actor_id, key_hash)
                        VALUES (:actorId, sha256(convert_to(:key, 'UTF8')))
                        ON CONFLICT (actor_id, key_hash) DO UPDATE SET target_id = NULL, created_at = now()
                            WHERE idempotency_key.created_at <= %s
                        """.formatted(SINCE))
                .param("actorId", actorId)
                .param("key", key)
                .update() == 1;
    }

    /**
     * Records what a key that this transaction {@link #claim claimed} made.
     */
    public void setTarget(UUID actorId, String key, UUID targetId) {
        jdbc.sql("""
                        UPDATE idempotency_key SET target_id = :targetId
                        WHERE actor_id = :actorId AND key_hash = sha256(convert_to(:key, 'UTF8'))
                        """)
                .param("actorId", actorId)
                .param("key", key)
                .param("targetId", targetId)
                .update();
    }

    /**
     * @return how many expired keys were removed
     */
    public int removeExpired() {
        return jdbc.sql("DELETE FROM idempotency_key WHERE created_at <= " + SINCE)
                .update();
    }

    public void removeAllBy(UUID actorId) {
        jdbc.sql("DELETE FROM idempotency_key WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .update();
    }
}
