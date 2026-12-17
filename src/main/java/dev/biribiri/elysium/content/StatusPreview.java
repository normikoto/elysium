package dev.biribiri.elysium.content;

import dev.biribiri.elysium.actor.Actor;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * What a draft would look like if it were posted. None of it is stored, so it holds what would otherwise be found by the
 * status's ID.
 *
 * @param status               the status, whose ID and URI lead nowhere
 * @param mentions             the accounts it shows as mentioned
 * @param tags                 the names of its hashtags
 * @param emojis               the custom emoji it uses
 * @param media                its attachments, in order, which are still unattached uploads
 * @param translationLanguages the languages it has text in besides its own
 * @param poll                 its poll, which nobody has voted in, or null if it has none
 * @param quote                its quote, in the state it would start in, or null if it has none
 */
public record StatusPreview(
        Status status,
        List<Actor> mentions,
        List<String> tags,
        List<CustomEmoji> emojis,
        List<MediaAttachment> media,
        List<String> translationLanguages,
        @Nullable Poll poll,
        @Nullable StatusQuote quote
) {

    public StatusPreview {
        mentions = List.copyOf(mentions);
        tags = List.copyOf(tags);
        emojis = List.copyOf(emojis);
        media = List.copyOf(media);
        translationLanguages = List.copyOf(translationLanguages);
    }
}
