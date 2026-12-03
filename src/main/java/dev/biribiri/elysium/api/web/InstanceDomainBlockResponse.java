package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.DomainBlock;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * Mastodon's DomainBlock entity, as the server lists its own blocks.
 *
 * @param comment always null
 */
@Schema(name = "DomainBlock", description = "A publicly listed domain suspension or limit.")
record InstanceDomainBlockResponse(String domain, String digest, String severity, @Nullable String comment) {

    static InstanceDomainBlockResponse from(DomainBlock block) {
        return new InstanceDomainBlockResponse(block.domain(), DomainBlockResponse.digest(block.domain()),
                block.severity().value(), null);
    }
}
