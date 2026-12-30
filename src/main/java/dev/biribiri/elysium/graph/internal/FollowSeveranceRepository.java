package dev.biribiri.elysium.graph.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.graph.FollowSeverance;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What local accounts lost when a block or a suspension ended their follows.
 */
@Repository
public class FollowSeveranceRepository {

    private final JdbcClient jdbc;

    FollowSeveranceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Deletes all follows to and from some remote actors, and adds what each local account lost to its row for this cause
     * and target that hasn't been announced. It's one statement, since what a delete removed can't be counted again if
     * recording it then failed.
     */
    public void sever(Collection<UUID> remoteActorIds, FollowSeverance.Cause cause, String targetName) {
        // In order of account, so that two cleanups running at once don't deadlock on each other's rows.
        jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM follow WHERE follower_id IN (:ids) OR followed_id IN (:ids)
                            RETURNING follower_id, followed_id, state
                        ), lost AS (
                            SELECT followed_id AS account_id, 1 AS followers, 0 AS following FROM removed
                            WHERE state = 'accepted' AND follower_id IN (:ids)
                            UNION ALL
                            SELECT follower_id, 0, 1 FROM removed WHERE state = 'accepted' AND followed_id IN (:ids)
                        )
                        INSERT INTO follow_severance (id, account_id, cause, target_name, followers_count, following_count)
                        SELECT gen_random_uuid(), a.id, :cause, :target, sum(lost.followers), sum(lost.following)
                        FROM lost JOIN actor a ON a.id = lost.account_id
                        WHERE a.is_local AND a.deleted_at IS NULL
                        GROUP BY a.id ORDER BY a.id
                        ON CONFLICT (account_id, cause, target_name) WHERE NOT announced DO UPDATE
                        SET followers_count = follow_severance.followers_count + EXCLUDED.followers_count,
                            following_count = follow_severance.following_count + EXCLUDED.following_count
                        """)
                .param("ids", remoteActorIds)
                .param("cause", cause.value())
                .param("target", targetName)
                .update();
    }

    /**
     * @return the ID of the new row
     */
    public UUID insertAnnounced(UUID accountId, FollowSeverance.Cause cause, String targetName, int followers) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO follow_severance
                            (id, account_id, cause, target_name, followers_count, following_count, announced)
                        VALUES (:id, :account, :cause, :target, :followers, 0, TRUE)
                        """)
                .param("id", id)
                .param("account", accountId)
                .param("cause", cause.value())
                .param("target", targetName)
                .param("followers", followers)
                .update();
        return id;
    }

    /**
     * @return the domain of the broadest block that suspends this domain, or empty if none does
     */
    public Optional<String> findBlockCovering(String domain) {
        return jdbc.sql("SELECT " + ActorSql.suspendingDomain("CAST(:domain AS text)"))
                .param("domain", domain)
                .query((rs, _) -> Optional.ofNullable(rs.getString(1)))
                .single();
    }

    /**
     * Lists what hasn't been announced. What an account lost to a domain block is left out while the block stands and the
     * account still has follows it covers: another cleanup is removing those, and announces the total once it's done.
     */
    public List<Waiting> findWaiting(FollowSeverance.Cause cause) {
        return jdbc.sql("""
                        SELECT fs.id, fs.account_id FROM follow_severance fs
                        WHERE fs.cause = :cause AND NOT fs.announced
                          AND (fs.cause <> :domainBlock OR %s IS NULL OR NOT EXISTS (
                              SELECT 1 FROM follow f
                              JOIN actor r ON r.id = CASE WHEN f.follower_id = fs.account_id THEN f.followed_id ELSE f.follower_id END
                              WHERE (f.follower_id = fs.account_id OR f.followed_id = fs.account_id)
                                AND f.state = 'accepted' AND NOT r.is_local AND %s))
                        """.formatted(ActorSql.suspendingDomain("fs.target_name"), ActorSql.actorCovered("fs.target_name", "r")))
                .param("cause", cause.value())
                .param("domainBlock", FollowSeverance.Cause.DOMAIN_BLOCK.value())
                .query((rs, _) -> new Waiting(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class)))
                .list();
    }

    /**
     * @return whether this marked it, which it didn't if another run already had
     */
    public boolean markAnnounced(UUID id) {
        return jdbc.sql("UPDATE follow_severance SET announced = TRUE WHERE id = :id AND NOT announced")
                .param("id", id)
                .update() > 0;
    }

    public List<FollowSeverance> findAll(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT * FROM follow_severance WHERE id IN (:ids)")
                .param("ids", ids)
                .query((rs, _) -> new FollowSeverance(rs.getObject("id", UUID.class),
                        FollowSeverance.Cause.fromValue(rs.getString("cause")), rs.getString("target_name"),
                        rs.getInt("followers_count"), rs.getInt("following_count"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    public void deleteForAccount(UUID accountId) {
        jdbc.sql("DELETE FROM follow_severance WHERE account_id = :id").param("id", accountId).update();
    }

    public record Waiting(UUID id, UUID accountId) {
    }
}
