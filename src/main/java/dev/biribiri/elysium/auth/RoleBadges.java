package dev.biribiri.elysium.auth;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Whether local accounts show their role as a badge on their profile. Each user chooses it, and it's off until they do.
 * The role has to allow it too. The choice is kept for anyone, and shows a badge only while the account has such a role.
 */
public interface RoleBadges {

    /**
     * @return the roles of those of these accounts whose role allows a badge and that have chosen to show it
     */
    Map<UUID, Role> shownAmong(Collection<UUID> accountIds);

    /**
     * @return what the user chose, whatever their role is, or false for an account without a password
     */
    boolean showsRole(UUID accountId);

    /**
     * Does nothing for an account without a password, which is where the role is stored.
     */
    void setShowsRole(UUID accountId, boolean show);
}
