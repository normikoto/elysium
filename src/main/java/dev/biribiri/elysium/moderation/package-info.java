/**
 * What admins use to keep order on this server: blocks on other servers and on IP addresses, reports, and the rules
 * people agree to. This decides what's blocked, and other modules enforce it: {@code federation} for servers, because this
 * module knows nothing about federation, and {@code auth} for addresses. It also keeps the list of servers in the bubble timeline, with the other lists of domains.
 */
@ApplicationModule(allowedDependencies = {"actor", "content", "jobs"})
@NullMarked
package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
