package dev.biribiri.elysium.auth;

import java.util.Set;

/**
 * A role a local account can have. Admins define their own beside the built-in Admin and Moderator, which they can also
 * change, Admin's color only. Code checks a {@link Permission} rather than which role an account has.
 *
 * @param id          {@link #ADMIN_ID}, {@link #MODERATOR_ID}, {@link #USER_ID}, or a custom role's UUID
 * @param color       such as {@code #1f6feb}, or empty for none
 * @param position    where the role ranks, as on Mastodon: higher ones can act on accounts with lower ones
 * @param badge       whether accounts can show the role on their profile, if they also choose to
 * @param permissions every permission, for an admin
 */
public record Role(String id, String name, String color, int position, boolean badge, Set<Permission> permissions) {

    public static final String ADMIN_ID = "admin";
    public static final String MODERATOR_ID = "moderator";
    public static final String USER_ID = "user";

    /**
     * What an account without a role has. It isn't stored, and can't be changed.
     */
    public static final Role USER = new Role(USER_ID, "User", "", 0, false, Set.of());

    public Role {
        permissions = Set.copyOf(permissions);
    }

    public boolean can(Permission permission) {
        return permissions.contains(permission);
    }

    public boolean isAdmin() {
        return id.equals(ADMIN_ID);
    }

    /**
     * Whether this is the role of an account that wasn't given one.
     */
    public boolean isUser() {
        return id.equals(USER_ID);
    }

    /**
     * Whether the role has any permission, which is what makes the admin pages and admin scopes available to it.
     */
    public boolean isStaff() {
        return !permissions.isEmpty();
    }

    /**
     * Whether an account with this role may act on one with the other, such as by suspending it. Admins may also act on each
     * other, since nobody ranks above them.
     */
    public boolean outranks(Role other) {
        return position > other.position || (isAdmin() && other.isAdmin());
    }
}
