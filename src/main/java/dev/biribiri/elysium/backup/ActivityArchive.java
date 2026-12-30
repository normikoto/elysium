package dev.biribiri.elysium.backup;

import dev.biribiri.elysium.actor.Actor;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * Writes the part of a backup that's in ActivityStreams: the account's profile, posts, favourites, and bookmarks, with
 * their media. {@code federation} implements it, since those types stay there.
 */
public interface ActivityArchive {

    /**
     * @param progress told how many posts have been written, every so often
     */
    void write(Actor account, BackupZip zip, IntConsumer progress) throws IOException;
}
