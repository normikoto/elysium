package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Reads roles from queries that join {@code account_role} as {@code r}.
 */
final class RoleRows {

    static final String COLUMNS = "r.id AS role_id, r.name AS role_name, r.color AS role_color, "
            + "r.position AS role_position, r.badge AS role_badge, r.permissions AS role_permissions";

    private RoleRows() {
    }

    /**
     * @return {@link Role#USER} if a left join found no role
     */
    static Role read(ResultSet rs) throws SQLException {
        var id = rs.getString("role_id");
        if (id == null) {
            return Role.USER;
        }
        var stored = List.of((String[]) rs.getArray("role_permissions").getArray());
        // A stored name that isn't a permission can be from a newer version, before a downgrade.
        var permissions = id.equals(Role.ADMIN_ID)
                ? EnumSet.allOf(Permission.class)
                : Arrays.stream(Permission.values())
                        .filter(permission -> stored.contains(permission.name()))
                        .collect(Collectors.toUnmodifiableSet());
        return new Role(id, rs.getString("role_name"), rs.getString("role_color"), rs.getInt("role_position"),
                rs.getBoolean("role_badge"), permissions);
    }
}
