package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpRange;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Admins' IP blocks, one at most for each range. Expired ones stay until they're cleaned up, but nothing here finds them.
 */
@Repository
public class IpBlockRepository {

    private static final String COLUMNS = "id, ip::text AS ip, severity, comment, created_at, expires_at";
    private static final String UNEXPIRED = "(expires_at IS NULL OR expires_at > now())";

    private static final RowMapper<IpBlock> MAPPER = (rs, row) -> {
        var expiresAt = rs.getTimestamp("expires_at");
        return new IpBlock(
                rs.getObject("id", UUID.class),
                IpRange.parse(rs.getString("ip")),
                IpBlock.Severity.fromValue(rs.getString("severity")),
                rs.getString("comment"),
                rs.getTimestamp("created_at").toInstant(),
                expiresAt == null ? null : expiresAt.toInstant());
    };

    private final JdbcClient jdbc;

    IpBlockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return whether it was saved, which it isn't if the range already has a block
     */
    public boolean insert(IpBlock block) {
        return jdbc.sql("""
                        INSERT INTO ip_block (id, ip, severity, comment, created_at, expires_at)
                        VALUES (:id, :ip::cidr, :severity, :comment, :createdAt, :expiresAt)
                        ON CONFLICT (ip) DO NOTHING
                        """)
                .param("id", block.id())
                .param("ip", block.range().toString())
                .param("severity", block.severity().value())
                .param("comment", block.comment())
                .param("createdAt", block.createdAt().atOffset(ZoneOffset.UTC))
                .param("expiresAt", timestamp(block.expiresAt()))
                .update() == 1;
    }

    /**
     * @throws org.springframework.dao.DuplicateKeyException if another block has its range
     */
    public void update(IpBlock block) {
        jdbc.sql("""
                        UPDATE ip_block SET ip = :ip::cidr, severity = :severity, comment = :comment, expires_at = :expiresAt
                        WHERE id = :id
                        """)
                .param("id", block.id())
                .param("ip", block.range().toString())
                .param("severity", block.severity().value())
                .param("comment", block.comment())
                .param("expiresAt", timestamp(block.expiresAt()))
                .update();
    }

    public Optional<IpBlock> find(UUID id) {
        return find(id, "");
    }

    /**
     * Keeps others from changing it until the transaction ends.
     */
    public Optional<IpBlock> findForUpdate(UUID id) {
        return find(id, " FOR UPDATE");
    }

    private Optional<IpBlock> find(UUID id, String lock) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ip_block WHERE id = :id AND " + UNEXPIRED + lock)
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    public List<IpBlock> findPage(IdPage page) {
        var sql = new StringBuilder("SELECT " + COLUMNS + " FROM ip_block WHERE " + UNEXPIRED);
        var parameters = new HashMap<String, Object>();
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return page.newestFirst(jdbc.sql(sql.toString()).params(parameters).query(MAPPER).list());
    }

    /**
     * @return every block, newest first
     */
    public List<IpBlock> findAll() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ip_block WHERE " + UNEXPIRED + " ORDER BY id DESC")
                .query(MAPPER)
                .list();
    }

    public boolean delete(UUID id) {
        return jdbc.sql("DELETE FROM ip_block WHERE id = :id AND " + UNEXPIRED).param("id", id).update() > 0;
    }

    public boolean delete(IpRange range) {
        return jdbc.sql("DELETE FROM ip_block WHERE ip = :ip::cidr AND " + UNEXPIRED)
                .param("ip", range.toString())
                .update() > 0;
    }

    public void deleteExpired() {
        jdbc.sql("DELETE FROM ip_block WHERE expires_at <= now()").update();
    }

    private static @Nullable OffsetDateTime timestamp(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
