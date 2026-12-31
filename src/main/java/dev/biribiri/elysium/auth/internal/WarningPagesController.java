package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.InvalidWarningException;
import dev.biribiri.elysium.moderation.Warnings;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

/**
 * Where people read their warnings and appeal them, either logged in or through {@link WarningLinks}.
 */
@Controller
class WarningPagesController {

    private static final String PAGE = "warning";

    private final Warnings warnings;
    private final WarningLinks links;

    WarningPagesController(Warnings warnings, WarningLinks links) {
        this.warnings = warnings;
        this.links = links;
    }

    @GetMapping(SecurityConfig.WARNINGS_PATH)
    String list(Authentication authentication, Model model) {
        model.addAttribute("warnings", warnings.listAbout(self(authentication)).stream()
                .map(warning -> View.from(warning, Instant.now())).toList());
        return "warnings";
    }

    @GetMapping(SecurityConfig.WARNING_PATH)
    String show(@PathVariable String id, Authentication authentication, Model model) {
        return page(own(id, authentication), null, "", model);
    }

    @PostMapping(SecurityConfig.WARNING_APPEAL_PATH)
    String appeal(@PathVariable String id, @RequestParam(required = false) @Nullable String text,
                  Authentication authentication, Model model, HttpServletResponse response) {
        var warning = own(id, authentication);
        try {
            warnings.appeal(warning.id(), text);
        } catch (InvalidWarningException e) {
            return refused(e, warning, null, text, model, response);
        }
        return "redirect:" + SecurityConfig.WARNINGS_PATH + "/" + warning.id();
    }

    @GetMapping(SecurityConfig.STRIKES_PATH)
    String strikes() {
        return "redirect:" + SecurityConfig.WARNINGS_PATH;
    }

    @GetMapping(SecurityConfig.STRIKE_PATH)
    String strike(@PathVariable String id) {
        return "redirect:" + SecurityConfig.WARNINGS_PATH + "/" + parse(id);
    }

    /**
     * Only shows the warning, because mail scanners open links.
     */
    @GetMapping(SecurityConfig.WARNING_LINK_PATH)
    String showLinked(@RequestParam(required = false) @Nullable String token, Model model, HttpServletResponse response) {
        var warning = links.find(token);
        return warning.isEmpty() ? expired(response) : page(warning.get(), token, "", model);
    }

    @PostMapping(SecurityConfig.WARNING_LINK_PATH)
    String appealLinked(@RequestParam(required = false) @Nullable String token,
                        @RequestParam(required = false) @Nullable String text, Model model, HttpServletResponse response) {
        var warning = links.find(token);
        if (warning.isEmpty()) {
            return expired(response);
        }
        try {
            warnings.appeal(warning.get().id(), text);
        } catch (InvalidWarningException e) {
            return refused(e, warning.get(), token, text, model, response);
        }
        return "redirect:" + SecurityConfig.WARNING_LINK_PATH + "?token=" + token;
    }

    /**
     * Someone else's warning is as good as missing.
     */
    private AccountWarning own(String id, Authentication authentication) {
        return warnings.find(parse(id))
                .filter(warning -> warning.targetId().equals(self(authentication)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private String refused(InvalidWarningException e, AccountWarning warning, @Nullable String token,
                           @Nullable String text, Model model, HttpServletResponse response) {
        response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
        model.addAttribute("error", e.getMessage());
        // Read again, since it can have been appealed meanwhile, which the page then shows instead of the form.
        return page(warnings.find(warning.id()).orElse(warning), token, text == null ? "" : text, model);
    }

    private static String page(AccountWarning warning, @Nullable String token, String text, Model model) {
        model.addAttribute("warning", View.from(warning, Instant.now()));
        model.addAttribute("token", token);
        model.addAttribute("text", text);
        model.addAttribute("maxLength", Warnings.MAX_TEXT_LENGTH);
        return PAGE;
    }

    private static String expired(HttpServletResponse response) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        return "warning-link-expired";
    }

    private static UUID parse(String id) {
        return Ids.parse(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * A logged in user's name is their actor ID: see {@link LocalAccounts#loadUserByUsername}.
     */
    private static UUID self(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    /**
     * @param appeal      what the account wrote, or null if it hasn't appealed
     * @param appealState how far along the appeal is, or null without one
     */
    record View(UUID id, String createdAt, String description, String text, @Nullable String appeal,
                @Nullable String appealState, boolean appealable, String appealableUntil) {

        static View from(AccountWarning warning, Instant now) {
            var appeal = warning.appeal();
            return new View(warning.id(), WarningWording.format(warning.createdAt()), WarningWording.describe(warning),
                    warning.text(), appeal == null ? null : appeal.text(), appeal == null ? null : appeal.state(),
                    warning.isAppealable(now), WarningWording.format(warning.appealableUntil()));
        }
    }
}
