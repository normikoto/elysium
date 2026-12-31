package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.text.SharedLinks;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.UUID;

/**
 * Indexes the links of stored posts that link timelines list but trends don't count, which weren't indexed before those
 * timelines existed. Those are local-only posts, ones with a warning, and ones that were already too old to trend when
 * {@link V82__StatusLinkBackfill} ran. The rule is written out for the same reason as there.
 */
@Component
class V125__StatusLinkWarnedBackfill extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws SQLException {
        var connection = context.getConnection();
        try (var select = connection.prepareStatement("""
                SELECT s.id, s.content FROM status s
                WHERE s.id > ? AND s.content LIKE '%href=%' AND s.visibility = 'public' AND s.reblog_of_id IS NULL
                AND NOT EXISTS (SELECT 1 FROM status_link l WHERE l.status_id = s.id)
                ORDER BY s.id LIMIT 500
                """);
             var insert = connection.prepareStatement("""
                     INSERT INTO status_link (status_id, url) VALUES (?, ?) ON CONFLICT DO NOTHING
                     """)) {
            var id = new UUID(0, 0);
            while (true) {
                select.setObject(1, id);
                var posts = new ArrayList<Post>();
                try (var rows = select.executeQuery()) {
                    while (rows.next()) {
                        id = rows.getObject("id", UUID.class);
                        posts.add(new Post(id, rows.getString("content")));
                    }
                }
                if (posts.isEmpty()) {
                    return;
                }
                for (var post : posts) {
                    for (var url : SharedLinks.in(post.content())) {
                        insert.setObject(1, post.id());
                        insert.setString(2, url);
                        insert.addBatch();
                    }
                }
                insert.executeBatch();
            }
        }
    }

    private record Post(UUID id, String content) {
    }
}
