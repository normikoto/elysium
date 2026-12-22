package dev.biribiri.elysium.graph.internal;

import dev.biribiri.elysium.actor.ActorSql;

/**
 * SQL shared by the graph's repositories and {@link dev.biribiri.elysium.graph.HiddenAccounts}, so that a server block
 * matches, and a block or mute expires, the same way everywhere.
 */
public final class GraphSql {

    private GraphSql() {
    }

    /**
     * Whether a block or mute hasn't expired. An expired one stays in its table until a job removes it, so every query for
     * what's in effect needs this.
     *
     * @param alias the alias of an {@code account_block} or {@code account_mute}
     */
    public static String current(String alias) {
        return "(" + alias + ".expires_at IS NULL OR " + alias + ".expires_at > now())";
    }

    /**
     * Whether an account has blocked a remote actor's server, or one it's a subdomain of, matched as instance domain blocks
     * are. The domain of its verified address counts too, since that's the one the account sees. Local actors are never
     * matched.
     *
     * @param account the blocking account's ID, as SQL
     * @param actor   the alias of a joined {@code actor}
     */
    public static String domainBlocked(String account, String actor) {
        return "(NOT " + actor + ".is_local AND EXISTS (SELECT 1 FROM account_domain_block hd WHERE hd.account_id = "
                + account + " AND (" + ActorSql.domainCovers("hd.domain", actor + ".domain") + " OR "
                + ActorSql.domainCovers("hd.domain", "split_part(" + actor + ".webfinger, '@', 2)") + ")))";
    }
}
