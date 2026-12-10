package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.DomainAllow;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's Admin::DomainAllow entity.
 */
@Schema(name = "AdminDomainAllow", description = "Mastodon's Admin::DomainAllow entity.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record DomainAllowResponse(String id, String domain, String createdAt) {

    static DomainAllowResponse from(DomainAllow allow) {
        return new DomainAllowResponse(allow.id().toString(), allow.domain(), ApiTimestamps.format(allow.createdAt()));
    }
}
