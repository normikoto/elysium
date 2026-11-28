/**
 * The public HTML pages: the front page, profiles, and statuses, and following from them.
 */
@ApplicationModule(allowedDependencies = {"actor", "auth", "content", "graph", "moderation", "ratelimit", "text", "timeline"})
@NullMarked
package dev.biribiri.elysium.web;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
