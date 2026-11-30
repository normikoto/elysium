package dev.biribiri.elysium;

import dev.biribiri.elysium.content.StatusPublished;
import dev.biribiri.elysium.federation.outbound.StatusDeliveries;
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
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Events published before the activitypub module was renamed can still be retried. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class FederationModuleMigrationTests {

    private static final String SCHEMA = "federation_module_migration";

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
    void storedPublicationsNameTheRenamedClasses() throws NoSuchMethodException {
        migrate("87");
        var delivered = insert(
                "dev.biribiri.elysium.activitypub.outbound.StatusDeliveries.on(dev.biribiri.elysium.content.StatusPublished)",
                "dev.biribiri.elysium.content.StatusPublished");
        var unrelated = insert(
                "dev.biribiri.elysium.notification.Notifier.on(dev.biribiri.elysium.content.StatusPublished)",
                "dev.biribiri.elysium.content.StatusPublished");

        migrate("88");

        assertThat(row(delivered)).containsExactly(
                StatusDeliveries.class.getName() + ".on(" + StatusPublished.class.getName() + ")",
                StatusPublished.class.getName());
        assertThat(row(unrelated)).containsExactly(
                "dev.biribiri.elysium.notification.Notifier.on(dev.biribiri.elysium.content.StatusPublished)",
                "dev.biribiri.elysium.content.StatusPublished");
        StatusDeliveries.class.getMethod("on", StatusPublished.class);
    }

    private UUID insert(String listener, String eventType) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO " + SCHEMA + ".event_publication (id, listener_id, event_type, serialized_event, publication_date) "
                        + "VALUES (:id, :listener, :type, '{}', now())")
                .param("id", id).param("listener", listener).param("type", eventType).update();
        return id;
    }

    private List<String> row(UUID id) {
        return jdbc.sql("SELECT listener_id, event_type FROM " + SCHEMA + ".event_publication WHERE id = :id")
                .param("id", id).query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).single();
    }

    private void migrate(String target) {
        Flyway.configure().dataSource(dataSource).schemas(SCHEMA).target(target).load().migrate();
    }
}
