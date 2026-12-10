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
 * The server's name, short description, icon, and thumbnail, in the one row of {@code instance_branding}.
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
     * @param name             empty if it isn't set
     * @param shortDescription empty if it isn't set
     */
    public record Branding(
            String name, String shortDescription, @Nullable StoredImage icon, @Nullable StoredImage thumbnail) {
    }

    private final JdbcClient jdbc;

    InstanceBrandingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Branding find() {
        return jdbc.sql("""
                        SELECT name, short_description, icon_name, icon_static_name, thumbnail_name,
                               thumbnail_static_name
                        FROM instance_branding
                        """)
                .query((rs, _) -> new Branding(
                        rs.getString("name"),
                        rs.getString("short_description"),
                        image(rs, Slot.ICON).orElse(null),
                        image(rs, Slot.THUMBNAIL).orElse(null)))
                .single();
    }

    /**
     * @throws IllegalStateException if the table's row is missing
     */
    public void saveText(String name, String shortDescription, Instant at) {
        var updated = jdbc.sql("""
                        UPDATE instance_branding SET name = :name, short_description = :shortDescription,
                                                     updated_at = :at
                        """)
                .param("name", name)
                .param("shortDescription", shortDescription)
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
    public void saveImage(Slot slot, @Nullable StoredImage image, Instant at) {
        var updated = jdbc.sql("UPDATE instance_branding SET " + slot.nameColumn + " = :name, " + slot.staticColumn
                        + " = :staticName, updated_at = :at")
                .param("name", image == null ? null : image.name())
                .param("staticName", image == null ? null : image.staticName())
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .update();
        checkUpdated(updated);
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
