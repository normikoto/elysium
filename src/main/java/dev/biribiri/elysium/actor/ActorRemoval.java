package dev.biribiri.elysium.actor;

import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Removes the profiles, moves, app settings, and days of use that this module keeps about deleted actors and blocked servers.
 */
@Component
class ActorRemoval implements ActorDataRemoval {

    private final ProfileService profiles;
    private final AccountMigrations migrations;
    private final ActiveAccounts activeAccounts;
    private final AppSettings appSettings;

    ActorRemoval(ProfileService profiles, AccountMigrations migrations, ActiveAccounts activeAccounts,
                 AppSettings appSettings) {
        this.profiles = profiles;
        this.migrations = migrations;
        this.activeAccounts = activeAccounts;
        this.appSettings = appSettings;
    }

    @Override
    public void removeForDeleted(UUID actorId) {
        profiles.removeAll(actorId);
        migrations.removeForActor(actorId);
        activeAccounts.removeForActor(actorId);
        appSettings.removeForActor(actorId);
    }

    @Override
    public void removeForDomain(String domain) {
        profiles.removeForDomain(domain);
        migrations.removeForDomain(domain);
    }
}
