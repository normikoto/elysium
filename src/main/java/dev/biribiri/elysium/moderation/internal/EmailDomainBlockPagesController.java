package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.EmailDomainBlock;
import dev.biribiri.elysium.moderation.EmailDomainBlocks;
import dev.biribiri.elysium.moderation.InvalidDomainBlockException;
import dev.biribiri.elysium.moderation.InvalidEmailBlockException;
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
 * The admin page for blocks on email providers. Everything under {@code /admin} is limited to admins and needs a CSRF token,
 * through the security configuration.
 */
@Controller
class EmailDomainBlockPagesController {

    private static final String PATH = "/admin/email-domain-blocks";
    private static final int PAGE_SIZE = 200;

    private final EmailDomainBlocks blocks;

    EmailDomainBlockPagesController(EmailDomainBlocks blocks) {
        this.blocks = blocks;
    }

    @GetMapping(PATH)
    String list(@RequestParam(name = "max_id", required = false) @Nullable String maxId, Model model) {
        return page(Ids.parse(maxId).orElse(null), model);
    }

    @PostMapping(PATH)
    String add(
            @RequestParam(required = false) @Nullable String domain,
            @RequestParam(required = false) @Nullable String action,
            Model model,
            HttpServletResponse response) {
        var allowWithApproval = "approve".equals(action);
        try {
            blocks.create(domain, allowWithApproval);
            return "redirect:" + PATH;
        } catch (InvalidDomainBlockException | InvalidEmailBlockException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            model.addAttribute("domain", domain);
            model.addAttribute("allowWithApproval", allowWithApproval);
            return page(null, model);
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

    private String page(@Nullable UUID maxId, Model model) {
        var page = new IdPage(PAGE_SIZE, maxId, null, null);
        var found = blocks.list(page);
        model.addAttribute("blocks", found.stream().map(Row::from).toList());
        model.addAttribute("older", found.size() == page.limit() ? found.getLast().id() : null);
        return "admin-email-domain-blocks";
    }

    record Row(UUID id, String domain, boolean allowWithApproval, String createdAt) {

        static Row from(EmailDomainBlock block) {
            return new Row(block.id(), block.domain(), block.allowWithApproval(),
                    block.createdAt().truncatedTo(ChronoUnit.SECONDS).toString());
        }
    }
}
