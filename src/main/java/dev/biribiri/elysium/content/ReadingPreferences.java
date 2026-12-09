package dev.biribiri.elysium.content;

import dev.biribiri.elysium.content.internal.ReadingPreferenceRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * How a local account wants statuses shown: which media is hidden, and whether content warnings start expanded. Apps
 * read these from Mastodon's preferences, which have no way to change them, so they're only changed on the settings page.
 */
@Service
public class ReadingPreferences {

    private final ReadingPreferenceRepository repository;

    ReadingPreferences(ReadingPreferenceRepository repository) {
        this.repository = repository;
    }

    /**
     * @param media          which media is hidden
     * @param expandSpoilers whether statuses with a content warning start expanded
     */
    public record Reading(MediaDisplay media, boolean expandSpoilers) {

        /**
         * What an account has until it chooses, and what someone who isn't logged in gets, as on Mastodon.
         */
        public static final Reading DEFAULTS = new Reading(MediaDisplay.DEFAULT, false);
    }

    public Reading find(UUID actorId) {
        return repository.find(actorId)
                .map(row -> new Reading(
                        MediaDisplay.fromValue(row.expandMedia()).orElse(MediaDisplay.DEFAULT), row.expandSpoilers()))
                .orElse(Reading.DEFAULTS);
    }

    public void set(UUID actorId, Reading reading) {
        repository.set(actorId, reading.media().value(), reading.expandSpoilers());
    }

    public void removeFor(UUID actorId) {
        repository.removeFor(actorId);
    }
}
