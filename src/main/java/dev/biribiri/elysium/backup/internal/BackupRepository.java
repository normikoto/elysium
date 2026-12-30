package dev.biribiri.elysium.backup.internal;

import dev.biribiri.elysium.backup.Backup;
import dev.biribiri.elysium.backup.BackupState;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Stores what's known about each backup, apart from its archive.
 */
@Repository
public class BackupRepository {

    private static final String UNFINISHED = "state IN ('pending', 'running')";

    private static final RowMapper<Backup> MAPPER = (rs, rowNum) -> new Backup(
            rs.getObject("id", UUID.class),
            BackupState.valueOf(rs.getString("state").toUpperCase(Locale.ROOT)),
            rs.getInt("processed_number"),
            rs.getLong("file_size"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant());

    private static final RowMapper<UUID> ID = (rs, rowNum) -> rs.getObject(1, UUID.class);

    private final JdbcClient jdbc;

    BackupRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds a pending backup, unless the account has an unfinished one, or one that hasn't failed since {@code after}.
     *
     * @return whether it was added
     */
    public boolean insert(UUID id, UUID accountId, Instant after) {
        // DO NOTHING, since a unique violation would abort the whole transaction.
        return jdbc.sql("""
                        INSERT INTO account_backup (id, account_id, state)
                        SELECT :id, :account, 'pending'
                        WHERE NOT EXISTS (SELECT 1 FROM account_backup
                                          WHERE account_id = :account AND state <> 'failed' AND created_at > :after)
                        ON CONFLICT (account_id) WHERE state IN ('pending', 'running') DO NOTHING
                        """)
                .param("id", id)
                .param("account", accountId)
                .param("after", time(after))
                .update() > 0;
    }

    public void deleteFailed(UUID accountId) {
        jdbc.sql("DELETE FROM account_backup WHERE account_id = :account AND state = 'failed'")
                .param("account", accountId)
                .update();
    }

    /**
     * @return the account's backups, newest first, without those that have expired
     */
    public List<Backup> list(UUID accountId) {
        return jdbc.sql("""
                        SELECT id, state, processed_number, file_size, created_at FROM account_backup
                        WHERE account_id = :account AND state <> 'expired'
                        ORDER BY created_at DESC, id
                        """)
                .param("account", accountId)
                .query(MAPPER)
                .list();
    }

    /**
     * When the account last started a backup that didn't fail, including one that's expired.
     */
    public Optional<Instant> lastStarted(UUID accountId) {
        return jdbc.sql("""
                        SELECT created_at FROM account_backup WHERE account_id = :account AND state <> 'failed'
                        ORDER BY created_at DESC LIMIT 1
                        """)
                .param("account", accountId)
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    /**
     * @return whose backup it is, if its archive still has to be made
     */
    public Optional<UUID> findIncomplete(UUID id) {
        return jdbc.sql("SELECT account_id FROM account_backup WHERE id = :id AND state IN ('pending', 'running', 'failed')")
                .param("id", id)
                .query(ID)
                .optional();
    }

    /**
     * Marks a backup as running, from the start, including one that failed and is being tried again.
     */
    public void run(UUID id) {
        jdbc.sql("UPDATE account_backup SET state = 'running', processed_number = 0, finished_at = NULL WHERE id = :id")
                .param("id", id)
                .update();
    }

    public void setProcessed(UUID id, int number) {
        jdbc.sql("UPDATE account_backup SET processed_number = :number WHERE id = :id")
                .param("number", number)
                .param("id", id)
                .update();
    }

    /**
     * Marks a backup as complete and deletes the account's others. It's one transaction, so that a failure leaves the backup
     * unfinished, to be made again, and so that no other can start in between and be deleted.
     *
     * @return the backups deleted, or empty if this one is gone, as when its account was deleted while it was being made
     */
    @Transactional
    public Optional<List<UUID>> complete(UUID id, UUID accountId, long fileSize) {
        var completed = jdbc.sql("""
                        UPDATE account_backup SET state = 'complete', file_size = :size, finished_at = now()
                        WHERE id = :id AND state = 'running'
                        """)
                .param("size", fileSize)
                .param("id", id)
                .update() > 0;
        return completed ? Optional.of(deleteOthers(accountId, id)) : Optional.empty();
    }

    public void fail(UUID id) {
        jdbc.sql("UPDATE account_backup SET state = 'failed', finished_at = now() WHERE id = :id AND " + UNFINISHED)
                .param("id", id)
                .update();
    }

    /**
     * Fails a complete backup whose archive is gone, so that its owner can make another.
     */
    public void failMissing(UUID id) {
        jdbc.sql("UPDATE account_backup SET state = 'failed', finished_at = now() WHERE id = :id AND state = 'complete'")
                .param("id", id)
                .update();
    }

    private List<UUID> deleteOthers(UUID accountId, UUID keptId) {
        return jdbc.sql("DELETE FROM account_backup WHERE account_id = :account AND id <> :kept RETURNING id")
                .param("account", accountId)
                .param("kept", keptId)
                .query(ID)
                .list();
    }

    /**
     * @return the backups deleted
     */
    public List<UUID> deleteFor(UUID accountId) {
        return jdbc.sql("DELETE FROM account_backup WHERE account_id = :account RETURNING id")
                .param("account", accountId)
                .query(ID)
                .list();
    }

    /**
     * Marks the backups that finished before then as expired, and deletes failed ones that old.
     */
    public void expire(Instant finishedBefore) {
        jdbc.sql("UPDATE account_backup SET state = 'expired' WHERE state = 'complete' AND finished_at < :before")
                .param("before", time(finishedBefore))
                .update();
        jdbc.sql("DELETE FROM account_backup WHERE state = 'failed' AND finished_at < :before")
                .param("before", time(finishedBefore))
                .update();
    }

    public void deleteExpired(Instant createdBefore) {
        jdbc.sql("DELETE FROM account_backup WHERE state = 'expired' AND created_at < :before")
                .param("before", time(createdBefore))
                .update();
    }

    public List<UUID> findUnfinished(Instant createdBefore) {
        return jdbc.sql("SELECT id FROM account_backup WHERE " + UNFINISHED + " AND created_at < :before")
                .param("before", time(createdBefore))
                .query(ID)
                .list();
    }

    public List<UUID> findComplete() {
        return jdbc.sql("SELECT id FROM account_backup WHERE state = 'complete'")
                .query(ID)
                .list();
    }

    /**
     * The backups that can have a file, whether it's finished or being written.
     */
    public Set<UUID> findWithFiles() {
        return Set.copyOf(jdbc.sql("SELECT id FROM account_backup WHERE state = 'complete' OR " + UNFINISHED)
                .query(ID)
                .list());
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
