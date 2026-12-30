package dev.biribiri.elysium.actor;

import java.util.Locale;

/**
 * SQL conditions on a joined {@code actor}, for other modules' queries, so that they all agree on which actors are active,
 * which servers are blocked, and which usernames a search matches. Each takes the actor's alias.
 *
 * <p>The conditions about blocked servers read {@code domain_block}, which {@code moderation} owns and decides. They're
 * here because modules that {@code moderation} depends on, such as {@code content}, need them too, and this is the one
 * copy that SQL outside {@code moderation} uses. A block suspends a server, limits it, or only does what its other settings
 * say, such as rejecting media, so each one says which blocks count.
 *
 * <p>They read {@code domain_allow} and {@code allowlist_mode} for the same reason: while allowlist mode is on, a server
 * that no allow covers counts as suspended. {@code bubble_domain} is {@code moderation}'s too, and is only about which
 * servers the bubble timeline lists.
 */
public final class ActorSql {

    private ActorSql() {
    }

    /**
     * Whether the actor is neither suspended nor deleted.
     */
    public static String active(String actor) {
        return actor + ".suspended_at IS NULL AND " + actor + ".deleted_at IS NULL";
    }

    /**
     * Whether a local account used the server on any of some days, for counting active accounts by what other modules
     * know about them.
     *
     * @param from a parameter or expression for the first day, which shouldn't be before
     *             {@link ActiveAccounts#firstDayCounted}
     * @param to   the same for the last day
     */
    public static String usedBetween(String actor, String from, String to) {
        return "EXISTS (SELECT 1 FROM account_use_day ud WHERE ud.actor_id = " + actor + ".id AND ud.day BETWEEN "
                + from + " AND " + to + ")";
    }

    /**
     * Whether the actor's username, or the one in its verified address, starts with a prefix, ignoring case, so that every
     * search by username agrees.
     *
     * @param parameter the name of a parameter holding {@link #usernamePrefixPattern}, without its colon
     */
    public static String usernameStartsWith(String actor, String parameter) {
        var like = " LIKE :" + parameter + " ESCAPE '\\'";
        return "(lower(" + actor + ".username)" + like + " OR lower(split_part(" + actor + ".webfinger, '@', 1))" + like
                + ")";
    }

    /**
     * @return the pattern {@link #usernameStartsWith} matches against
     */
    public static String usernamePrefixPattern(String prefix) {
        var escaped = prefix.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return escaped + "%";
    }

    /**
     * The domain of a remote actor's verified address, in lowercase, or null if it has none. Instance domain blocks match
     * it as well as the actor's own domain, as Mastodon's do, since it's the one people see and the actor's server can't
     * claim it without that domain's agreement.
     */
    public static String addressDomain(String actor) {
        return "lower(split_part(" + actor + ".webfinger, '@', 2))";
    }

    /**
     * Whether a remote actor's own domain, or its address's domain, is exactly a domain from
     * {@link ActorService#remoteDomains}, for removing what a domain block covers.
     *
     * @param parameter the name of a parameter holding the domain, without its colon
     */
    public static String onDomain(String actor, String parameter) {
        return "(" + actor + ".domain = :" + parameter + " OR " + addressDomain(actor) + " = :" + parameter + ")";
    }

    /**
     * Whether a domain as blocks have it covers a remote actor's own domain or its address's domain, as
     * {@link #domainCovers} matches each.
     */
    public static String actorCovered(String blockDomain, String actor) {
        return "(" + domainCovers(blockDomain, actor + ".domain") + " OR "
                + domainCovers(blockDomain, addressDomain(actor)) + ")";
    }

    /**
     * Whether the actor is local, or no suspension covers its server or its address's domain, and allowlist mode allows
     * both. A block that limits a server, or only rejects its media, doesn't count.
     */
    public static String serverNotSuspended(String actor) {
        return "(" + actor + ".is_local OR (" + domainNotSuspended(actor + ".domain") + " AND "
                + domainNotSuspended(addressDomain(actor)) + "))";
    }

