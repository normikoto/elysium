package dev.biribiri.elysium;

import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;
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
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Accounts keep the role they had once roles are stored in a table.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class CustomRolesMigrationTests {

    private static final String SCHEMA = "custom_roles_migration";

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
    void accountsKeepTheirRoles() {
        migrate("123");
        var admin = account("ADMIN");
        var moderator = account("MODERATOR");
        var user = account("USER");

        migrate("124");

        assertThat(roleId(admin)).isEqualTo("admin");
        assertThat(roleId(moderator)).isEqualTo("moderator");
        assertThat(roleId(user)).isNull();
    }

    private UUID account(String role) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO " + SCHEMA + ".actor (id, uri, username, domain, inbox_uri, is_local) "
                        + "VALUES (:id, :uri, :username, 'migration.test', :uri, true)")
                .param("id", id).param("uri", "https://migration.test/users/" + id)
                .param("username", role.toLowerCase(Locale.ROOT)).update();
        jdbc.sql("INSERT INTO " + SCHEMA + ".local_account (actor_id, private_key_pem) VALUES (:id, 'key')")
                .param("id", id).update();
        jdbc.sql("INSERT INTO " + SCHEMA + ".account_credential (actor_id, password_hash, role) "
                        + "VALUES (:id, 'unused', :role)")
                .param("id", id).param("role", role).update();
        return id;
    }

    private @Nullable String roleId(UUID actorId) {
        return jdbc.sql("SELECT role_id FROM " + SCHEMA + ".account_credential WHERE actor_id = :id")
                .param("id", actorId).query((rs, rowNum) -> new Found(rs.getString(1))).single().roleId();
    }

    private void migrate(String target) {
        Flyway.configure().dataSource(dataSource).schemas(SCHEMA).target(target).load().migrate();
    }

    private record Found(@Nullable String roleId) {
    }
}
