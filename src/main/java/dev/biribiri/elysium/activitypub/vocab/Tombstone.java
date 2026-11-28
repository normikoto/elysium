package dev.biribiri.elysium.activitypub.vocab;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.content.DeletedStatus;
import org.jspecify.annotations.Nullable;

import java.net.URI;

/**
 * What's in place of a deleted status or actor.
 *
 * @param context null when this is part of an activity, which has the {@code @context} for both
 * @param deleted when it was deleted, or null when this is part of an activity, which doesn't need it
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Tombstone(
        @JsonProperty("@context") @Nullable String context,
        URI id,
        String type,
        String formerType,
        @Nullable String deleted
) {

    public static Tombstone from(DeletedStatus status) {
        return new Tombstone(
                ActivityStreams.CONTEXT,
                status.uri(),
                "Tombstone",
                "Note",
                ActivityStreams.timeOrNull(status.deletedAt()));
    }

    /**
     * @param actor a deleted actor
     */
    public static Tombstone from(Actor actor) {
        return ofDeleted(actor.uri(), "Person", actor);
    }

    /**
     * What's in place of each status of a deleted actor. This is the same for any ID, so it doesn't say whether one existed.
     *
     * @param author a deleted actor
     */
    public static Tombstone ofStatus(URI statusUri, Actor author) {
        return ofDeleted(statusUri, "Note", author);
    }

    private static Tombstone ofDeleted(URI uri, String formerType, Actor actor) {
        return new Tombstone(
                ActivityStreams.CONTEXT,
                uri,
                "Tombstone",
                formerType,
                ActivityStreams.timeOrNull(actor.deletedAt()));
    }

    static Tombstone inActivity(URI statusUri) {
        return new Tombstone(null, statusUri, "Tombstone", "Note", null);
    }
}
