package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.ActorSql;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The remote followers that a local followers-only status or boost was sent to, so that its {@code Delete} or {@code
 * Undo} still reaches them after they unfollow, and so that anyone on their servers can vote in a followers-only poll.
 * Those sent before this was recorded have none.
 */
@Repository
public class FollowersOnlyRecipientRepository {

    private final JdbcClient jdbc;

    FollowersOnlyRecipientRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID statusId, UUID authorId, Collection<UUID> actorIds) {
        if (actorIds.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO followers_only_recipient (status_id, author_id, actor_id)
                        SELECT :statusId, :authorId, unnest(CAST(:actorIds AS uuid[]))
                        ON CONFLICT DO NOTHING
                        """)
                .param("statusId", statusId)
                .param("authorId", authorId)
                .param("actorIds", ids(actorIds))
                .update();
    }

    public List<URI> inboxes(UUID statusId, Collection<UUID> others, @Nullable Collection<UUID> onlyThese) {
        var sql = """
                SELECT DISTINCT COALESCE(a.shared_inbox_uri, a.inbox_uri)
                FROM actor a
                WHERE (a.id IN (SELECT actor_id FROM followers_only_recipient WHERE status_id = :statusId)
                       OR a.id = ANY (CAST(:others AS uuid[])))
                  AND NOT a.is_local AND %s
                """.formatted(ActorSql.active("a"));
        if (onlyThese == null) {
            return jdbc.sql(sql)
                    .param("statusId", statusId)
                    .param("others", ids(others))
                    .query((rs, _) -> URI.create(rs.getString(1)))
                    .list();
        }
        return jdbc.sql(sql + " AND a.id = ANY (CAST(:onlyThese AS uuid[]))")
                .param("statusId", statusId)
                .param("others", ids(others))
                .param("onlyThese", ids(onlyThese))
                .query((rs, _) -> URI.create(rs.getString(1)))
                .list();
    }

    public boolean wasSent(UUID statusId, UUID actorId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM followers_only_recipient WHERE status_id = :statusId AND actor_id = :actorId
                        )
                        """)
                .param("statusId", statusId)
                .param("actorId", actorId)
                .query(Boolean.class)
                .single();
    }

    public boolean wasSentToDomain(UUID statusId, String domain) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM followers_only_recipient r JOIN actor a ON a.id = r.actor_id
                            WHERE r.status_id = :statusId AND a.domain = :domain
                        )
                        """)
                .param("statusId", statusId)
                .param("domain", domain)
                .query(Boolean.class)
                .single();
    }

    public void forget(UUID statusId) {
        jdbc.sql("DELETE FROM followers_only_recipient WHERE status_id = :statusId").param("statusId", statusId).update();
    }

    public void removeForActor(UUID actorId) {
        jdbc.sql("DELETE FROM followers_only_recipient WHERE author_id = :actorId OR actor_id = :actorId")
                .param("actorId", actorId)
                .update();
    }

    public void removeForDomain(String domain) {
        jdbc.sql("""
                        DELETE FROM followers_only_recipient
                        WHERE actor_id IN (SELECT id FROM actor WHERE %s AND NOT is_local)
                        """.formatted(ActorSql.onDomain("actor", "domain")))
                .param("domain", domain)
                .update();
    }

    private static String[] ids(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).toArray(String[]::new);
    }
}
