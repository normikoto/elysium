package dev.biribiri.elysium.actor;

/**
 * Which accounts belong to another server, for the admin API's counts. An account does if its actor, or its verified
 * address, is on the domain, as with domain blocks. This server's own accounts never do.
 *
 * @param domain            in lowercase, as actors have it
 * @param includeSubdomains whether accounts on the domain's subdomains count too
 */
public record ServerAccounts(String domain, boolean includeSubdomains) {

    /**
     * SQL for whether an actor is one of them, which reads {@link #domain} from {@code :domain}.
     *
     * @param actor the actor's alias
     */
    public String matches(String actor) {
        var onDomain = ActorSql.onDomain(actor, "domain");
        // Matching subdomains ignores the port that an actor's domain can have, so on its own it misses a domain given with one.
        return "(NOT " + actor + ".is_local AND " + (includeSubdomains
                ? "(" + onDomain + " OR " + ActorSql.actorCovered("CAST(:domain AS text)", actor) + ")"
                : onDomain) + ")";
    }
}
