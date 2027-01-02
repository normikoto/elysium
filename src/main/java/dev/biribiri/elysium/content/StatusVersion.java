package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One version of a status, as it was before an edit, or as it is now.
 *
 * @param text        the source text, as {@link Status#text} has it
 * @param language    the language code, or null if not set
 * @param since       when this version became current: when the status was published, or edited
 * @param pollOptions its poll's options, or null if it had no poll, or it's from before the upgrade that added polls
 * @param emojiIds    the custom emoji it showed, some of which can be gone since
 * @param quotedUri   what it quoted, or null if it quoted nothing, or it's from before the upgrade that added this. The
 *                    status can quote something else now, or nothing
 */
public record StatusVersion(
        String text, String content, String spoilerText, @Nullable String language, boolean sensitive, Instant since,
        @Nullable List<String> pollOptions, List<UUID> emojiIds, @Nullable URI quotedUri) {

    public StatusVersion {
        pollOptions = pollOptions == null ? null : List.copyOf(pollOptions);
        emojiIds = emojiIds == null ? List.of() : List.copyOf(emojiIds);
    }

    static StatusVersion current(
            Status status, @Nullable List<String> pollOptions, List<UUID> emojiIds, @Nullable URI quotedUri) {
        return new StatusVersion(
                status.text(),
                status.content(),
                status.spoilerText(),
                status.language(),
                status.sensitive(),
                status.editedAt() == null ? status.publishedAt() : status.editedAt(),
                pollOptions,
                emojiIds,
                quotedUri);
    }
}
