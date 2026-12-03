package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.content.StatusTranslation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * The versions of a status in other languages that its author gave.
 */
@Repository
public class StatusTranslationRepository {

    private final JdbcClient jdbc;

    public StatusTranslationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param translations in the order they're to be sent in, each in a different language
     */
    public void insert(UUID statusId, List<StatusTranslation> translations) {
        if (translations.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO status_translation (status_id, language, text, content, spoiler_text, position)
                        SELECT :statusId, t.language, t.text, t.content, t.spoiler_text, t.position
                        FROM unnest(CAST(:languages AS text[]), CAST(:texts AS text[]), CAST(:contents AS text[]),
                                    CAST(:spoilerTexts AS text[]), CAST(:positions AS int[]))
                             AS t (language, text, content, spoiler_text, position)
                        ON CONFLICT DO NOTHING
                        """)
                .param("statusId", statusId)
                .param("languages", translations.stream().map(StatusTranslation::language).toArray(String[]::new))
                .param("texts", translations.stream().map(StatusTranslation::text).toArray(String[]::new))
                .param("contents", translations.stream().map(StatusTranslation::content).toArray(String[]::new))
                .param("spoilerTexts", translations.stream().map(StatusTranslation::spoilerText).toArray(String[]::new))
                .param("positions", IntStream.range(0, translations.size()).boxed().toArray(Integer[]::new))
                .update();
    }

    /**
     * Makes these a status's only translations.
     */
    public void replace(UUID statusId, List<StatusTranslation> translations) {
        jdbc.sql("DELETE FROM status_translation WHERE status_id = :statusId")
                .param("statusId", statusId)
                .update();
        insert(statusId, translations);
    }

    /**
     * Makes these a remote status's only translations, unless the ones it has came from a version its server updated at
     * this time or later. Its row stays locked until the transaction ends, so concurrent updates apply in turn.
     *
     * @param updatedAt when its server says this version was updated, or published if it never was
     */
    public void replaceRemote(UUID statusId, List<StatusTranslation> translations, Instant updatedAt) {
        var newer = jdbc.sql("""
                        UPDATE status SET translations_updated_at = :updatedAt
                        WHERE id = :statusId
                          AND (translations_updated_at IS NULL OR translations_updated_at < :updatedAt)
                        """)
                .param("statusId", statusId)
                .param("updatedAt", updatedAt.atOffset(ZoneOffset.UTC))
                .update() == 1;
        if (newer) {
            replace(statusId, translations);
        }
    }

    /**
     * @return the status's translations, in the order they're sent in
     */
    public List<StatusTranslation> find(UUID statusId) {
        return jdbc.sql("""
                        SELECT language, text, content, spoiler_text FROM status_translation
                        WHERE status_id = :statusId ORDER BY position
                        """)
                .param("statusId", statusId)
                .query((rs, _) -> new StatusTranslation(
                        rs.getString("language"),
                        rs.getString("text"),
                        rs.getString("content"),
                        rs.getString("spoiler_text")))
                .list();
    }

    /**
     * @return the languages of each status's translations, in the order they're sent in, for each status that has any
     */
    public Map<UUID, List<String>> findLanguages(Collection<UUID> statusIds) {
        if (statusIds.isEmpty()) {
            return Map.of();
        }
        var languages = new HashMap<UUID, List<String>>();
        jdbc.sql("""
                        SELECT status_id, language FROM status_translation
                        WHERE status_id IN (:statusIds) ORDER BY status_id, position
                        """)
                .param("statusIds", statusIds)
                .query(rs -> {
                    languages.computeIfAbsent(rs.getObject("status_id", UUID.class), id -> new ArrayList<>())
                            .add(rs.getString("language"));
                });
        return languages;
    }

    /**
     * @return each status's translations, in the order they're sent in, for each status that has any
     */
    public Map<UUID, List<StatusTranslation>> findAll(Collection<UUID> statusIds) {
        if (statusIds.isEmpty()) {
            return Map.of();
        }
        var translations = new HashMap<UUID, List<StatusTranslation>>();
        jdbc.sql("""
                        SELECT status_id, language, text, content, spoiler_text FROM status_translation
                        WHERE status_id IN (:statusIds) ORDER BY status_id, position
                        """)
                .param("statusIds", statusIds)
                .query(rs -> {
                    translations.computeIfAbsent(rs.getObject("status_id", UUID.class), id -> new ArrayList<>())
                            .add(new StatusTranslation(
                                    rs.getString("language"),
                                    rs.getString("text"),
                                    rs.getString("content"),
                                    rs.getString("spoiler_text")));
                });
        return translations;
    }
}
