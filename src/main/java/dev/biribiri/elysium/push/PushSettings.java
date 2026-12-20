package dev.biribiri.elysium.push;

import dev.biribiri.elysium.push.internal.PushSettingRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * What an account chose for all of its push subscriptions, as Pleroma's notification settings keep it.
 */
@Service
public class PushSettings {

    private final PushSettingRepository settings;

    PushSettings(PushSettingRepository settings) {
        this.settings = settings;
    }

    /**
     * Whether the account's push messages leave out who sent each notification and what it says. Clients still fetch the
     * notification itself with the message's token and ID.
     */
    public boolean hidesContents(UUID actorId) {
        return settings.hidesContents(actorId);
    }

    public void hideContents(UUID actorId, boolean hide) {
        settings.hideContents(actorId, hide);
    }
}
