package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.BubbleDomain;
import dev.biribiri.elysium.moderation.BubbleDomains;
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
 * The admin page for the servers in the bubble timeline. Everything under {@code /admin} is limited to admins and needs a
 * CSRF token, through the security configuration.
 */
@Controller
class BubblePagesController {

    private static final String PATH = "/admin/bubble";

    private final BubbleDomains domains;

    BubblePagesController(BubbleDomains domains) {
        this.domains = domains;
    }

    @GetMapping(PATH)
    String list(Model model) {
        model.addAttribute("domain", "");
        return page(model);
    }

    @PostMapping(PATH)
    String add(@RequestParam(required = false) @Nullable String domain, Model model, HttpServletResponse response) {
        try {
            domains.add(domain);
            return "redirect:" + PATH;
        } catch (InvalidDomainBlockException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            model.addAttribute("domain", domain);
            return page(model);
        }
    }

    /**
     * Someone else may have removed it already, which is the outcome that was asked for.
     */
    @PostMapping(PATH + "/{id}/delete")
    String remove(@PathVariable String id) {
        Ids.parse(id).ifPresent(domains::delete);
        return "redirect:" + PATH;
    }

    private String page(Model model) {
        model.addAttribute("servers", domains.list().stream().map(Row::from).toList());
        return "admin-bubble";
    }

    record Row(UUID id, String domain, String createdAt) {

        static Row from(BubbleDomain domain) {
            return new Row(domain.id(), domain.domain(), domain.createdAt().truncatedTo(ChronoUnit.SECONDS).toString());
        }
    }
}
