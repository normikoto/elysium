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
 * The server's name, icon, and thumbnail, in the one row of {@code instance_branding}.
 */
@Repository
public class InstanceBrandingRepository {

    /**
     * Which of the server's images a change is to. Each names its own columns, so no column name comes from a request.
     */
    public enum Slot {
        ICON("icon_name", "icon_static_name"),
        THUMBNAIL("thumbnail_name", "thumbnail_static_name");

        private final String nameColumn;
        private final String staticColumn;

        Slot(String nameColumn, String staticColumn) {
            this.nameColumn = nameColumn;
            this.staticColumn = staticColumn;
        }
    }

    /**
     * @param name empty if it isn't set
     */
    public record Branding(
            String name, @Nullable StoredImage icon, @Nullable StoredImage thumbnail, String thumbnailDescription) {
    }

    private final JdbcClient jdbc;

    InstanceBrandingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Branding find() {
        return jdbc.sql("""
                        SELECT name, icon_name, icon_static_name, thumbnail_name,
                               thumbnail_static_name, thumbnail_description
                        FROM instance_branding
                        """)
                .query((rs, _) -> new Branding(
                        rs.getString("name"),
                        image(rs, Slot.ICON).orElse(null),
                        image(rs, Slot.THUMBNAIL).orElse(null),
                        rs.getString("thumbnail_description")))
                .single();
    }

    /**
     * @throws IllegalStateException if the table's row is missing
     */
    public void saveName(String name, Instant at) {
        var updated = jdbc.sql("""
                        UPDATE instance_branding SET name = :name, updated_at = :at
                        """)
                .param("name", name)
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .update();
        checkUpdated(updated);
    }

    /**
     * Holds the row until the caller's transaction ends, so that of two changes at once, the second sees the image the
     * first saved and its files aren't left behind.
     */
    public Optional<StoredImage> lockImage(Slot slot) {
        return jdbc.sql("SELECT " + slot.nameColumn + ", " + slot.staticColumn + " FROM instance_branding FOR UPDATE")
                .query((rs, _) -> image(rs, slot))
                .optional()
                .flatMap(image -> image);
    }

    /**
     * @param image null to remove it
     * @throws IllegalStateException if the table's row is missing, so that the caller deletes the image it stored
     *                               rather than reporting one that wasn't saved
     */
    public void saveImage(Slot slot, @Nullable StoredImage image, String description, Instant at) {
        var statement = switch (slot) {
            case ICON -> jdbc.sql("""
                    UPDATE instance_branding SET icon_name = :name, icon_static_name = :staticName, updated_at = :at
                    """);
            case THUMBNAIL -> jdbc.sql("""
                    UPDATE instance_branding SET thumbnail_name = :name, thumbnail_static_name = :staticName,
                           thumbnail_description = :description, updated_at = :at
                    """).param("description", description);
        };
        var updated = statement
                .param("name", image == null ? null : image.name())
                .param("staticName", image == null ? null : image.staticName())
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .update();
        checkUpdated(updated);
    }

    public boolean saveThumbnailDescription(String description, Instant at) {
        return jdbc.sql("""
                        UPDATE instance_branding SET thumbnail_description = :description, updated_at = :at
                        WHERE thumbnail_name IS NOT NULL
                        """)
                .param("description", description)
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .update() == 1;
    }

    private static void checkUpdated(int updated) {
        if (updated != 1) {
            throw new IllegalStateException("instance_branding should have one row, and has " + updated);
        }
    }

    private static Optional<StoredImage> image(ResultSet rs, Slot slot) throws SQLException {
        var name = rs.getString(slot.nameColumn);
        return name == null ? Optional.empty() : Optional.of(new StoredImage(name, rs.getString(slot.staticColumn)));
    }
}
