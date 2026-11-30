package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.content.AttachmentProperties;
import dev.biribiri.elysium.content.AttachmentType;
import dev.biribiri.elysium.content.Focus;
import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.RemoteMediaSource;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Every statement that removes a reference to a file adds the file's name to {@code media_file_deletion} in the same
 * statement, so a file is only ever removed once nothing refers to it.
 */
@Repository
public class MediaAttachmentRepository {

    private static final String COLUMNS = """
            id, account_id, status_id, type, file_name, preview_name, content_type, file_size, width, height,
            preview_width, preview_height, description, focus_x, focus_y, blurhash, remote_url, rejected, created_at,
            remote_url IS NOT NULL AND file_name IS NULL AND cached_at IS NOT NULL AS given_up""";

    /**
     * Turns the rows a statement returns into names to remove. It's appended to a CTE named {@code removed} that returns
     * {@code file_name} and {@code preview_name}.
     */
    private static final String QUEUE_REMOVED_FILES = """
            INSERT INTO media_file_deletion (name)
            SELECT name FROM removed, LATERAL (VALUES (removed.file_name), (removed.preview_name)) AS files (name)
            WHERE name IS NOT NULL
            ON CONFLICT DO NOTHING""";

    private static final int BATCH_SIZE = 1000;

    private final RowMapper<MediaAttachment> mapper = this::map;

    private final JdbcClient jdbc;
    private final boolean remoteCopies;

    MediaAttachmentRepository(JdbcClient jdbc, AttachmentProperties properties) {
        this.jdbc = jdbc;
        this.remoteCopies = properties.remoteCacheEnabled();
    }

    /**
     * @param removableAfter when it's removed if it hasn't been attached to a status
     */
    public void insert(MediaAttachment attachment, @Nullable Instant removableAfter) {
        insert(attachment, removableAfter, 0);
    }

    /**
     * @param position where it comes among its status's attachments
     */
    public void insert(MediaAttachment attachment, @Nullable Instant removableAfter, int position) {
        jdbc.sql("""
                        INSERT INTO media_attachment (id, account_id, status_id, position, type, file_name, preview_name,
                            content_type, file_size, width, height, preview_width, preview_height, description, focus_x,
                            focus_y, blurhash, remote_url, rejected, removable_after, created_at)
                        VALUES (:id, :accountId, :statusId, :position, :type, :fileName, :previewName, :contentType,
                            :fileSize, :width, :height, :previewWidth, :previewHeight, :description, :focusX, :focusY,
                            :blurhash, :remoteUrl, :rejected, :removableAfter, :createdAt)
                        """)
                .param("id", attachment.id())
                .param("position", position)
                .param("accountId", attachment.accountId())
                .param("statusId", attachment.statusId())
                .param("type", attachment.type().value())
                .param("fileName", attachment.fileName())
                .param("previewName", attachment.previewName())
                .param("contentType", attachment.contentType())
                .param("fileSize", attachment.fileSize())
                .param("width", attachment.width())
                .param("height", attachment.height())
                .param("previewWidth", attachment.previewWidth())
                .param("previewHeight", attachment.previewHeight())
                .param("description", attachment.description())
                .param("focusX", attachment.focus() == null ? null : attachment.focus().x())
                .param("focusY", attachment.focus() == null ? null : attachment.focus().y())
                .param("blurhash", attachment.blurhash())
                .param("remoteUrl", attachment.remoteUrl() == null ? null : attachment.remoteUrl().toString())
                .param("rejected", attachment.rejected())
                .param("removableAfter", timestamp(removableAfter))
                .param("createdAt", timestamp(attachment.createdAt()))
                .update();
    }

    /**
     * Uploads that can still be attached, which are those of this account's that aren't attached and haven't expired.
     */
    public int countAttachable(UUID accountId) {
        return jdbc.sql("""
                        SELECT count(*) FROM media_attachment
                        WHERE account_id = :accountId AND status_id IS NULL AND scheduled_status_id IS NULL
                            AND removable_after > now()
                        """)
                .param("accountId", accountId)
                .query(Integer.class)
                .single();
    }

