package dev.biribiri.elysium.backup;

import dev.biribiri.elysium.media.Images;
import dev.biribiri.elysium.media.MediaFiles;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The archive a backup is being written to.
 */
public final class BackupZip implements AutoCloseable {

    /**
     * Writes one file's content.
     */
    @FunctionalInterface
    public interface Content {
        void writeTo(OutputStream out) throws IOException;
    }

    private static final Logger log = LoggerFactory.getLogger(BackupZip.class);

    private final ZipOutputStream zip;
    private final MediaFiles media;
    private final String mediaUrl;

    /**
     * @param baseUrl the server's, which its own media's URLs start with
     */
    BackupZip(OutputStream out, MediaFiles media, URI baseUrl) {
        this.zip = new ZipOutputStream(out);
        this.media = media;
        this.mediaUrl = baseUrl.resolve(Images.PATH).toString();
    }

    /**
     * @param content can close what it's given, as JSON writers do, without ending the archive
     */
    public void add(String name, Content content) throws IOException {
        zip.setLevel(Deflater.DEFAULT_COMPRESSION);
        zip.putNextEntry(new ZipEntry(name));
        content.writeTo(new FilterOutputStream(zip) {
            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                out.write(bytes, offset, length);
            }

            @Override
            public void close() {
            }
        });
        zip.closeEntry();
    }

    /**
     * Adds one of this server's media files. One that's missing is left out, since the rest of the backup is still worth
     * having.
     *
     * @param fileName from {@link #mediaFileAt}
     */
    public void addMedia(String name, String fileName) throws IOException {
        try (var in = media.open(fileName)) {
            // Images, video, and audio are compressed already, so deflating them again would only spend time.
            zip.setLevel(Deflater.NO_COMPRESSION);
            zip.putNextEntry(new ZipEntry(name));
            in.transferTo(zip);
            zip.closeEntry();
        } catch (NoSuchFileException e) {
            log.warn("Leaving {} out of a backup, since it isn't in the media directory", fileName);
        }
    }

    /**
     * @return the name of the media file that this server serves at a URL, or null if it isn't one
     */
    public @Nullable String mediaFileAt(String url) {
        return url.startsWith(mediaUrl) ? url.substring(mediaUrl.length()) : null;
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }
}
