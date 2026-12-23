package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.moderation.CanonicalEmailBlock;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Blocks on email addresses, one at most for each hash.
 */
@Repository
public class CanonicalEmailBlockRepository {

    private static final RowMapper<CanonicalEmailBlock> MAPPER = (rs, row) -> new CanonicalEmailBlock(
            rs.getObject("id", UUID.class),
            rs.getString("email_hash"),
            rs.getObject("actor_id", UUID.class),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcClient jdbc;

    CanonicalEmailBlockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return whether it was saved, which it isn't if the hash already has a block
     */
    public boolean insert(CanonicalEmailBlock block) {
        return jdbc.sql("""
                        INSERT INTO canonical_email_block (id, email_hash, actor_id, created_at)
                        VALUES (:id, :hash, :actorId, :createdAt)
                        ON CONFLICT (email_hash) DO NOTHING
                        """)
                .param("id", block.id())
                .param("hash", block.emailHash())
                .param("actorId", block.accountId())
                .param("createdAt", block.createdAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    public Optional<CanonicalEmailBlock> findByHash(String hash) {
        return jdbc.sql("SELECT * FROM canonical_email_block WHERE email_hash = :hash")
                .param("hash", hash)
                .query(MAPPER)
                .optional();
    }

    public Optional<CanonicalEmailBlock> find(UUID id) {
        return jdbc.sql("SELECT * FROM canonical_email_block WHERE id = :id").param("id", id).query(MAPPER).optional();
    }

    public List<CanonicalEmailBlock> findPage(IdPage page) {
        var sql = new StringBuilder("SELECT * FROM canonical_email_block WHERE true");
        var parameters = new HashMap<String, Object>();
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return page.newestFirst(jdbc.sql(sql.toString()).params(parameters).query(MAPPER).list());
    }

    public boolean delete(UUID id) {
        return jdbc.sql("DELETE FROM canonical_email_block WHERE id = :id").param("id", id).update() > 0;
    }

    /**
     * @return the hashes that were blocked
     */
    public List<String> deleteByAccount(UUID accountId) {
        return jdbc.sql("DELETE FROM canonical_email_block WHERE actor_id = :actorId RETURNING email_hash")
                .param("actorId", accountId)
                .query((rs, row) -> rs.getString("email_hash"))
                .list();
    }

    public void forgetAccountOf(String hash) {
        jdbc.sql("UPDATE canonical_email_block SET actor_id = NULL WHERE email_hash = :hash").param("hash", hash).update();
    }

    public void forgetAccount(UUID accountId) {
        jdbc.sql("UPDATE canonical_email_block SET actor_id = NULL WHERE actor_id = :actorId")
                .param("actorId", accountId)
                .update();
    }
}
