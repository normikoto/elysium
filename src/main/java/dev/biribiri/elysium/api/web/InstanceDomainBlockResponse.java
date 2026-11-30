package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.DomainBlock;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@Schema(name = "DomainBlock", description = "A publicly listed domain suspension.")
record InstanceDomainBlockResponse(String domain, String digest, String severity, @Nullable String comment) {

    static InstanceDomainBlockResponse from(String domain) {
        return new InstanceDomainBlockResponse(domain, DomainBlockResponse.digest(domain),
                DomainBlock.Severity.SUSPEND.value(), null);
    }
}
