package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A report to this server's admins about an account.
 *
 * @param reporterId  who reported it: a local account, or for a report from another server, whoever sent it there,
 *                    usually that server's instance actor
 * @param comment     plain text, empty for none
 * @param forwarded   whether it was sent on to the target's server
 * @param activityUri the {@code Flag} it came in, for a report from another server, or null
 * @param assignedTo  the admin handling it, or null
 * @param resolvedBy  the admin who resolved it, or null if it isn't resolved or that admin's account is gone
 * @param resolvedAt  null while it's open
 * @param statusIds   the target's statuses that it's about, oldest first, leaving out those that have gone since
 * @param ruleIds     the server's rules that it cites, in their order, deleted ones included. Empty unless its category
 *                    is {@link ReportCategory#VIOLATION}.
 */
public record Report(
        UUID id,
        UUID reporterId,
        UUID targetId,
        String comment,
        ReportCategory category,
        boolean forwarded,
        @Nullable String activityUri,
        @Nullable UUID assignedTo,
        @Nullable UUID resolvedBy,
        Instant createdAt,
        Instant updatedAt,
        @Nullable Instant resolvedAt,
        List<UUID> statusIds,
        List<UUID> ruleIds) {

    public boolean isResolved() {
        return resolvedAt != null;
    }

    public boolean isRemote() {
        return activityUri != null;
    }

    public Report withStatusAndRuleIds(List<UUID> statusIds, List<UUID> ruleIds) {
        return new Report(id, reporterId, targetId, comment, category, forwarded, activityUri, assignedTo, resolvedBy,
                createdAt, updatedAt, resolvedAt, List.copyOf(statusIds), List.copyOf(ruleIds));
    }

    /**
     * @return the accounts it names, for loading them with it
     */
    public Stream<UUID> accountIds() {
        return Stream.of(reporterId, targetId, assignedTo, resolvedBy).filter(Objects::nonNull);
    }
}
