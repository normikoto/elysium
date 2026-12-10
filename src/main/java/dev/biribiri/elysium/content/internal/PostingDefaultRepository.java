package dev.biribiri.elysium.content.internal;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.Optional;
import java.util.UUID;

/**
 * Who an account lets quote its new statuses, whether their media is sensitive, who can see them, and their language. An
 * account without a row has the defaults.
 */
@Repository
public class PostingDefaultRepository {

    private final JdbcClient jdbc;

    PostingDefaultRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> findQuotePolicy(UUID actorId) {
        return jdbc.sql("SELECT quote_policy FROM posting_default WHERE actor_id = :actorId")
                .param("actorId", actorId).query(String.class).optional();
    }

    public void setQuotePolicy(UUID actorId, String policy) {
        jdbc.sql("""
                        INSERT INTO posting_default (actor_id, quote_policy) VALUES (:actorId, :policy)
                        ON CONFLICT (actor_id) DO UPDATE SET quote_policy = excluded.quote_policy
                        """)
                .param("actorId", actorId).param("policy", policy).update();
    }

    public Optional<String> findQuoteOthers(UUID actorId) {
        return jdbc.sql("SELECT quote_others FROM posting_default WHERE actor_id = :actorId")
                .param("actorId", actorId).query(String.class).optional();
    }

    /**
     * An account with no row yet gets the default policy, which is what it had.
     */
    public void setQuoteOthers(UUID actorId, String others) {
        jdbc.sql("""
                        INSERT INTO posting_default (actor_id, quote_policy, quote_others)
                        VALUES (:actorId, 'public', :others)
                        ON CONFLICT (actor_id) DO UPDATE SET quote_others = excluded.quote_others
                        """)
                .param("actorId", actorId).param("others", others).update();
    }

    public boolean findSensitive(UUID actorId) {
        return jdbc.sql("SELECT sensitive FROM posting_default WHERE actor_id = :actorId")
                .param("actorId", actorId).query(Boolean.class).optional().orElse(false);
    }

    /**
     * An account with no row yet gets the default policy, which is what it had.
     */
    public void setSensitive(UUID actorId, boolean sensitive) {
        jdbc.sql("""
                        INSERT INTO posting_default (actor_id, quote_policy, sensitive)
                        VALUES (:actorId, 'public', :sensitive)
                        ON CONFLICT (actor_id) DO UPDATE SET sensitive = excluded.sensitive
                        """)
                .param("actorId", actorId).param("sensitive", sensitive).update();
    }

    public Optional<String> findVisibility(UUID actorId) {
        return jdbc.sql("SELECT visibility FROM posting_default WHERE actor_id = :actorId")
                .param("actorId", actorId).query(String.class).optional();
    }

    /**
     * An account with no row yet gets the default policy, which is what it had.
     */
    public void setVisibility(UUID actorId, String visibility) {
        jdbc.sql("""
                        INSERT INTO posting_default (actor_id, quote_policy, visibility)
                        VALUES (:actorId, 'public', :visibility)
                        ON CONFLICT (actor_id) DO UPDATE SET visibility = excluded.visibility
                        """)
                .param("actorId", actorId).param("visibility", visibility).update();
    }

    public Optional<String> findLanguage(UUID actorId) {
        return jdbc.sql("SELECT language FROM posting_default WHERE actor_id = :actorId AND language IS NOT NULL")
                .param("actorId", actorId).query(String.class).optional();
    }

    /**
     * An account with no row yet gets the default policy, which is what it had.
     *
     * @param language null for none
     */
    public void setLanguage(UUID actorId, @Nullable String language) {
        jdbc.sql("""
                        INSERT INTO posting_default (actor_id, quote_policy, language)
                        VALUES (:actorId, 'public', :language)
                        ON CONFLICT (actor_id) DO UPDATE SET language = excluded.language
                        """)
                .param("actorId", actorId).param("language", language, Types.VARCHAR).update();
    }

    public void removeFor(UUID actorId) {
        jdbc.sql("DELETE FROM posting_default WHERE actor_id = :actorId").param("actorId", actorId).update();
    }
}
