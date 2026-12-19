package dev.biribiri.elysium.auth;

import java.util.UUID;

/**
 * Local accounts' roles, for pages and responses in other modules that depend on them, such as links to the admin pages.
 * It's read each time, as access is checked for each request, so that someone who's lost a role stops seeing what it gave.
 */
public interface Staff {

    /**
     * @return the account's role, or {@link Role#USER} for an account without a password, which is where roles are stored
     */
    Role roleOf(UUID accountId);

    default boolean can(UUID accountId, Permission permission) {
        return roleOf(accountId).can(permission);
    }
}
