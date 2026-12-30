package dev.biribiri.elysium.backup.internal;

import dev.biribiri.elysium.media.MediaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The backups' archives, in a folder of the media directory, so that it's the only one that has to persist. The server
 * never serves that folder under {@code /media}. If an admin's proxy serves the media directory itself, the archives are
 * only reachable by their IDs, which are random and only given to their owners.
 */
@Component
public class BackupFiles {

    private static final Logger log = LoggerFactory.getLogger(BackupFiles.class);

    private static final String FINISHED = ".zip";
    private static final String TEMPORARY = ".zip.tmp";

    private final Path directory;

    BackupFiles(MediaProperties media) {
        this.directory = media.directory().resolve("backups");
    }

    public Path of(UUID id) {
        return directory.resolve(id + FINISHED);
    }

    /**
     * Whether a finished backup's archive is gone, which is false if the folder can't be read.
     */
    public boolean isMissing(UUID id) {
        return Files.notExists(of(id));
    }

    /**
     * Where to write a backup's archive until {@link #finish}. Each run of its job writes the same file, so a run that was
     * cut off leaves nothing extra behind.
     */
    public Path temporary(UUID id) throws IOException {
        Files.createDirectories(directory);
        return directory.resolve(id + TEMPORARY);
    }

    public void finish(UUID id) throws IOException {
        Files.move(temporary(id), of(id), StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Safe to repeat, and for a backup with no files. A file that can't be deleted is found again by the cleanup.
     */
    public void delete(UUID id) {
        for (var suffix : List.of(FINISHED, TEMPORARY)) {
            try {
                Files.deleteIfExists(directory.resolve(id + suffix));
            } catch (IOException e) {
                log.warn("Couldn't delete the archive of backup {}", id, e);
            }
        }
    }

    /**
     * @return the backups that have a file, finished or not
     */
    public Set<UUID> all() throws IOException {
        if (!Files.isDirectory(directory)) {
            return Set.of();
        }
        try (var files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.matches("[0-9a-f-]{36}\\.zip(\\.tmp)?"))
                    .map(name -> UUID.fromString(name.substring(0, 36)))
                    .collect(Collectors.toSet());
        }
    }
}
