/**
 * Machine translation, through whichever provider the admin sets up. It takes text and languages, and doesn't know what
 * they belong to, so a caller has to decide first whether the text may be sent to a third party.
 */
@ApplicationModule(allowedDependencies = {"ratelimit", "text"})
@NullMarked
package dev.biribiri.elysium.translation;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