    /**
     * Whether no block that suspends covers a remote domain, and allowlist mode is off or an allow covers it, for a query
     * that has domains without their actors. A null domain is neither suspended nor cut off.
     *
     * @param domainColumn a column holding a domain as actors have it, which can have a port
     */
    public static String domainNotSuspended(String domainColumn) {
        return "(NOT EXISTS (SELECT 1 FROM domain_block sb WHERE sb.severity = 'suspend' AND "
                + domainCovers("sb.domain", domainColumn) + ") AND (" + domainColumn + " IS NULL"
                + " OR NOT (SELECT am.enabled FROM allowlist_mode am)"
                + " OR EXISTS (SELECT 1 FROM domain_allow da WHERE " + domainCovers("da.domain", domainColumn) + ")))";
    }

    /**
     * The domain of the broadest block that suspends a remote domain, or null if none does, for saying which block it was.
     * Allowlist mode doesn't count, since it has no block to name.
     *
     * @param domainColumn a column or parameter holding a domain as actors have it, which can have a port
     */
    public static String suspendingDomain(String domainColumn) {
        return "(SELECT sb.domain FROM domain_block sb WHERE sb.severity = 'suspend' AND "
                + domainCovers("sb.domain", domainColumn) + " ORDER BY length(sb.domain) LIMIT 1)";
    }

    /**
     * Whether the actor is limited, by an admin or by a block that limits its server or its address's domain, so that it's
     * hidden from whoever doesn't follow it. Each place that hides it decides whether a viewer's follow counts.
     */
    public static String limited(String actor) {
        return "(" + actor + ".limited_at IS NOT NULL OR (NOT " + actor + ".is_local AND ("
                + domainLimited(actor + ".domain") + " OR " + domainLimited(addressDomain(actor)) + ")))";
    }

    private static String domainLimited(String domainColumn) {
        return "EXISTS (SELECT 1 FROM domain_block lb WHERE lb.severity = 'silence' AND "
                + domainCovers("lb.domain", domainColumn) + ")";
    }

    /**
     * Whether a block that rejects media, or suspends, covers a remote actor's own domain or its address's domain.
     */
    public static String actorMediaRejected(String actor) {
        return "(" + mediaRejected(actor + ".domain") + " OR " + mediaRejected(addressDomain(actor)) + ")";
    }

    /**
     * Whether a block that rejects media, or suspends, covers the domain.
     *
     * @param domainColumn a column holding a domain as actors have it, which can have a port
     */
    public static String mediaRejected(String domainColumn) {
        return "EXISTS (SELECT 1 FROM domain_block mb WHERE (mb.severity = 'suspend' OR mb.reject_media) AND "
                + domainCovers("mb.domain", domainColumn) + ")";
    }

    /**
     * Whether a domain as blocks have it covers a domain as actors and emoji have it: its subdomains too, and whatever the
     * port. Instance domain blocks and an account's own server blocks both match this way.
     *
     * @param blockDomain  a column or parameter holding a domain as blocks have it
     * @param domainColumn a column holding a domain as actors have it, which can have a port
     */
    public static String domainCovers(String blockDomain, String domainColumn) {
        var host = withoutPort(domainColumn);
        return "(" + host + " = " + blockDomain + " OR right(" + host + ", length(" + blockDomain + ") + 1) = '.' || "
                + blockDomain + ")";
    }

    /**
     * Whether the bubble timeline lists the actor's statuses: it's local, or its own domain or its address's domain is in
     * the bubble. Only the same domain counts, whatever the port, and not its subdomains, as on Akkoma.
     */
    public static String inBubble(String actor) {
        return "(" + actor + ".is_local OR EXISTS (SELECT 1 FROM bubble_domain bd WHERE bd.domain IN ("
                + withoutPort(actor + ".domain") + ", " + withoutPort(addressDomain(actor)) + ")))";
    }

    private static String withoutPort(String domainColumn) {
        return "regexp_replace(" + domainColumn + ", ':[0-9]+$', '')";
    }
}
