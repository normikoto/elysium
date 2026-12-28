package dev.biribiri.elysium.api.web;

import org.springframework.boot.info.BuildProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the server runs on, for the admin API.
 */
@Component
class ServerSoftware {

    private final BuildProperties build;
    private final JdbcClient jdbc;

    ServerSoftware(BuildProperties build, JdbcClient jdbc) {
        this.build = build;
        this.jdbc = jdbc;
    }

    String version() {
        return String.valueOf(build.getVersion());
    }

    String javaVersion() {
        return Runtime.version().toString();
    }

    /**
     * @return only the number, without the distribution that packages add after it
     */
    String databaseVersion() {
        return jdbc.sql("SELECT split_part(current_setting('server_version'), ' ', 1)").query(String.class).single();
    }

    long databaseBytes() {
        return jdbc.sql("SELECT pg_database_size(current_database())").query(Long.class).single();
    }
}
