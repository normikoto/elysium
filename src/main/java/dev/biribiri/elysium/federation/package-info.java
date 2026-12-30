/**
 * Federation with other servers: ActivityPub, and the WebFinger and NodeInfo endpoints that other servers use to find
 * actors here and to learn about this server. ActivityStreams types stay inside this module, and the core modules never
 * depend on it: inbound activities call into them, and outbound activities are built from the events they publish.
 *
 * <p>{@code webfinger} and {@code nodeinfo} hold those protocols, both what this server answers and what it asks of
 * others. The other subpackages are ActivityPub's, apart from {@code http}, which every request to another server goes
 * through, and {@code media} and {@code links}, which download other servers' files and verify the links on profiles.
 */
@ApplicationModule(allowedDependencies = {"actor", "actor::signing", "backup", "content", "graph", "http", "jobs", "mail", "moderation", "ratelimit", "text"})
package dev.biribiri.elysium.federation;

import org.springframework.modulith.ApplicationModule;
