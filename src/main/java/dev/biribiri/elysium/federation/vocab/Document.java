package dev.biribiri.elysium.federation.vocab;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.MediaAttachment;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;

/**
 * An attachment of a status, as Mastodon sends one: a {@code Document} whatever it is, with the file's type in
 * {@code mediaType}.
 *
 * @param name       its description, as plain text, or null for none
 * @param focalPoint where to keep in view when it's cropped, as x and y from -1 to 1, or null for the middle
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Document(String type, @Nullable String mediaType, URI url, @Nullable String name,
                       @Schema(description = "BlurHash of the image preview or supplied thumbnail, when available.")
                       @Nullable String blurhash,
                       @Nullable Integer width, @Nullable Integer height, @Nullable List<Double> focalPoint) {

    public static Document of(MediaAttachment attachment, InstanceProperties instance) {
        return new Document(
                "Document",
                attachment.contentType(),
                attachment.url(instance),
                attachment.description(),
                attachment.blurhash(),
                attachment.width(),
                attachment.height(),
                attachment.focus() == null ? null : List.of(attachment.focus().x(), attachment.focus().y()));
    }
}
