package dev.biribiri.elysium.content;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.content.internal.StatusRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Finds statuses by their words, and hashtags by their names and how much they're used.
 */
@Service
public class StatusSearch {

    private final StatusRepository statuses;

    StatusSearch(StatusRepository statuses) {
        this.statuses = statuses;
    }

    /**
     * Finds statuses by their words, as {@link StatusRepository#search} explains. Only a status's text and content warning
     * are searched, as whole words in any language.
     *
     * @param query     words, in quotes for a phrase, with {@code OR} between alternatives and {@code -} before what
     *                  mustn't be there
     * @param accountId only find this account's statuses, if it's given
     * @param offset    how many matches to skip, after the page's cursors
     */
    public List<Status> search(UUID viewer, String query, Optional<UUID> accountId, IdPage page, int offset) {
        return statuses.search(viewer, query, accountId.orElse(null), page, offset);
    }

    /**
     * Finds hashtags by the start of their name. The prefix itself comes first, even when nothing uses it, as on Mastodon,
     * so that a client can open its timeline or offer it while someone's writing. Then come the others that public
     * statuses here use, most used first. The offset counts the prefix too, so pages never repeat it.
     *
     * @param prefix a normalized name
     */
    public List<String> searchTags(String prefix, int limit, int offset) {
        if (limit <= 0) {
            return List.of();
        }
        if (offset > 0) {
            return statuses.searchTags(prefix, limit, offset - 1);
        }
        var found = new ArrayList<String>(limit);
        found.add(prefix);
        found.addAll(statuses.searchTags(prefix, limit - 1, 0));
        return found;
    }

    /**
     * How much each hashtag was used on each of the last {@code days} days, today first, counting public statuses stored
     * here. A day it wasn't used has zeros.
     */
    public Map<String, List<TagDay>> findTagHistory(Collection<String> names, int days) {
        var today = LocalDate.now(ZoneOffset.UTC);
        var first = today.minusDays(days - 1L);
        var used = statuses.tagDays(names, first.atStartOfDay(ZoneOffset.UTC).toInstant());
        var history = new HashMap<String, List<TagDay>>();
        for (var name : names) {
            history.put(name, TagDay.lastDays(today, days, used.getOrDefault(name, List.of())));
        }
        return history;
    }
}
