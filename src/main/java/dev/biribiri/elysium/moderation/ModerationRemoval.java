package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.ActorDataRemoval;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Removes the reports by and about deleted actors, their warnings, and those of a blocked server's actors. A block on a deleted account's
 * email address stays, without saying whose it was.
 */
@Component
class ModerationRemoval implements ActorDataRemoval {

    private final Reports reports;
    private final CanonicalEmailBlocks emailBlocks;
    private final Warnings warnings;

    ModerationRemoval(Reports reports, CanonicalEmailBlocks emailBlocks, Warnings warnings) {
        this.warnings = warnings;
        this.reports = reports;
        this.emailBlocks = emailBlocks;
    }

    @Override
    public void removeForDeleted(UUID actorId) {
        reports.removeForActor(actorId);
        emailBlocks.forgetAccount(actorId);
        warnings.removeForActor(actorId);
    }

    @Override
    public void removeForDomain(String domain) {
        reports.removeForDomain(domain);
    }
}
