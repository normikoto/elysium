package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.WarningAction;
import dev.biribiri.elysium.moderation.WarningAppeal;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Warnings, each with its appeal.
 */
@Repository
public class WarningRepository {

    private static final String SELECT = """
            SELECT w.id, w.target_id, w.issued_by, w.action, w.text, w.status_ids, w.status_published_at, w.created_at,
                   p.text AS appeal_text, p.created_at AS appealed_at, p.approved
            FROM account_warning w LEFT JOIN warning_appeal p ON p.warning_id = w.id
            """;

    private static final RowMapper<AccountWarning> MAPPER = (rs, row) -> new AccountWarning(
            rs.getObject("id", UUID.class),
            rs.getObject("target_id", UUID.class),
            rs.getObject("issued_by", UUID.class),
            WarningAction.fromValue(rs.getString("action")).orElseThrow(),
            rs.getString("text"),
            ids(rs.getArray("status_ids")),
            instant(rs.getTimestamp("status_published_at")),
            rs.getTimestamp("created_at").toInstant(),
            rs.getString("appeal_text") == null ? null : new WarningAppeal(rs.getString("appeal_text"),
                    rs.getTimestamp("appealed_at").toInstant(), rs.getObject("approved", Boolean.class)));

    private final JdbcClient jdbc;

    WarningRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(AccountWarning warning, @Nullable UUID reportId) {
        var statusIds = warning.statusIds();
        var publishedAt = warning.statusPublishedAt();
        jdbc.sql("""
                        INSERT INTO account_warning (id, target_id, issued_by, action, text, status_ids,
                                                     status_published_at, report_id, created_at)
                        VALUES (:id, :targetId, :issuedBy, :action, :text, CAST(:statusIds AS uuid[]),
                                :publishedAt, :reportId, :createdAt)
                        """)
                .param("id", warning.id())
                .param("targetId", warning.targetId())
                .param("issuedBy", warning.issuedBy(), Types.OTHER)
                .param("action", warning.action().value())
                .param("text", warning.text())
                .param("statusIds", statusIds == null ? null : statusIds.toArray(UUID[]::new))
                .param("publishedAt", publishedAt == null ? null : publishedAt.atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .param("reportId", reportId, Types.OTHER)
                .param("createdAt", warning.createdAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    public List<AccountWarning> findAll(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(SELECT + "WHERE w.id IN (:ids)").param("ids", ids).query(MAPPER).list();
    }

    public List<AccountWarning> findAbout(UUID accountId) {
        return jdbc.sql(SELECT + "WHERE w.target_id = :accountId ORDER BY w.created_at DESC, w.id DESC")
                .param("accountId", accountId)
                .query(MAPPER)
                .list();
    }

    public List<AccountWarning> findWaiting(int limit) {
        return jdbc.sql(SELECT + "WHERE p.decided_at IS NULL AND p.warning_id IS NOT NULL "
                        + "ORDER BY p.created_at, p.warning_id LIMIT :limit")
                .param("limit", limit)
                .query(MAPPER)
                .list();
    }

    public long countWaiting() {
        return jdbc.sql("SELECT count(*) FROM warning_appeal WHERE decided_at IS NULL").query(Long.class).single();
    }

    /**
     * @return whether it was saved, which it isn't if the warning has an appeal already
     */
    public boolean insertAppeal(UUID warningId, String text) {
        return jdbc.sql("""
                        INSERT INTO warning_appeal (warning_id, text, created_at) VALUES (:id, :text, now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", warningId).param("text", text).update() == 1;
    }

    /**
     * @return whether the appeal was still waiting
     */
    public boolean decide(UUID warningId, UUID decidedBy, boolean approved) {
        return jdbc.sql("""
                        UPDATE warning_appeal SET approved = :approved, decided_by = :decidedBy, decided_at = now()
                        WHERE warning_id = :id AND decided_at IS NULL
                        """)
                .param("id", warningId).param("decidedBy", decidedBy).param("approved", approved).update() == 1;
    }

    public void deleteAbout(UUID accountId) {
        jdbc.sql("DELETE FROM account_warning WHERE target_id = :accountId").param("accountId", accountId).update();
    }

    public void forgetStaff(UUID accountId) {
        jdbc.sql("UPDATE account_warning SET issued_by = NULL WHERE issued_by = :accountId")
                .param("accountId", accountId).update();
        jdbc.sql("UPDATE warning_appeal SET decided_by = NULL WHERE decided_by = :accountId")
                .param("accountId", accountId).update();
    }

    private static @Nullable List<UUID> ids(@Nullable Array array) throws SQLException {
        return array == null ? null : List.of((UUID[]) array.getArray());
    }

    private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
