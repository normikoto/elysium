/**
 * Counting attempts per client, for any module that has to limit them.
 */
@ApplicationModule(allowedDependencies = "actor")
@NullMarked
package dev.biribiri.elysium.ratelimit;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
