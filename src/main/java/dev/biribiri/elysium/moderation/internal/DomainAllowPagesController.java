package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.DomainAllow;
import dev.biribiri.elysium.moderation.DomainAllows;
import dev.biribiri.elysium.moderation.InvalidDomainAllowException;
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
 * The admin page for allowlist mode and the servers it allows. Everything under {@code /admin} is limited to admins and
 * needs a CSRF token, through the security configuration.
 */
@Controller
class DomainAllowPagesController {

    private static final String PATH = "/admin/domain-allows";
    private static final int PAGE_SIZE = 200;

    private final DomainAllows allows;

    DomainAllowPagesController(DomainAllows allows) {
        this.allows = allows;
    }

    @GetMapping(PATH)
    String list(@RequestParam(name = "max_id", required = false) @Nullable String maxId, Model model) {
        model.addAttribute("domain", "");
        return page(Ids.parse(maxId).orElse(null), model);
    }

    @PostMapping(PATH)
    String add(@RequestParam(required = false) @Nullable String domain, Model model, HttpServletResponse response) {
        try {
            allows.create(domain);
            return "redirect:" + PATH;
        } catch (InvalidDomainAllowException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            model.addAttribute("domain", domain);
            return page(null, model);
        }
    }

    /**
     * Only {@code on} turns the mode on, so that a form that sends something unexpected leaves federation as it was rather
     * than cutting servers off.
     */
    @PostMapping(PATH + "/mode")
    String mode(@RequestParam(required = false) @Nullable String enabled) {
        allows.setEnabled("on".equals(enabled));
        return "redirect:" + PATH;
    }

    /**
     * Someone else may have removed it already, which is the outcome that was asked for.
     */
    @PostMapping(PATH + "/{id}/delete")
    String remove(@PathVariable String id) {
        Ids.parse(id).ifPresent(allows::delete);
        return "redirect:" + PATH;
    }

    private String page(@Nullable UUID maxId, Model model) {
        var page = new IdPage(PAGE_SIZE, maxId, null, null);
        var found = allows.list(page);
        model.addAttribute("enabled", allows.enabled());
        model.addAttribute("allows", found.stream().map(Row::from).toList());
        model.addAttribute("older", found.size() == page.limit() ? found.getLast().id() : null);
        return "admin-domain-allows";
    }

    record Row(UUID id, String domain, String createdAt) {

        static Row from(DomainAllow allow) {
            return new Row(allow.id(), allow.domain(), allow.createdAt().truncatedTo(ChronoUnit.SECONDS).toString());
        }
    }
}
