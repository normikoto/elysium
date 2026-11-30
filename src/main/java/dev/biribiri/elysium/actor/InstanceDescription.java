package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.text.Markdown;
import org.jspecify.annotations.Nullable;
import org.jsoup.Jsoup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * The server's extended description, shown on the front page and available to apps.
 */
@Repository
public class InstanceDescription {

    private final JdbcClient jdbc;

    InstanceDescription(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Description get() {
        return jdbc.sql("SELECT text, updated_at FROM instance_description")
                .query((rs, _) -> new Description(
                        rs.getString("text"), rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .optional()
                .orElseGet(() -> new Description("", null));
    }

    /**
     * A blank description clears it.
     */
    public void save(String text) {
        jdbc.sql("""
                        INSERT INTO instance_description (text) VALUES (:text)
                        ON CONFLICT (singleton) DO UPDATE SET text = EXCLUDED.text, updated_at = clock_timestamp()
                        WHERE instance_description.text IS DISTINCT FROM EXCLUDED.text
                        """)
                .param("text", text.isBlank() ? "" : text)
                .update();
    }

    public record Description(String text, @Nullable Instant updatedAt) {

        public String html() {
            return text.isEmpty() ? "" : Markdown.render(text, _ -> null, null);
        }

        public String plainText() {
            return text.isEmpty() ? "" : Jsoup.parseBodyFragment(html()).body().text();
        }
    }
}
