package dev.biribiri.elysium.federation.outbound;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.federation.vocab.Announce;
import dev.biribiri.elysium.federation.vocab.Create;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds the activities that an account's statuses are listed as, in its outbox and its backups.
 */
@Service
public class OutboxItems {

    private final Notes notes;
    private final ActorService actors;

    OutboxItems(Notes notes, ActorService actors) {
        this.notes = notes;
        this.actors = actors;
    }

    /**
     * The IDs of the statuses that these boost, for the caller to find those that can be shown.
     */
    public static List<UUID> boostedBy(List<Status> entries) {
        return entries.stream().map(Status::reblogOfId).filter(Objects::nonNull).toList();
    }

    /**
     * @param boosted the boosted statuses that can be shown. A boost of any other is left out, as is one whose author isn't
     *                active
     * @return {@code Create}s and {@code Announce}s without a {@code @context}, in the entries' order
     */
    public List<Object> of(Actor author, List<Status> entries, Collection<Status> boosted) {
        var notesById = notes.ofAll(author, entries.stream().filter(status -> !status.isReblog()).toList());
        var boostedById = boosted.stream().collect(Collectors.toMap(Status::id, Function.identity()));
        var boostedAuthors = actors.findByIds(boosted.stream().map(Status::actorId).distinct().toList()).stream()
                .filter(Actor::isActive)
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        var items = new ArrayList<Object>();
        for (var status : entries) {
            if (!status.isReblog()) {
                items.add(Create.of(Objects.requireNonNull(notesById.get(status.id()), "ofAll has every status"))
                        .withoutContext());
                continue;
            }
            var original = boostedById.get(status.reblogOfId());
            var originalAuthor = original == null ? null : boostedAuthors.get(original.actorId());
            if (original != null && originalAuthor != null) {
                items.add(Announce.fromHere(status.uri(), author, original.uri(), originalAuthor, status.visibility(),
                        status.publishedAt()).withoutContext());
            }
        }
        return items;
    }
}
