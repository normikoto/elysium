package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.DomainBlock;
import dev.biribiri.elysium.moderation.DomainBlockConflictException;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.moderation.InvalidDomainBlockException;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * The admin page for blocking servers. Everything under {@code /admin} is limited to admins and needs a CSRF token, through
 * the security configuration.
 */
@Controller
class DomainBlockPagesController {

    private static final String PATH = "/admin/domain-blocks";
    private static final int PAGE_SIZE = 200;

    private final DomainBlocks blocks;

    DomainBlockPagesController(DomainBlocks blocks) {
        this.blocks = blocks;
    }

    @GetMapping(PATH)
    String list(@RequestParam(name = "max_id", required = false) @Nullable String maxId, Model model) {
        model.addAttribute("domain", "");
        model.addAttribute("comment", "");
        return page(Ids.parse(maxId).orElse(null), model);
    }

    /**
     * A checkbox that isn't ticked isn't sent, so a missing {@code rejectMedia} means off.
     */
    @PostMapping(PATH)
    String add(
            @RequestParam(required = false) @Nullable String domain,
            @RequestParam(required = false) @Nullable String severity,
            @RequestParam(required = false) @Nullable String rejectMedia,
            @RequestParam(required = false) @Nullable String comment,
            Model model,
            HttpServletResponse response) {
        try {
            blocks.create(domain, severity(severity), rejectMedia != null, comment);
            return "redirect:" + PATH;
        } catch (InvalidDomainBlockException | DomainBlockConflictException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            model.addAttribute("domain", domain);
            model.addAttribute("comment", comment);
            return page(null, model);
        }
    }

    /**
     * A block that someone else has removed meanwhile is left removed. The form only offers known severities, so another
     * one changes nothing.
     */
    @PostMapping(PATH + "/{id}")
    String change(@PathVariable String id, @RequestParam(required = false) @Nullable String severity,
                  @RequestParam(required = false) @Nullable String rejectMedia) {
        try {
            var newSeverity = severity(severity);
            Ids.parse(id).flatMap(blocks::find).ifPresent(block ->
                    blocks.update(block.id(), newSeverity, rejectMedia != null, block.privateComment()));
        } catch (InvalidDomainBlockException _) {
            // The page's own forms can't send one, so it's ignored, as a change to a removed block is.
        }
        return "redirect:" + PATH;
    }

    /**
     * A missing severity is a suspension, which is what the form offers first.
     *
     * @throws InvalidDomainBlockException for a severity that isn't known, rather than guessing at more or less than was
     *                                     meant
     */
    private static DomainBlock.Severity severity(@Nullable String value) {
        return value == null ? DomainBlock.Severity.SUSPEND : DomainBlock.Severity.fromValue(value);
    }

    /**
     * Someone else may have removed it already, which is the outcome that was asked for.
     */
    @PostMapping(PATH + "/{id}/delete")
    String remove(@PathVariable String id) {
        Ids.parse(id).ifPresent(blocks::delete);
        return "redirect:" + PATH;
    }

    private String page(@Nullable UUID maxId, Model model) {
        var page = new IdPage(PAGE_SIZE, maxId, null, null);
        var found = blocks.list(page);
        model.addAttribute("blocks", found.stream().map(Row::from).toList());
        model.addAttribute("older", found.size() == page.limit() ? found.getLast().id() : null);
        model.addAttribute("maxCommentLength", DomainBlocks.MAX_COMMENT_LENGTH);
        return "admin-domain-blocks";
    }

    /**
     * @param severity as the API gives it, which the form's options use
     * @param summary  what the block does, in the words the page uses
     */
    record Row(UUID id, String domain, @Nullable String comment, String createdAt, String severity, String summary,
               boolean rejectMedia) {

        static Row from(DomainBlock block) {
            var summary = switch (block.severity()) {
                case SUSPEND -> "Suspended";
                case SILENCE -> block.rejectMedia() ? "Limited, media rejected" : "Limited";
                case NOOP -> block.rejectMedia() ? "No action, media rejected" : "No action";
            };
            return new Row(
                    block.id(),
                    block.domain(),
                    block.privateComment(),
                    block.createdAt().truncatedTo(ChronoUnit.SECONDS).toString(),
                    block.severity().value(),
                    summary,
                    block.rejectMedia());
        }
    }
}
