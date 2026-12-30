/**
 * The client-facing REST API, compatible with Mastodon clients.
 */
@ApplicationModule(allowedDependencies = {"actor", "announcement", "auth", "backup", "content", "graph", "moderation", "notification", "push", "text", "timeline", "translation"})
package dev.biribiri.elysium.api;

import org.springframework.modulith.ApplicationModule;
