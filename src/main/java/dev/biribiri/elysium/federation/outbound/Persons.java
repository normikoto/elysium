package dev.biribiri.elysium.federation.outbound;

import dev.biribiri.elysium.federation.http.FederationProperties;
import dev.biribiri.elysium.federation.vocab.Person;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProofPublicKeys;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.content.CustomEmojis;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Builds a local actor's document, so that one that's fetched matches one that's delivered.
 */
@Service
public class Persons {

    private final ActorService actors;
    private final ProfileService profiles;
    private final CustomEmojis emojis;
    private final InstanceProperties instance;
    private final FederationProperties federation;

    Persons(
            ActorService actors, ProfileService profiles, CustomEmojis emojis, InstanceProperties instance,
            FederationProperties federation) {
        this.actors = actors;
        this.profiles = profiles;
        this.emojis = emojis;
        this.instance = instance;
        this.federation = federation;
    }

    public Person of(Actor actor) {
        return of(actor, profiles.find(actor.id()));
    }

    public Person of(Actor actor, Profile profile) {
        return Person.from(actor, profile, emojis.findLocalIn(profile.texts()).values(), proofKey(actor),
                federation.mlDsaProofs(), instance);
    }

    /**
     * @see Person#suspended
     */
    public Person suspended(Actor actor) {
        return Person.suspended(actor, proofKey(actor), federation.mlDsaProofs(), instance);
    }

    /**
     * @see Person#minimal
     */
    public Person minimal(Actor actor) {
        return Person.minimal(
                actor, profiles.find(actor.id()).bot(), proofKey(actor), federation.mlDsaProofs(), instance);
    }

    private @Nullable ProofPublicKeys proofKey(Actor actor) {
        return actors.findProofPublicKeys(actor).orElse(null);
    }
}
