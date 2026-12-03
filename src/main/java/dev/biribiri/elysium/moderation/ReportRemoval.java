package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.ActorDataRemoval;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Removes the reports by and about deleted actors, and those of a blocked server's actors.
 */
@Component
class ReportRemoval implements ActorDataRemoval {

    private final Reports reports;

    ReportRemoval(Reports reports) {
        this.reports = reports;
    }

    @Override
    public void removeForDeleted(UUID actorId) {
        reports.removeForActor(actorId);
    }

    @Override
    public void removeForDomain(String domain) {
        reports.removeForDomain(domain);
    }
}
