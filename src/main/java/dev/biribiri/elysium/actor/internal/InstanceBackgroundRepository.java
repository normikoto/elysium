package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.media.StoredImage;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * The server's background, in the one row of {@code instance_background}.
 */
@Repository
public class InstanceBackgroundRepository {

    private final JdbcClient jdbc;

    InstanceBackgroundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StoredImage> find() {
        return jdbc.sql("SELECT image_name, static_name FROM instance_background")
                .query(InstanceBackgroundRepository::image)
                .optional()
                .flatMap(image -> image);
    }

    /**
     * Holds the row until the caller's transaction ends, so that of two changes at once, the second sees the image the
     * first saved and its files aren't left behind.
     */
    public Optional<StoredImage> lock() {
        return jdbc.sql("SELECT image_name, static_name FROM instance_background FOR UPDATE")
                .query(InstanceBackgroundRepository::image)
                .optional()
                .flatMap(image -> image);
    }

    /**
     * @param image null to remove it
     * @throws IllegalStateException if the table's row is missing, so that the caller deletes the image it stored
     *                               rather than reporting a background that wasn't saved
     */
    public void save(@Nullable StoredImage image, Instant at) {
        var updated = jdbc.sql(
                        "UPDATE instance_background SET image_name = :name, static_name = :staticName, updated_at = :at")
                .param("name", image == null ? null : image.name())
                .param("staticName", image == null ? null : image.staticName())
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .update();
        if (updated != 1) {
            throw new IllegalStateException("instance_background should have one row, and has " + updated);
        }
    }

    private static Optional<StoredImage> image(ResultSet rs, int row) throws SQLException {
        var name = rs.getString("image_name");
        return name == null ? Optional.empty() : Optional.of(new StoredImage(name, rs.getString("static_name")));
    }
}
