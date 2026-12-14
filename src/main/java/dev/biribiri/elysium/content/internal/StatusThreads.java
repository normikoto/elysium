package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusThreadsMerged;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Which thread each status is in. A reply can arrive before the status it replies to, so threads are joined by URI,
 * and merged once a status links two of them.
 */
@Repository
public class StatusThreads {
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final StatusRepository statuses;
    private final ThreadMuteRepository mutes;

    StatusThreads(JdbcClient jdbc, ApplicationEventPublisher events, StatusRepository statuses,
                  ThreadMuteRepository mutes) {
        this.mutes = mutes;
        this.jdbc = jdbc;
        this.events = events;
        this.statuses = statuses;
    }

    /** Called while the status ID assignment lock is held, so joining threads cannot race another insertion. */
    public void assign(Status status, @Nullable URI parentUri) {
        // Joining the parent's thread directly keeps an ordinary reply from merging, which every merge's listener pays for.
        var parentThread = parentUri == null ? Optional.<UUID>empty() : threadOf(parentUri);
        alias(status.uri(), parentThread.orElse(status.id()), status.actorId());
        if (parentUri != null) {
            alias(parentUri, threadOf(status.uri()).orElseThrow(), null);
            var pair = jdbc.sql("""
                            SELECT least(a.thread_id, b.thread_id) AS keep, greatest(a.thread_id, b.thread_id) AS remove
                            FROM status_thread_alias a CROSS JOIN status_thread_alias b
                            WHERE a.uri = :uri AND b.uri = :parent
                            """)
                    .param("uri", status.uri().toString()).param("parent", parentUri.toString())
                    .query(Pair.class)
                    .single();
            if (!pair.keep().equals(pair.remove())) {
                jdbc.sql("UPDATE status SET thread_id = :keep WHERE thread_id = :remove")
                        .param("keep", pair.keep()).param("remove", pair.remove()).update();
                jdbc.sql("UPDATE status_thread_alias SET thread_id = :keep WHERE thread_id = :remove")
                        .param("keep", pair.keep()).param("remove", pair.remove()).update();
                mutes.move(pair.remove(), pair.keep());
                events.publishEvent(new StatusThreadsMerged(pair.remove(), pair.keep()));
            }
        }
        jdbc.sql("""
                        UPDATE status SET thread_id = (SELECT thread_id FROM status_thread_alias WHERE uri = :uri)
                        WHERE id = :id
                        """).param("uri", status.uri().toString()).param("id", status.id()).update();
    }

    /**
     * @return the thread of each status that's stored
     */
    public Map<UUID, UUID> findAll(Collection<UUID> statusIds) {
        if (statusIds.isEmpty()) return Map.of();
        return jdbc.sql("SELECT id, thread_id FROM status WHERE id IN (:ids)")
                .param("ids", statusIds)
                .query((rs, _) -> Map.entry(rs.getObject("id", UUID.class), rs.getObject("thread_id", UUID.class)))
                .list().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public boolean isInThreadOf(URI uri, UUID statusId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM status_thread_alias a JOIN status s ON s.thread_id = a.thread_id
                        WHERE a.uri = :uri AND s.id = :id)
                        """)
                .param("uri", uri.toString()).param("id", statusId).query(Boolean.class).single();
    }

    private Optional<UUID> threadOf(URI uri) {
        return jdbc.sql("SELECT thread_id FROM status_thread_alias WHERE uri = :uri")
                .param("uri", uri.toString()).query(UUID.class).optional();
    }

    private void alias(URI uri, UUID threadId, @Nullable UUID authorId) {
        jdbc.sql("""
                        INSERT INTO status_thread_alias (uri, thread_id, actor_id) VALUES (:uri, :thread, :author)
                        ON CONFLICT (uri) DO UPDATE SET actor_id = coalesce(status_thread_alias.actor_id, EXCLUDED.actor_id)
                        """).param("uri", uri.toString()).param("thread", threadId)
                .param("author", authorId, java.sql.Types.OTHER).update();
    }

    @Transactional
    public void removeForActor(UUID actorId) {
        statuses.lockIdAssignment();
        removeOrphans(jdbc.sql("DELETE FROM status_thread_alias WHERE actor_id = :id RETURNING thread_id")
                .param("id", actorId).query((rs, _) -> rs.getObject(1, UUID.class)).list());
    }

    @Transactional
    public void removeForDomain(String domain) {
        statuses.lockIdAssignment();
        removeOrphans(jdbc.sql("""
                        DELETE FROM status_thread_alias t USING actor a
                        WHERE t.actor_id = a.id AND NOT a.is_local AND %s RETURNING t.thread_id
                        """.formatted(ActorSql.onDomain("a", "domain"))).param("domain", domain).query((rs, _) -> rs.getObject(1, UUID.class)).list());
    }

    /**
     * Callers hold the ID assignment lock from before their first statement, so a reply that has just joined one of these
     * threads is committed and visible here, and its parent's alias isn't taken for an orphan.
     */
    private void removeOrphans(List<UUID> threads) {
        if (threads.isEmpty()) return;
        var ids = threads.stream().distinct().map(UUID::toString).toArray(String[]::new);
        jdbc.sql("""
                        DELETE FROM status_thread_alias a WHERE a.thread_id = ANY(CAST(:threads AS uuid[]))
                        AND NOT EXISTS (SELECT 1 FROM status s WHERE s.thread_id = a.thread_id)
                        """).param("threads", ids).update();
        // Mutes have no foreign key on their thread, so a thread that's gone would otherwise keep them for good.
        jdbc.sql("""
                        DELETE FROM status_thread_mute m WHERE m.thread_id = ANY(CAST(:threads AS uuid[]))
                        AND NOT EXISTS (SELECT 1 FROM status_thread_alias a WHERE a.thread_id = m.thread_id)
                        """).param("threads", ids).update();
    }

    private record Pair(UUID keep, UUID remove) {
    }
}
