package dev.biribiri.elysium;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class InstanceDescriptionMigrationTests {

    private static final String SCHEMA = "instance_description_migration";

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

    @ParameterizedTest
    @CsvSource({
            "'', '', ''",
            "'', Summary, Summary",
            "**Welcome**, '', **Welcome**",
            "**Welcome**, Summary, **Welcome**"
    })
    void keepsMarkdownOrUsesTheOnlyDescription(String markdown, String summary, String expected) {
        migrate("106");
        jdbc.sql("UPDATE instance_description SET text = ?").param(markdown).update();
        jdbc.sql("UPDATE instance_branding SET short_description = ?").param(summary).update();

        migrate("107");

        assertThat(jdbc.sql("SELECT text FROM instance_description").query(String.class).single()).isEqualTo(expected);
    }

    private void migrate(String target) {
        Flyway.configure().dataSource(dataSource).schemas(SCHEMA).target(target).load().migrate();
    }
}
