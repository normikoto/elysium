package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;

/**
 * An attachment of a status from another server, as its server described it. None of this has been checked against the
 * file, which isn't fetched here.
 *
 * @param url         where its server has it, an HTTP or HTTPS URL
 * @param type        what its server says it is
 * @param mediaType   the type its server gave, or null
 * @param description its {@code name}, which is HTML that hasn't been sanitized, or null
 * @param blurhash    or null
 * @param focus       or null
 * @param rejected    whether an admin's filter on its author or their server keeps it from being downloaded
 */
public record RemoteAttachment(URI url, AttachmentType type, @Nullable String mediaType, @Nullable String description,
                               @Nullable Integer width, @Nullable Integer height, @Nullable String blurhash,
                               @Nullable Focus focus, boolean rejected) {

    public RemoteAttachment {
        Objects.requireNonNull(url);
        Objects.requireNonNull(type);
    }

    /**
     * One that isn't rejected.
     */
    public RemoteAttachment(URI url, AttachmentType type, @Nullable String mediaType, @Nullable String description,
                            @Nullable Integer width, @Nullable Integer height, @Nullable String blurhash,
                            @Nullable Focus focus) {
        this(url, type, mediaType, description, width, height, blurhash, focus, false);
    }

    public RemoteAttachment rejected(boolean rejected) {
        return new RemoteAttachment(url, type, mediaType, description, width, height, blurhash, focus, rejected);
    }
}