    /**
     * Uploads of this account's that are held for its scheduled statuses.
     */
    public int countHeld(UUID accountId) {
        return jdbc.sql("""
                        SELECT count(*) FROM media_attachment
                        WHERE account_id = :accountId AND scheduled_status_id IS NOT NULL
                        """)
                .param("accountId", accountId)
                .query(Integer.class)
                .single();
    }

    /**
     * Finds one of an account's uploads that can still be attached.
     */
    public Optional<MediaAttachment> findAttachable(UUID id, UUID accountId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM media_attachment
                        WHERE id = :id AND account_id = :accountId AND status_id IS NULL AND scheduled_status_id IS NULL
                            AND removable_after > now()
                        """)
                .param("id", id)
                .param("accountId", accountId)
                .query(mapper)
                .optional();
    }

    /**
     * Like {@link #findAttachable}, for several, and locked until the transaction ends, so that two statuses can't both
     * have one, and it can't be removed in between.
     */
    public List<MediaAttachment> findAttachableAndLock(Collection<UUID> ids, UUID accountId) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM media_attachment
                        WHERE id IN (:ids) AND account_id = :accountId AND status_id IS NULL AND scheduled_status_id IS NULL
                            AND removable_after > now()
                        FOR UPDATE
                        """)
                .param("ids", ids)
                .param("accountId", accountId)
                .query(mapper)
                .list();
    }

    public Optional<MediaAttachment> findOwn(UUID id, UUID accountId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM media_attachment WHERE id = :id AND account_id = :accountId")
                .param("id", id)
                .param("accountId", accountId)
                .query(mapper)
                .optional();
    }

    /**
     * @return a status's attachments, in order, locked until the transaction ends
     */
    public List<MediaAttachment> findByStatusAndLock(UUID statusId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM media_attachment WHERE status_id = :statusId ORDER BY position, id FOR UPDATE")
                .param("statusId", statusId)
                .query(mapper)
                .list();
    }

    /**
     * @return each status's attachments, in order, for each status that has any
     */
    public Map<UUID, List<MediaAttachment>> findByStatuses(Collection<UUID> statusIds) {
        if (statusIds.isEmpty()) {
            return Map.of();
        }
        var found = new HashMap<UUID, List<MediaAttachment>>();
        jdbc.sql("SELECT " + COLUMNS + " FROM media_attachment WHERE status_id IN (:statusIds) ORDER BY status_id, position, id")
                .param("statusIds", statusIds)
                .query(mapper)
                .list()
                .forEach(attachment -> found.computeIfAbsent(attachment.statusId(), id -> new ArrayList<>()).add(attachment));
        return found;
    }

    /**
     * Attaches uploads to a status, in the order given, which replaces the order of any it already has.
     *
     * @param ids every attachment the status is to have
     */
    public void attach(UUID statusId, UUID accountId, List<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        UPDATE media_attachment
                        SET status_id = :statusId, scheduled_status_id = NULL, removable_after = NULL,
                            position = array_position(CAST(:ids AS uuid[]), id) - 1
                        WHERE id = ANY (CAST(:ids AS uuid[])) AND account_id = :accountId
                            AND (status_id = :statusId OR status_id IS NULL)
                        """)
                .param("statusId", statusId)
                .param("accountId", accountId)
                .param("ids", ids.stream().map(UUID::toString).toArray(String[]::new))
                .update();
    }

    /**
     * Holds uploads for a scheduled status, in the order given. They should have been locked with
     * {@link #findAttachableAndLock} in the same transaction.
     */
    public void hold(UUID scheduledStatusId, UUID accountId, List<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        UPDATE media_attachment
                        SET scheduled_status_id = :scheduledStatusId, removable_after = NULL,
                            position = array_position(CAST(:ids AS uuid[]), id) - 1
                        WHERE id = ANY (CAST(:ids AS uuid[])) AND account_id = :accountId AND status_id IS NULL
                        """)
                .param("scheduledStatusId", scheduledStatusId)
                .param("accountId", accountId)
                .param("ids", ids.stream().map(UUID::toString).toArray(String[]::new))
                .update();
    }

    /**
     * @return what's held for a scheduled status, in order, locked until the transaction ends
     */
    public List<MediaAttachment> findHeldAndLock(UUID scheduledStatusId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM media_attachment WHERE scheduled_status_id = :scheduledStatusId
                        ORDER BY position, id FOR UPDATE
                        """)
                .param("scheduledStatusId", scheduledStatusId)
                .query(mapper)
                .list();
    }

    /**
     * @return what's held for each scheduled status, in order, for each one that has any
     */
    public Map<UUID, List<MediaAttachment>> findHeld(Collection<UUID> scheduledStatusIds) {
        if (scheduledStatusIds.isEmpty()) {
            return Map.of();
        }
        var found = new HashMap<UUID, List<MediaAttachment>>();
        jdbc.sql("SELECT scheduled_status_id, " + COLUMNS + """
                         FROM media_attachment WHERE scheduled_status_id IN (:ids)
                        ORDER BY scheduled_status_id, position, id
                        """)
                .param("ids", scheduledStatusIds)
                .query((rs, row) -> Map.entry(rs.getObject("scheduled_status_id", UUID.class), map(rs, row)))
                .list()
                .forEach(entry -> found.computeIfAbsent(entry.getKey(), id -> new ArrayList<>()).add(entry.getValue()));
        return found;
    }

    /**
     * Stops holding uploads for a scheduled status, which makes them unattached uploads again until then, so that they can
     * be posted another way.
     */
    public void release(UUID scheduledStatusId, Instant removableAfter) {
        jdbc.sql("""
                        UPDATE media_attachment SET scheduled_status_id = NULL, removable_after = :removableAfter
                        WHERE scheduled_status_id = :scheduledStatusId
                        """)
                .param("scheduledStatusId", scheduledStatusId)
                .param("removableAfter", timestamp(removableAfter))
                .update();
    }

    /**
     * Removes a status's attachments other than these, for an edit that took them out.
     */
    public void removeFromStatusExcept(UUID statusId, Collection<UUID> keep) {
        jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM media_attachment
                            WHERE status_id = :statusId AND NOT (id = ANY (CAST(:keep AS uuid[])))
                            RETURNING file_name, preview_name
                        )
                        """ + QUEUE_REMOVED_FILES)
                .param("statusId", statusId)
                .param("keep", keep.stream().map(UUID::toString).toArray(String[]::new))
                .update();
    }

    /**
     * Keeps a status's attachments for a while once it's deleted, so that its author can post them again.
     */
    public void keepForRedraft(UUID statusId, Instant removableAfter) {
        jdbc.sql("UPDATE media_attachment SET removable_after = :removableAfter WHERE status_id = :statusId")
                .param("statusId", statusId)
                .param("removableAfter", timestamp(removableAfter))
                .update();
    }

    /**
     * Replaces what another server says about one of its attachments, which an edit can change, keeping any copy of it.
     * A copied image keeps its own size, since it's been scaled and the copy is what's served.
     */
    public void updateRemote(UUID id, int position, @Nullable String description, @Nullable Focus focus,
                             @Nullable String blurhash, @Nullable Integer width, @Nullable Integer height) {
        jdbc.sql("""
                        UPDATE media_attachment
                        SET position = :position, description = :description, focus_x = :focusX, focus_y = :focusY,
                            blurhash = :blurhash,
                            width = CASE WHEN file_name IS NOT NULL AND type = 'image' THEN width ELSE :width END,
                            height = CASE WHEN file_name IS NOT NULL AND type = 'image' THEN height ELSE :height END
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("position", position)
                .param("description", description)
                .param("focusX", focus == null ? null : focus.x())
                .param("focusY", focus == null ? null : focus.y())
                .param("blurhash", blurhash)
                .param("width", width, Types.INTEGER)
                .param("height", height, Types.INTEGER)
                .update();
    }

    public void updateDescription(UUID id, @Nullable String description, @Nullable Focus focus) {
        jdbc.sql("""
                        UPDATE media_attachment SET description = :description, focus_x = :focusX, focus_y = :focusY
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("description", description)
                .param("focusX", focus == null ? null : focus.x())
                .param("focusY", focus == null ? null : focus.y())
                .update();
    }

    /**
     * @return whether it was removed, which it isn't if it's attached to a status or held for a scheduled one
     */
    public boolean deleteUnattached(UUID id, UUID accountId) {
        return jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM media_attachment
                            WHERE id = :id AND account_id = :accountId AND status_id IS NULL
                                AND scheduled_status_id IS NULL
                            RETURNING file_name, preview_name
                        ), queued AS (
                        """ + QUEUE_REMOVED_FILES + """
                        )
                        SELECT count(*) FROM removed
                        """)
                .param("id", id)
                .param("accountId", accountId)
                .query(Integer.class)
                .single() == 1;
    }

    /**
     * Removes the attachments of a status that's gone, or uploads that weren't attached in time. The conditions are
     * repeated outside the subquery, so that a row a status has attached since isn't removed.
     *
     * @return how many were removed, which is at most one batch
     */
    public int removeOrphans() {
        return jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM media_attachment
                            WHERE id IN (
                                SELECT id FROM media_attachment
                                WHERE status_id IS NULL AND scheduled_status_id IS NULL
                                    AND (removable_after IS NULL OR removable_after < now())
                                LIMIT :limit
                            ) AND status_id IS NULL AND scheduled_status_id IS NULL
                                AND (removable_after IS NULL OR removable_after < now())
                            RETURNING file_name, preview_name
                        ), queued AS (
                        """ + QUEUE_REMOVED_FILES + """
                        )
                        SELECT count(*) FROM removed
                        """)
                .param("limit", BATCH_SIZE)
                .query(Integer.class)
                .single();
    }

    /**
     * Removes these attachments if their status is gone, which a deletion has only just left them without, so that the
     * sweep for every orphan doesn't have to run for each one.
     */
    public void removeDetached(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM media_attachment
                            WHERE id = ANY (CAST(:ids AS uuid[])) AND status_id IS NULL
                            RETURNING file_name, preview_name
                        )
                        """ + QUEUE_REMOVED_FILES)
                .param("ids", ids.stream().map(UUID::toString).toArray(String[]::new))
                .update();
    }

    /**
     * Removes every attachment of an account's, attached or not, for when it's deleted.
     */
    public void removeAllBy(UUID accountId) {
        int removed;
        do {
            removed = jdbc.sql("""
                            WITH removed AS (
                                DELETE FROM media_attachment
                                WHERE id IN (SELECT id FROM media_attachment WHERE account_id = :accountId LIMIT :limit)
                                RETURNING file_name, preview_name
                            ), queued AS (
                            """ + QUEUE_REMOVED_FILES + """
                            )
                            SELECT count(*) FROM removed
                            """)
                    .param("accountId", accountId)
                    .param("limit", BATCH_SIZE)
                    .query(Integer.class)
                    .single();
        } while (removed == BATCH_SIZE);
    }

    /**
     * Finds another server's attachment that should be downloaded: one with no copy here that hasn't been tried, isn't
     * rejected, and still has its status.
     */
    public Optional<RemoteMediaSource> findForDownload(UUID id) {
        return jdbc.sql("""
                        SELECT id, remote_url, account_id FROM media_attachment
                        WHERE id = :id AND remote_url IS NOT NULL AND file_name IS NULL AND cached_at IS NULL
                            AND NOT rejected AND status_id IS NOT NULL
                        """)
                .param("id", id)
                .query((rs, row) -> new RemoteMediaSource(
                        rs.getObject("id", UUID.class), URI.create(rs.getString("remote_url")),
                        rs.getObject("account_id", UUID.class)))
                .optional();
    }

    /**
     * Finds another server's attachment that's still on its status, as the proxy serves it.
     */
    public Optional<MediaAttachment> findRemote(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM media_attachment WHERE id = :id AND remote_url IS NOT NULL AND status_id IS NOT NULL
                        """)
                .param("id", id)
                .query(mapper)
                .optional();
    }

    /**
     * Records the copy of another server's attachment that's been downloaded, unless it's been removed, rejected, or
     * downloaded since.
     *
     * @return whether it was recorded. If not, the caller removes the files
     */
    public boolean cache(UUID id, AttachmentType type, String fileName, @Nullable String previewName, String contentType,
                         long fileSize, @Nullable Integer width, @Nullable Integer height, @Nullable Integer previewWidth,
                         @Nullable Integer previewHeight) {
        return jdbc.sql("""
                        UPDATE media_attachment
                        SET type = :type, file_name = :fileName, preview_name = :previewName, content_type = :contentType,
                            file_size = :fileSize, width = coalesce(:width, width), height = coalesce(:height, height),
                            preview_width = :previewWidth, preview_height = :previewHeight, cached_at = now()
                        WHERE id = :id AND file_name IS NULL AND cached_at IS NULL AND NOT rejected AND status_id IS NOT NULL
                        """)
                .param("id", id)
                .param("type", type.value())
                .param("fileName", fileName)
                .param("previewName", previewName)
                .param("contentType", contentType)
                .param("fileSize", fileSize)
                .param("width", width, Types.INTEGER)
                .param("height", height, Types.INTEGER)
                .param("previewWidth", previewWidth, Types.INTEGER)
                .param("previewHeight", previewHeight, Types.INTEGER)
                .update() == 1;
    }

    /**
     * Stops another server's attachment from being downloaded again, for one that can't be, so that it stays a link. The
     * size of any earlier copy is cleared, so that {@link #allowForDomain} doesn't take it for one a rejection removed.
     *
     * @param type what it turned out to be, or null to keep what its server said
     */
    public void giveUpCaching(UUID id, @Nullable AttachmentType type) {
        jdbc.sql("""
                        UPDATE media_attachment SET cached_at = now(), type = coalesce(:type, type), file_size = NULL
                        WHERE id = :id AND file_name IS NULL AND cached_at IS NULL
                        """)
                .param("id", id)
                .param("type", type == null ? null : type.value(), Types.VARCHAR)
                .update();
    }

    /**
     * Removes copies of other servers' attachments that were downloaded before a time. Each goes back to not having been
     * tried, so that the proxy downloads it again the next time it's viewed.
     *
     * @return how many were removed, which is at most one batch
     */
    public int uncacheBefore(Instant before) {
        return jdbc.sql("""
                        WITH old AS (
                            SELECT id, file_name, preview_name FROM media_attachment
                            WHERE remote_url IS NOT NULL AND file_name IS NOT NULL AND cached_at < :before
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED
                        ), removed AS (
                            UPDATE media_attachment m SET file_name = NULL, preview_name = NULL, cached_at = NULL
                            FROM old WHERE m.id = old.id
                            RETURNING old.file_name, old.preview_name
                        ), queued AS (
                        """ + QUEUE_REMOVED_FILES + """
                        )
                        SELECT count(*) FROM removed
                        """)
                .param("before", timestamp(before))
                .param("limit", BATCH_SIZE)
                .query(Integer.class)
                .single();
    }

    /**
     * Matches an actor on a domain or its subdomains, by its own domain or its address's, ignoring a port, as domain blocks
     * do.
     */
    private static final String ON_DOMAIN = ActorSql.actorCovered(":domain", "a");

    /**
     * Rejects the attachments of a server's actors, and removes the copies of them, in one batch.
     *
     * @param domain a domain as domain blocks have it
     * @return how many were changed, which is at most one batch
     */
    public int rejectForDomain(String domain) {
        return reject("NOT a.is_local AND " + ON_DOMAIN, Map.of("domain", domain));
    }

    /**
     * Like {@link #rejectForDomain}, for one actor.
     */
    public int rejectForAccount(UUID actorId) {
        return reject("a.id = :actorId AND NOT a.is_local", Map.of("actorId", actorId));
    }

    private int reject(String actors, Map<String, Object> parameters) {
        return jdbc.sql("""
                        WITH old AS (
                            SELECT m.id, m.file_name, m.preview_name FROM media_attachment m
                            JOIN actor a ON a.id = m.account_id
                            WHERE m.remote_url IS NOT NULL AND (NOT m.rejected OR m.file_name IS NOT NULL) AND %s
                            LIMIT :limit
                            FOR UPDATE OF m
                        ), removed AS (
                            UPDATE media_attachment m SET rejected = true, file_name = NULL, preview_name = NULL
                            FROM old WHERE m.id = old.id
                            RETURNING old.file_name, old.preview_name
                        ), queued AS (
                        """.formatted(actors) + QUEUE_REMOVED_FILES + """
                        )
                        SELECT count(*) FROM removed
                        """)
                .params(parameters)
                .param("limit", BATCH_SIZE)
                .query(Integer.class)
                .single();
    }

    /**
     * Whether an actor is still covered by a block that rejects its server's media. A narrower block and a broader one
     * can both cover it, so lifting one doesn't lift the other.
     */
    private static final String STILL_REJECTED_BY_A_BLOCK = ActorSql.actorMediaRejected("a");

    /**
     * Stops rejecting a server's actors' attachments, other than those of actors whose own are rejected, or that another
     * block still covers, in one batch. One whose copy the rejection removed can be downloaded again, which {@code
     * file_size} shows, since only a copy sets it on a remote attachment. One that was given up stays a link.
     *
     * @return how many were changed, which is at most one batch
     */
    public int allowForDomain(String domain) {
        return allow("NOT a.is_local AND " + ON_DOMAIN, Map.of("domain", domain));
    }

    /**
     * Like {@link #allowForDomain}, for one actor, unless a block on its server still rejects its media.
     */
    public int allowForAccount(UUID actorId) {
        return allow("a.id = :actorId", Map.of("actorId", actorId));
    }

    private int allow(String actors, Map<String, Object> parameters) {
        return jdbc.sql("""
                        UPDATE media_attachment SET rejected = false,
                            cached_at = CASE WHEN file_name IS NULL AND file_size IS NOT NULL THEN NULL ELSE cached_at END
                        WHERE id IN (
                            SELECT m.id FROM media_attachment m
                            JOIN actor a ON a.id = m.account_id
                            WHERE m.rejected AND a.media_rejected_at IS NULL AND %s AND NOT %s
                            LIMIT :limit
                        )
                        """.formatted(actors, STILL_REJECTED_BY_A_BLOCK))
                .params(parameters)
                .param("limit", BATCH_SIZE)
                .update();
    }

    /**
     * @return the names of files waiting to be removed, at most one batch
     */
    public List<String> findFilesToDelete() {
        return jdbc.sql("SELECT name FROM media_file_deletion ORDER BY queued_at LIMIT :limit")
                .param("limit", BATCH_SIZE)
                .query((rs, _) -> rs.getString(1))
                .list();
    }

    public void forgetDeletedFiles(Collection<String> names) {
        if (names.isEmpty()) {
            return;
        }
        jdbc.sql("DELETE FROM media_file_deletion WHERE name IN (:names)").param("names", names).update();
    }

    private static @Nullable Timestamp timestamp(@Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    /**
     * With copies turned off, one that isn't kept is shown as given up, so that it's linked rather than proxied.
     */
    private MediaAttachment map(ResultSet rs, int row) throws SQLException {
        var focusX = rs.getObject("focus_x", Double.class);
        var focusY = rs.getObject("focus_y", Double.class);
        var remoteUrl = rs.getString("remote_url");
        return new MediaAttachment(
                rs.getObject("id", UUID.class),
                rs.getObject("account_id", UUID.class),
                rs.getObject("status_id", UUID.class),
                AttachmentType.fromValue(rs.getString("type")),
                rs.getString("file_name"),
                rs.getString("preview_name"),
                rs.getString("content_type"),
                rs.getObject("file_size", Long.class),
                rs.getObject("width", Integer.class),
                rs.getObject("height", Integer.class),
                rs.getObject("preview_width", Integer.class),
                rs.getObject("preview_height", Integer.class),
                rs.getString("description"),
                focusX == null || focusY == null ? null : new Focus(focusX, focusY),
                rs.getString("blurhash"),
                remoteUrl == null ? null : URI.create(remoteUrl),
                rs.getBoolean("rejected"),
                rs.getBoolean("given_up") || (remoteUrl != null && !remoteCopies && rs.getString("file_name") == null),
                rs.getTimestamp("created_at").toInstant());
    }
}
