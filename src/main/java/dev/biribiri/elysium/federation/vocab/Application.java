package dev.biribiri.elysium.federation.vocab;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.actor.InstanceActor;
import dev.biribiri.elysium.actor.InstanceBranding;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;

/**
 * The actor document for the server itself.
 */
@Schema(name = "ApplicationActor", description = "The ActivityPub actor document for the server itself.")
public record Application(
        @JsonProperty("@context") List<?> context,
        URI id,
        String type,
        String preferredUsername,
        String name,
        @JsonInclude(JsonInclude.Include.NON_NULL) Person.@Nullable Image icon,
        String webfinger,
        URI url,
        URI inbox,
        URI outbox,
        boolean manuallyApprovesFollowers,
        Endpoints endpoints,
        PublicKey publicKey,
        List<Multikey> assertionMethod
) {

    /**
     * @param sharedInbox  this server's shared inbox
     * @param withMlDsaKey whether to publish the ML-DSA-44 key, which Fedify can't read an actor document with
     * @param branding     the server's name and icon, which servers show for it as they would a user's
     */
    public static Application from(
            InstanceActor actor, URI sharedInbox, boolean withMlDsaKey, InstanceBranding.Current branding) {
        var icon = branding.iconUrl();
        var ed25519 = Multikey.ed25519(actor.proofKeyId(), actor.uri(), actor.proofPublicKeys().ed25519Pem());
        return new Application(
                ActivityStreams.ACTOR_CONTEXT,
                actor.uri(),
                "Application",
                actor.username(),
                branding.name(),
                icon == null ? null : new Person.Image("Image", "image/webp", icon),
                actor.address(),
                actor.url(),
                actor.inboxUri(),
                actor.outboxUri(),
                // Nobody should be following the server itself.
                true,
                new Endpoints(sharedInbox),
                new PublicKey(actor.publicKeyId(), actor.uri(), actor.publicKeyPem()),
                withMlDsaKey
                        ? List.of(ed25519, Multikey.mlDsa44(
                                actor.mlDsaProofKeyId(), actor.uri(), actor.proofPublicKeys().mlDsa44Pem()))
                        : List.of(ed25519));
    }
}
