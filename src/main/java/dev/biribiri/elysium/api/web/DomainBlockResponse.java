package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.DomainBlock;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Mastodon's Admin::DomainBlock entity. The list of blocks is never published, so there's no public comment, and nothing
 * to obfuscate.
 */
@Schema(name = "AdminDomainBlock", description = """
        Mastodon's Admin::DomainBlock entity. `severity` is `suspend` or `noop`. A suspension sets both `reject_media` \
        and `reject_reports` to true. A `noop` block always has `reject_reports` set to false.

        `obfuscate` is always false, and `public_comment` is always null.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record DomainBlockResponse(
        String id,
        String domain,
        String digest,
        String createdAt,
        String severity,
        boolean rejectMedia,
        boolean rejectReports,
        @Nullable String privateComment,
        @Nullable String publicComment,
        boolean obfuscate
) {

    static DomainBlockResponse from(DomainBlock block) {
        return new DomainBlockResponse(
                block.id().toString(),
                block.domain(),
                digest(block.domain()),
                ApiTimestamps.format(block.createdAt()),
                block.severity().value(),
                block.rejectsMedia(),
                block.severity() == DomainBlock.Severity.SUSPEND,
                block.privateComment(),
                null,
                false);
    }

    private static String digest(String domain) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(domain.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
