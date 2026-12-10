package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.moderation.DomainAllow;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The servers admins let this one federate with in allowlist mode, one allow at most for each domain, and whether the
 * mode is on. An allow on a domain covers its subdomains.
 */
@Repository
public class DomainAllowRepository {

    private static final String COLUMNS = "id, domain, created_at";

    private static final RowMapper<DomainAllow> MAPPER = (rs, row) -> new DomainAllow(
            rs.getObject("id", UUID.class),
            rs.getString("domain"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcClient jdbc;

    DomainAllowRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return whether it was saved, which it isn't if the domain is already allowed
     */
    public boolean insert(DomainAllow allow) {
        return jdbc.sql("""
                        INSERT INTO domain_allow (id, domain, created_at)
                        VALUES (:id, :domain, :createdAt)
                        ON CONFLICT (domain) DO NOTHING
                        """)
                .param("id", allow.id())
                .param("domain", allow.domain())
                .param("createdAt", allow.createdAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    public Optional<DomainAllow> findByDomain(String domain) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM domain_allow WHERE domain = :domain")
                .param("domain", domain)
                .query(MAPPER)
                .optional();
    }

    public Optional<DomainAllow> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM domain_allow WHERE id = :id")
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    /**
     * @return the allow that was removed, if there was one
     */
    public Optional<DomainAllow> deleteReturning(UUID id) {
        return jdbc.sql("DELETE FROM domain_allow WHERE id = :id RETURNING " + COLUMNS)
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    public List<DomainAllow> findPage(IdPage page) {
        var sql = new StringBuilder("SELECT " + COLUMNS + " FROM domain_allow WHERE TRUE");
        var parameters = new HashMap<String, Object>();
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return page.newestFirst(jdbc.sql(sql.toString()).params(parameters).query(MAPPER).list());
    }

    /**
     * @return those of these domains that are allowed
     */
    public Set<String> findAllowed(Collection<String> domains) {
        return new HashSet<>(jdbc.sql("SELECT domain FROM domain_allow WHERE domain = ANY(:domains)")
                .param("domains", domains.toArray(String[]::new))
                .query((rs, _) -> rs.getString(1))
                .list());
    }

    public boolean modeEnabled() {
        return jdbc.sql("SELECT enabled FROM allowlist_mode").query(Boolean.class).single();
    }

    /**
     * @return whether the mode was on before, read under a lock so that two changes at once can tell which one turned it on
     */
    public boolean setModeEnabled(boolean enabled) {
        var before = jdbc.sql("SELECT enabled FROM allowlist_mode FOR UPDATE").query(Boolean.class).single();
        jdbc.sql("UPDATE allowlist_mode SET enabled = :enabled, updated_at = clock_timestamp()")
                .param("enabled", enabled)
                .update();
        return before;
    }
}
