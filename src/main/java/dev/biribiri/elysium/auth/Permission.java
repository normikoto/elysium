package dev.biribiri.elysium.auth;

/**
 * What a role lets its accounts do on this server. Access checks name a permission, never a role, so that what each role
 * can do is up to the admins who define it. They're stored by name, so renaming one needs a migration. The names follow Mastodon's role permissions.
 */
public enum Permission {
    /** Reports, and finding and removing statuses. */
    MANAGE_REPORTS,
    /**
     * Suspending, limiting, disabling, sensitizing, and warning accounts, deciding on their appeals, rejecting their media,
     * and answering sign-ups.
     */
    MANAGE_USERS,
    /** Permanently deleting local accounts. */
    DELETE_USER_DATA,
    /** Trending tags, links, and statuses. */
    MANAGE_TAXONOMIES,
    /** Domain blocks and allows, and the servers in the bubble timeline. */
    MANAGE_FEDERATION,
    /** Blocks on IP addresses. */
    MANAGE_BLOCKS,
    MANAGE_INVITES,
    MANAGE_RULES,
    MANAGE_ANNOUNCEMENTS,
    /** The server's name, description, icon, and background. */
    MANAGE_SETTINGS,
    MANAGE_CUSTOM_EMOJIS,
    /** The counts of accounts, statuses, and servers in the admin API. */
    VIEW_DASHBOARD,
    /** The background job pages. */
    VIEW_DEVOPS,
    /** Defining, giving, and taking away roles that rank below one's own. */
    MANAGE_ROLES
}
