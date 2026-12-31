package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.RoleBadges;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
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
    public Map<UUID, Role> shownAmong(Collection<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        var shown = new HashMap<UUID, Role>();
        jdbc.sql("""
                        SELECT c.actor_id, %s
                        FROM account_credential c JOIN account_role r ON r.id = c.role_id
                        WHERE r.badge AND c.show_role AND c.actor_id IN (:ids)
                        """.formatted(RoleRows.COLUMNS))
                .param("ids", accountIds)
                .query((rs, rowNum) -> shown.put(rs.getObject("actor_id", UUID.class), RoleRows.read(rs)))
                .list();
        return Map.copyOf(shown);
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
