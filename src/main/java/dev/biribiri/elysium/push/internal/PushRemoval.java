package dev.biribiri.elysium.push.internal;

import dev.biribiri.elysium.actor.ActorDataRemoval;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Removes deleted accounts' Web Push subscriptions and settings.
 */
@Component
class PushRemoval implements ActorDataRemoval {

    private final PushSubscriptionRepository subscriptions;
    private final PushSettingRepository settings;

    PushRemoval(PushSubscriptionRepository subscriptions, PushSettingRepository settings) {
        this.subscriptions = subscriptions;
        this.settings = settings;
    }

    /**
     * Deleting an account already revokes its tokens, which deletes their subscriptions, but this doesn't rely on it.
     */
    @Override
    public void removeForDeleted(UUID actorId) {
        subscriptions.removeForActor(actorId);
        settings.remove(actorId);
    }

    /**
     * Only local accounts subscribe or have settings.
     */
    @Override
    public void removeForDomain(String domain) {
    }
}
