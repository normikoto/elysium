/**
 * Relationships between actors: follows, blocks, mutes, private memos, and the lists that users sort the accounts they
 * follow into. Local accounts' follows of hashtags are here too.
 */
@ApplicationModule(allowedDependencies = {"actor", "jobs"})
@NullMarked
package dev.biribiri.elysium.graph;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
