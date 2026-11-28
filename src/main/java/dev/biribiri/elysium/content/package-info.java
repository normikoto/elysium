/**
 * Posts, likes, boosts, mentions, and media.
 */
@ApplicationModule(allowedDependencies = {"actor", "graph", "media", "text"})
@NullMarked
package dev.biribiri.elysium.content;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
