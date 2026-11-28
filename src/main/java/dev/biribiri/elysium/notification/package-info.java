/** Notifications and direct-message conversations. */
@ApplicationModule(allowedDependencies = {"actor", "auth", "content", "graph", "moderation", "timeline"})
@NullMarked
package dev.biribiri.elysium.notification;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
