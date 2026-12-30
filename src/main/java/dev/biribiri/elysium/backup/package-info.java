/**
 * Archives of what an account has here, which its owner can download: posts, media, favourites, bookmarks, and who it
 * follows, blocks, and mutes. The posts are written in ActivityStreams, which {@code federation} does through {@link
 * dev.biribiri.elysium.backup.ActivityArchive}, so that this module doesn't depend on it.
 */
@ApplicationModule(allowedDependencies = {"actor", "graph", "jobs", "media"})
@NullMarked
package dev.biribiri.elysium.backup;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
