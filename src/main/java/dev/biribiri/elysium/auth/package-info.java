/**
 * Local logins, OAuth, and HTTP security configuration.
 */
@ApplicationModule(allowedDependencies = {"actor", "content", "jobs", "mail", "moderation", "ratelimit"})
@NullMarked
package dev.biribiri.elysium.auth;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
