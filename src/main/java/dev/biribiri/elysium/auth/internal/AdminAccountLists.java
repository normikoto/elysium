package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.auth.AdminAccountFilter;
import dev.biribiri.elysium.auth.AdminAccountSearch;
import dev.biribiri.elysium.auth.PendingAccount;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.RoleSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * The server's {@link AdminAccountSearch}. Pending sign-ups are in their own table, so {@link SignUps} lists them.
 */
@Service
class AdminAccountLists implements AdminAccountSearch {

    private final JdbcClient jdbc;
    private final SignUps signUps;

    AdminAccountLists(JdbcClient jdbc, SignUps signUps) {
        this.jdbc = jdbc;
        this.signUps = signUps;
    }

    @Override
    public List<UUID> accounts(AdminAccountFilter filter, IdPage page) {
        if (filter.status() == AdminAccountFilter.Status.PENDING) {
            return List.of();
        }
        // Remote accounts have no credentials, so their role and email address are null.
        var sql = new StringBuilder("""
                SELECT a.id FROM actor a
                LEFT JOIN account_credential c ON c.actor_id = a.id
                WHERE a.deleted_at IS NULL""");
        var parameters = new HashMap<String, Object>();
        if (filter.local() != null) {
            sql.append(filter.local() ? " AND a.is_local" : " AND NOT a.is_local");
        }
        sql.append(switch (filter.status()) {
            case ANY, PENDING -> "";
            case ACTIVE -> " AND " + ActorSql.active("a") + " AND c.disabled_at IS NULL AND NOT " + ActorSql.limited("a");
            case DISABLED -> " AND c.disabled_at IS NOT NULL";
            case SENSITIZED -> " AND a.sensitized_at IS NOT NULL";
            case SILENCED -> " AND " + ActorSql.limited("a");
            case SUSPENDED -> " AND a.suspended_at IS NOT NULL";
        });
        if (filter.staffOnly()) {
            sql.append(" AND ").append(RoleSql.isStaff("c"));
        }
        if (!filter.roleIds().isEmpty()) {
            sql.append(" AND a.is_local AND COALESCE(c.role_id, '" + Role.USER_ID + "') IN (:roles)");
            parameters.put("roles", filter.roleIds());
        }
        if (filter.usernamePrefix() != null) {
            sql.append(" AND ").append(ActorSql.usernameStartsWith("a", "prefix"));
            parameters.put("prefix", ActorSql.usernamePrefixPattern(filter.usernamePrefix()));
        }
        if (filter.displayName() != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM profile p WHERE p.actor_id = a.id AND strpos(lower(p.display_name), "
                    + ":displayName) > 0)");
            parameters.put("displayName", filter.displayName().toLowerCase(Locale.ROOT));
        }
        if (filter.domain() != null) {
            sql.append(" AND lower(a.domain) = :domain");
            parameters.put("domain", filter.domain().toLowerCase(Locale.ROOT));
        }
        if (filter.email() != null) {
            sql.append(" AND lower(c.email) = :email");
            parameters.put("email", filter.email().toLowerCase(Locale.ROOT));
        }
        sql.append(page.cursors("a.id", parameters)).append(page.orderAndLimit("a.id", parameters));
        return page.newestFirst(List.copyOf(jdbc.sql(sql.toString()).params(parameters).query(UUID.class).list()));
    }

    @Override
    public List<PendingAccount> pending(AdminAccountFilter filter, IdPage page) {
        if (filter.status() != AdminAccountFilter.Status.PENDING || Boolean.FALSE.equals(filter.local())
                || filter.staffOnly() || !filter.roleIds().isEmpty() || filter.domain() != null || filter.displayName() != null) {
            return List.of();
        }
        return signUps.awaitingApproval(filter.usernamePrefix(), filter.email(), page);
    }

    @Override
    public Optional<PendingAccount> pending(UUID id) {
        return signUps.findAwaitingApproval(id);
    }
}
