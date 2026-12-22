package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.InvalidIpBlockException;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * The admin page for IP blocks. Everything under {@code /admin} is limited to admins and needs a CSRF token, through the
 * security configuration.
 */
@Controller
class IpBlockPagesController {

    private static final String PATH = "/admin/ip-blocks";
    private static final int PAGE_SIZE = 200;

    private final IpBlocks blocks;

    IpBlockPagesController(IpBlocks blocks) {
        this.blocks = blocks;
    }

    @GetMapping(PATH)
    String list(
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            Model model,
            HttpServletRequest request) {
        return page(Ids.parse(maxId).orElse(null), model, request);
    }

    @PostMapping(PATH)
    String add(
            @RequestParam(required = false) @Nullable String ip,
            @RequestParam(required = false) @Nullable String severity,
            @RequestParam(required = false) @Nullable String comment,
            @RequestParam(required = false) @Nullable String expires,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        try {
            var expiry = expiry(expires);
            blocks.create(ip, IpBlock.Severity.fromValue(severity), comment, expiry == null ? null : expiry.at(),
                    request.getRemoteAddr());
            return "redirect:" + PATH;
        } catch (InvalidIpBlockException e) {
            model.addAttribute("ip", ip);
            // Otherwise, correcting a typo would save a weaker or shorter block than the one that was chosen.
            model.addAttribute("severity", severity);
            model.addAttribute("expires", expires);
            model.addAttribute("comment", comment);
            return refused(e, model, request, response);
        }
    }

    /**
     * A block that someone else has removed meanwhile is left removed.
     */
    @PostMapping(PATH + "/{id}")
    String change(
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String severity,
            @RequestParam(required = false) @Nullable String comment,
            @RequestParam(required = false) @Nullable String expires,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        try {
            var newSeverity = IpBlock.Severity.fromValue(severity);
            var expiry = expiry(expires);
            Ids.parse(id).ifPresent(block ->
                    blocks.update(block, null, newSeverity, comment, expiry, request.getRemoteAddr()));
            return "redirect:" + PATH;
        } catch (InvalidIpBlockException e) {
            return refused(e, model, request, response);
        }
    }

    /**
     * Someone else may have removed it already, which is the outcome that was asked for.
     */
    @PostMapping(PATH + "/{id}/delete")
    String remove(@PathVariable String id) {
        Ids.parse(id).ifPresent(blocks::delete);
        return "redirect:" + PATH;
    }

    /**
     * Reads one of the times the forms offer, which are Mastodon's.
     *
     * @return null for anything else, which keeps a block's expiry as it is, and is never for a new one
     */
    private static IpBlocks.@Nullable Expiry expiry(@Nullable String value) {
        var days = switch (value) {
            case "1d" -> 1;
            case "2w" -> 14;
            case "1m" -> 30;
            case "6m" -> 182;
            case "1y" -> 365;
            case "3y" -> 3 * 365;
            case null, default -> 0;
        };
        if (days > 0) {
            return new IpBlocks.Expiry(Instant.now().plus(Duration.ofDays(days)));
        }
        return "never".equals(value) ? new IpBlocks.Expiry(null) : null;
    }

    private String refused(
            InvalidIpBlockException e, Model model, HttpServletRequest request, HttpServletResponse response) {
        response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
        model.addAttribute("error", e.getMessage());
        return page(null, model, request);
    }

    private String page(@Nullable UUID maxId, Model model, HttpServletRequest request) {
        var page = new IdPage(PAGE_SIZE, maxId, null, null);
        var found = blocks.list(page);
        model.addAttribute("ownAddress", request.getRemoteAddr());
        model.addAttribute("blocks", found.stream().map(Row::from).toList());
        model.addAttribute("older", found.size() == page.limit() ? found.getLast().id() : null);
        model.addAttribute("maxCommentLength", IpBlocks.MAX_COMMENT_LENGTH);
        return "admin-ip-blocks";
    }

    /**
     * @param severity as the API gives it, which the form's options use
     */
    record Row(UUID id, String range, String severity, String comment, String createdAt, @Nullable String expiresAt) {

        static Row from(IpBlock block) {
            return new Row(
                    block.id(),
                    block.range().toString(),
                    block.severity().value(),
                    block.comment(),
                    seconds(block.createdAt()),
                    block.expiresAt() == null ? null : seconds(block.expiresAt()));
        }

        private static String seconds(Instant instant) {
            return instant.truncatedTo(ChronoUnit.SECONDS).toString();
        }
    }
}
