package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.moderation.Rule;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The server's rules, in the order admins give them. Deleted rules are kept for the reports that cite them, and everything
 * but {@link #findByIds} leaves them out.
 */
@Repository
public class RuleRepository {

    private static final String COLUMNS = "id, text, hint, position, created_at, updated_at, deleted_at";

    private static final RowMapper<Rule> MAPPER = (rs, row) -> new Rule(
            rs.getObject("id", UUID.class),
            rs.getString("text"),
            rs.getString("hint"),
            rs.getInt("position"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(),
            instant(rs.getTimestamp("deleted_at")));

    private final JdbcClient jdbc;

    RuleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Rule> findAll() {
        return jdbc.sql("SELECT %s FROM instance_rule WHERE deleted_at IS NULL ORDER BY position, id".formatted(COLUMNS))
                .query(MAPPER)
                .list();
    }

    /**
     * Locks every rule, so that a reorder sees the positions it's changing as they stay until it commits. There are only
     * ever a few.
     */
    public List<Rule> findAllAndLock() {
        return jdbc.sql("SELECT %s FROM instance_rule WHERE deleted_at IS NULL ORDER BY position, id FOR UPDATE".formatted(COLUMNS))
                .query(MAPPER)
                .list();
    }

    /**
     * Puts it after every other rule.
     */
    public Rule insertLast(UUID id, String text, String hint, Instant now) {
        return jdbc.sql("""
                        INSERT INTO instance_rule (id, text, hint, position, created_at, updated_at)
                        SELECT :id, :text, :hint, COALESCE(MAX(position) + 1, 0), :now, :now FROM instance_rule
                        WHERE deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("text", text)
                .param("hint", hint)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(MAPPER)
                .single();
    }

    public Optional<Rule> update(UUID id, String text, String hint, Instant now) {
        return jdbc.sql("""
                        UPDATE instance_rule SET text = :text, hint = :hint, updated_at = :now
                        WHERE id = :id AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("text", text)
                .param("hint", hint)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(MAPPER)
                .optional();
    }

    public void updatePosition(UUID id, int position) {
        jdbc.sql("UPDATE instance_rule SET position = :position WHERE id = :id")
                .param("id", id)
                .param("position", position)
                .update();
    }

    /**
     * Marks it deleted rather than removing it, so that the reports citing it keep it.
     *
     * @return whether there was a rule with this ID that hadn't been deleted
     */
    public boolean delete(UUID id) {
        return jdbc.sql("UPDATE instance_rule SET deleted_at = now() WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .update() == 1;
    }

    /**
     * @param includeDeleted whether to find deleted rules too
     * @return the rules found, in order
     */
    public List<Rule> findByIds(Collection<UUID> ids, boolean includeDeleted) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT %s FROM instance_rule WHERE id IN (:ids)%s ORDER BY position, id"
                        .formatted(COLUMNS, includeDeleted ? "" : " AND deleted_at IS NULL"))
                .param("ids", ids)
                .query(MAPPER)
                .list();
    }

    private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
