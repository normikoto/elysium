/**
 * Home, list, and public feeds, and how far a user has read in them.
 */
@ApplicationModule(allowedDependencies = {"actor", "content", "graph"})
@NullMarked
package dev.biribiri.elysium.timeline;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
