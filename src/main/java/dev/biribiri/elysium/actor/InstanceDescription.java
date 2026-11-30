package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.text.Markdown;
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

    public static final int MAX_SHORT_LENGTH = 200;

    private final JdbcClient jdbc;

    InstanceDescription(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Description get() {
        return jdbc.sql("SELECT text, updated_at FROM instance_description")
                .query((rs, _) -> new Description(
                        rs.getString("text"), rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .single();
    }

    /**
     * A blank description clears it.
     */
    public void save(String text) {
        jdbc.sql("""
                        UPDATE instance_description SET text = :text, updated_at = clock_timestamp()
                        WHERE text <> :text
                        """)
                .param("text", text.isBlank() ? "" : text)
                .update();
    }

    /**
     * The short plain-text description that apps show in server listings.
     */
    public static String shortText(String html) {
        var text = html.isEmpty() ? "" : Jsoup.parseBodyFragment(html).body().text();
        if (text.codePointCount(0, text.length()) <= MAX_SHORT_LENGTH) {
            return text;
        }
        var end = text.offsetByCodePoints(0, MAX_SHORT_LENGTH - 1);
        return text.substring(0, end).stripTrailing() + "…";
    }

    public record Description(String text, Instant updatedAt) {

        public String html() {
            return text.isEmpty() ? "" : Markdown.render(text, _ -> null, null);
        }
    }
}
