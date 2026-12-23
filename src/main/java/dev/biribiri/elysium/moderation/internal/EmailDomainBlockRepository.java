package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.moderation.EmailDomainBlock;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Admins' blocks on email providers, one at most for each domain.
 */
@Repository
public class EmailDomainBlockRepository {

    private static final RowMapper<EmailDomainBlock> MAPPER = (rs, row) -> new EmailDomainBlock(
            rs.getObject("id", UUID.class),
            rs.getString("domain"),
            rs.getBoolean("allow_with_approval"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcClient jdbc;

    EmailDomainBlockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return whether it was saved, which it isn't if the domain already has a block
     */
    public boolean insert(EmailDomainBlock block) {
        return jdbc.sql("""
                        INSERT INTO email_domain_block (id, domain, allow_with_approval, created_at)
                        VALUES (:id, :domain, :allowWithApproval, :createdAt)
                        ON CONFLICT (domain) DO NOTHING
                        """)
                .param("id", block.id())
                .param("domain", block.domain())
                .param("allowWithApproval", block.allowWithApproval())
                .param("createdAt", block.createdAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    public boolean any() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM email_domain_block)").query(Boolean.class).single();
    }

    /**
     * @return the blocks on exactly these domains
     */
    public List<EmailDomainBlock> findByDomains(Collection<String> domains) {
        if (domains.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT * FROM email_domain_block WHERE domain IN (:domains)")
                .param("domains", domains)
                .query(MAPPER)
                .list();
    }

    public Optional<EmailDomainBlock> find(UUID id) {
        return jdbc.sql("SELECT * FROM email_domain_block WHERE id = :id").param("id", id).query(MAPPER).optional();
    }

    public List<EmailDomainBlock> findPage(IdPage page) {
        var sql = new StringBuilder("SELECT * FROM email_domain_block WHERE true");
        var parameters = new HashMap<String, Object>();
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return page.newestFirst(jdbc.sql(sql.toString()).params(parameters).query(MAPPER).list());
    }

    public boolean delete(UUID id) {
        return jdbc.sql("DELETE FROM email_domain_block WHERE id = :id").param("id", id).update() > 0;
    }
}
