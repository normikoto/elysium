package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.RoleBadges;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps the choice beside the role in {@code account_credential}, so that it's removed with the account's password.
 */
@Service
class RoleBadgeSettings implements RoleBadges {

    private final JdbcClient jdbc;

    RoleBadgeSettings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<UUID> shownAmong(Collection<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("""
                        SELECT actor_id FROM account_credential
                        WHERE role = 'ADMIN' AND show_role AND actor_id IN (:ids)
                        """)
                .param("ids", accountIds)
                .query(UUID.class)
                .list());
    }

    @Override
    public boolean showsRole(UUID accountId) {
        return jdbc.sql("SELECT show_role FROM account_credential WHERE actor_id = :actorId")
                .param("actorId", accountId)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    @Override
    public void setShowsRole(UUID accountId, boolean show) {
        jdbc.sql("UPDATE account_credential SET show_role = :show, updated_at = now() WHERE actor_id = :actorId")
                .param("show", show)
                .param("actorId", accountId)
                .update();
    }
}
