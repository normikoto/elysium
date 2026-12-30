package dev.biribiri.elysium.auth;

/**
 * SQL conditions on local accounts' roles, for other modules to filter what only some roles see in their own queries,
 * before paging or counting. They're read each time, as permissions are checked for each request, so that changing a role
 * applies straight away.
 */
public final class RoleSql {

    private RoleSql() {
    }

    /**
     * Whether the viewer has a permission. It reads the {@code :viewer} parameter, which the caller binds to a local
     * account.
     */
    public static String viewerCan(Permission permission) {
        return "EXISTS (SELECT 1 FROM account_credential ac WHERE ac.actor_id = :viewer AND " + can("ac", permission) + ")";
    }

    /**
     * Whether a row of {@code account_credential} is a staff account, one with any permission.
     *
     * @param credential the alias of {@code account_credential} in the query
     */
    public static String isStaff(String credential) {
        return roleMatches(credential, "cardinality(ar.permissions) > 0");
    }

    /**
     * Whether a row of {@code account_credential} has a permission.
     *
     * @param credential the alias of {@code account_credential} in the query
     */
    public static String can(String credential, Permission permission) {
        // Permission names are constants, so quoting them here can't inject anything.
        return roleMatches(credential, "'" + permission.name() + "' = ANY (ar.permissions)");
    }

    /**
     * An admin's permissions aren't stored, since it always has all of them, including ones added since.
     */
    private static String roleMatches(String credential, String condition) {
        return "EXISTS (SELECT 1 FROM account_role ar WHERE ar.id = " + credential + ".role_id AND (ar.id = '"
                + Role.ADMIN_ID + "' OR " + condition + "))";
    }
}
