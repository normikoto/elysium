package dev.biribiri.elysium.auth;

import java.util.Collection;
import java.util.stream.Collectors;

/**
 * SQL conditions on local accounts' roles, for other modules to filter what only some roles see in their own queries,
 * before paging or counting. They're read each time, as permissions are checked for each request, so that changing a role
 * applies straight away. The roles are listed from {@link Role}, so that no query names one.
 */
public final class RoleSql {

    private RoleSql() {
    }

    /**
     * Whether the viewer has a permission. It reads the {@code :viewer} parameter, which the caller binds to a local
     * account.
     */
    public static String viewerCan(Permission permission) {
        return "EXISTS (SELECT 1 FROM account_credential ac WHERE ac.actor_id = :viewer AND ac.role IN ("
                + names(Role.withPermission(permission)) + "))";
    }

    /**
     * Whether a row of {@code account_credential} is a staff account, one with any permission.
     *
     * @param credential the alias of {@code account_credential} in the query
     */
    public static String isStaff(String credential) {
        return credential + ".role IN (" + names(Role.staff()) + ")";
    }

    /**
     * Whether a row of {@code account_credential} has a permission.
     *
     * @param credential the alias of {@code account_credential} in the query
     */
    public static String can(String credential, Permission permission) {
        return credential + ".role IN (" + names(Role.withPermission(permission)) + ")";
    }

    private static String names(Collection<Role> roles) {
        // Role names are constants, so quoting them here can't inject anything.
        return roles.stream().map(role -> "'" + role.name() + "'").collect(Collectors.joining(", "));
    }
}
