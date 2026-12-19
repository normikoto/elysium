package dev.biribiri.elysium;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Notifications and bookmarks are numbered in the order they were made, and what names a notification by its old UUID
 * names its number instead.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class IntegerNotificationIdsMigrationTests {

    private static final String SCHEMA = "integer_notification_ids_migration";
    private static final String ADDED = "dev.biribiri.elysium.notification.NotificationAdded";

    @Autowired
    DataSource dataSource;
    private JdbcClient jdbc;
    private Connection connection;

    @BeforeEach
    void useMigrationSchema() throws SQLException {
        connection = dataSource.getConnection();
        connection.setSchema(SCHEMA);
        jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
    }

    @AfterEach
    void dropSchema() throws SQLException {
        try {
            jdbc.sql("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE").update();
        } finally {
            connection.setSchema("public");
            connection.close();
        }
    }

    @Test
    void numbersNotificationsAndBookmarksAndWhatNamesThem() {
        migrate("113");
        var owner = actor();
        var sender = actor();
        var first = uuid(0x10);
        var dismissed = uuid(0x20);
        var last = uuid(0x30);
        // Inserted out of order, so that the numbers can only come from the UUIDs.
        notification(last, owner, sender, false);
        notification(first, owner, sender, false);
        notification(dismissed, owner, sender, true);
        var home = UUID.randomUUID();
        jdbc.sql("INSERT INTO marker (owner_id, timeline, last_read_id) VALUES (:owner, 'home', :home), "
                        + "(:owner, 'notifications', :read)")
                .param("owner", owner).param("home", home).param("read", uuid(0x25)).update();
        var event = publication("{\"notificationId\":\"" + last + "\",\"recipientId\":\"" + owner + "\"}");
        var gone = publication("{\"notificationId\":\"" + uuid(0x40) + "\",\"recipientId\":\"" + owner + "\"}");
        task("waiting", first);
        task("gone", uuid(0x40));
        var status = status(sender);
        var earlier = status(sender);
        bookmark(uuid(0x50), owner, status);
        bookmark(uuid(0x40), owner, earlier);

        migrate("114");

        // Each notification's source is its old ID.
        assertThat(jdbc.sql("SELECT source_id FROM notification ORDER BY id").query(UUID.class).list())
                .containsExactly(first, dismissed, last);
        assertThat(jdbc.sql("SELECT id FROM notification WHERE dismissed").query(Long.class).single()).isEqualTo(2L);
        assertThat(jdbc.sql("SELECT last_id FROM notification_sequence").query(Long.class).single()).isEqualTo(3L);
        assertThat(jdbc.sql("SELECT timeline, last_read_id FROM marker WHERE owner_id = :owner ORDER BY timeline")
                .param("owner", owner).query((rs, n) -> rs.getString(1) + "=" + rs.getString(2)).list())
                .containsExactly("home=" + home, "notifications=2");
        assertThat(jdbc.sql("SELECT serialized_event FROM event_publication WHERE id = :id").param("id", event)
                .query(String.class).single()).contains("\"notificationId\": 3");
        assertThat(jdbc.sql("SELECT count(*) FROM event_publication WHERE id = :id").param("id", gone)
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT task_instance, convert_from(task_data, 'UTF8') FROM scheduled_tasks")
                .query((rs, n) -> rs.getString(1) + " " + rs.getString(2)).list())
                .singleElement().asString().startsWith("waiting ").contains("\"notificationId\": 1");
        assertThat(jdbc.sql("SELECT status_id FROM status_bookmark ORDER BY id").query(UUID.class).list())
                .containsExactly(earlier, status);
        jdbc.sql("INSERT INTO status_bookmark (actor_id, status_id) VALUES (:actor, :status)")
                .param("actor", sender).param("status", status).update();
        assertThat(jdbc.sql("SELECT max(id) FROM status_bookmark").query(Long.class).single()).isEqualTo(3L);
    }

    private static UUID uuid(int last) {
        return UUID.fromString("00000000-0000-7000-8000-0000000000%02x".formatted(last));
    }

    private UUID actor() {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO actor (id, uri, username, domain, inbox_uri, is_local) "
                        + "VALUES (:id, :uri, 'remote', 'migration.test', :uri, false)")
                .param("id", id).param("uri", "https://migration.test/users/" + id).update();
        return id;
    }

    private UUID status(UUID author) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO status (id, uri, actor_id, text, content, visibility, published_at) "
                        + "VALUES (:id, :uri, :author, 'post', '<p>post</p>', 'public', now())")
                .param("id", id).param("uri", "https://migration.test/statuses/" + id).param("author", author).update();
        return id;
    }

    private void notification(UUID id, UUID recipient, UUID sender, boolean dismissed) {
        jdbc.sql("INSERT INTO notification (id, recipient_id, sender_id, type, source_id, created_at, dismissed) "
                        + "VALUES (:id, :recipient, :sender, 'follow', :id, now(), :dismissed)")
                .param("id", id).param("recipient", recipient).param("sender", sender).param("dismissed", dismissed)
                .update();
    }

    private UUID publication(String event) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO event_publication (id, listener_id, event_type, serialized_event, publication_date) "
                        + "VALUES (:id, 'dev.biribiri.elysium.push.internal.PushDeliveries.on(" + ADDED + ")', :type, "
                        + ":event, now())")
                .param("id", id).param("type", ADDED).param("event", event).update();
        return id;
    }

    private void task(String instance, UUID notification) {
        var data = "{\"notificationId\":\"" + notification + "\",\"subscriptionId\":\"" + UUID.randomUUID()
                + "\",\"queuedAt\":\"2026-12-18T00:00:00Z\"}";
        jdbc.sql("INSERT INTO scheduled_tasks (task_name, task_instance, task_data, execution_time, picked, version) "
                        + "VALUES ('push', :instance, :data, now(), false, 1)")
                .param("instance", instance).param("data", data.getBytes(StandardCharsets.UTF_8)).update();
    }

    private void bookmark(UUID id, UUID actor, UUID status) {
        jdbc.sql("INSERT INTO status_bookmark (id, actor_id, status_id) VALUES (:id, :actor, :status)")
                .param("id", id).param("actor", actor).param("status", status).update();
    }

    private void migrate(String target) {
        Flyway.configure().dataSource(dataSource).schemas(SCHEMA).target(target).load().migrate();
    }
}
