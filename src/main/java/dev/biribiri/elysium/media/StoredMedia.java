package dev.biribiri.elysium.media;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A file in the media directory, as it's served.
 *
 * @param previewName a still image that stands for it, or null. An image always has one, and video and audio only when
 *                    a thumbnail was given with it
 * @param contentType what it's served as, worked out from its bytes
 * @param size        in bytes
 * @param width       null for video and audio, which aren't decoded
 * @param blurhash    a blurred stand-in for the preview, or null when there's no preview
 */
public record StoredMedia(MediaKind kind, String name, @Nullable String previewName, String contentType, long size,
                          @Nullable Integer width, @Nullable Integer height, @Nullable Integer previewWidth,
                          @Nullable Integer previewHeight, @Nullable String blurhash) {

    public StoredMedia {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(name);
        Objects.requireNonNull(contentType);
    }
}
