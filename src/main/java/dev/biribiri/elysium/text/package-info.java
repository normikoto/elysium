/**
 * Turns the plain text and Markdown that people write into HTML, and makes HTML from other servers safe to show.
 * Statuses and profiles both use it, so that their links look and count the same.
 */
@ApplicationModule(allowedDependencies = {})
@NullMarked
package dev.biribiri.elysium.text;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
