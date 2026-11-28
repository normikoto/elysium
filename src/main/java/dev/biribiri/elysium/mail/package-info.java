/**
 * Sending email through the SMTP server that {@code spring.mail.*} configures. Only sign-ups send any so far.
 */
@ApplicationModule(allowedDependencies = {})
@NullMarked
package dev.biribiri.elysium.mail;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
