/**
 * Local and remote actors, their profiles and keys, and the server's background.
 */
@ApplicationModule(allowedDependencies = {"jobs", "media", "text"})
@NullMarked
package dev.biribiri.elysium.actor;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
