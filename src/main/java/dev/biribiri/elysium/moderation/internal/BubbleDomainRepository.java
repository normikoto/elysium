package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.moderation.BubbleDomain;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * The servers in this one's bubble, each domain once.
 */
@Repository
public class BubbleDomainRepository {

    private final JdbcClient jdbc;

    BubbleDomainRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Does nothing if the domain is already there.
     */
    public void insert(BubbleDomain domain) {
        jdbc.sql("""
                        INSERT INTO bubble_domain (id, domain, created_at)
                        VALUES (:id, :domain, :createdAt)
                        ON CONFLICT (domain) DO NOTHING
                        """)
                .param("id", domain.id())
                .param("domain", domain.domain())
                .param("createdAt", domain.createdAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    public List<BubbleDomain> findAll() {
        return jdbc.sql("SELECT id, domain, created_at FROM bubble_domain ORDER BY domain")
                .query((rs, _) -> new BubbleDomain(
                        rs.getObject("id", UUID.class),
                        rs.getString("domain"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    public void delete(UUID id) {
        jdbc.sql("DELETE FROM bubble_domain WHERE id = :id").param("id", id).update();
    }
}
