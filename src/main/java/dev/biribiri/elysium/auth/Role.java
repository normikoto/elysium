package dev.biribiri.elysium.auth;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The built-in roles a local account can have, which is stored as its name in {@code account_credential.role}. Code
 * outside this enum checks a {@link Permission} rather than which role an account has.
 */
public enum Role {
    USER(0, EnumSet.noneOf(Permission.class)),
    MODERATOR(10, EnumSet.of(Permission.MANAGE_REPORTS, Permission.MANAGE_USERS, Permission.MANAGE_TAXONOMIES,
            Permission.VIEW_DASHBOARD)),
    ADMIN(100, EnumSet.allOf(Permission.class));

    private final int position;
    // Set.copyOf makes it unmodifiable, which Error Prone can't tell from the type without Guava's ImmutableSet.
    @SuppressWarnings("ImmutableEnumChecker")
    private final Set<Permission> permissions;

    Role(int position, Set<Permission> permissions) {
        this.position = position;
        this.permissions = Set.copyOf(permissions);
    }

    /**
     * Where the role ranks, as on Mastodon: higher ones can act on accounts with lower ones.
     */
    public int position() {
        return position;
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public boolean can(Permission permission) {
        return permissions.contains(permission);
    }

    /**
     * Whether the role has any permission, which is what makes the admin pages and admin scopes available to it.
     */
    public boolean isStaff() {
        return !permissions.isEmpty();
    }

    /**
     * Whether an account with this role may act on one with the other, such as by suspending it. One that can manage roles
     * may also act on its own rank, since it could give itself any role anyway, so that admins can act on each other.
     */
    public boolean outranks(Role other) {
        return position > other.position || (position == other.position && can(Permission.MANAGE_ROLES));
    }

    public static List<Role> withPermission(Permission permission) {
        return Arrays.stream(values()).filter(role -> role.can(permission)).toList();
    }

    public static List<Role> staff() {
        return Arrays.stream(values()).filter(Role::isStaff).toList();
    }
}
