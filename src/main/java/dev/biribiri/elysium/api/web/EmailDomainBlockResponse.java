package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.EmailDomainBlock;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Admin::EmailDomainBlock entity.
 */
@Schema(name = "AdminEmailDomainBlock", description = "Mastodon's Admin::EmailDomainBlock entity.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record EmailDomainBlockResponse(
        String id,
        @Schema(description = "The blocked domain, which covers its subdomains.", example = "mail.example")
        String domain,
        String createdAt,
        @Schema(description = "Always empty, since sign-up attempts aren't counted.") List<Object> history,
        @Schema(description = "Whether sign-ups wait for an admin instead of being refused.")
        boolean allowWithApproval) {

    static EmailDomainBlockResponse from(EmailDomainBlock block) {
        return new EmailDomainBlockResponse(
                block.id().toString(),
                block.domain(),
                ApiTimestamps.format(block.createdAt()),
                List.of(),
                block.allowWithApproval());
    }
}
