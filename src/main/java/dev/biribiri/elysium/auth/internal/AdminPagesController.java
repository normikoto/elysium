package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.moderation.Warnings;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The admin front page, which links to the others that the viewer's role lets them use. It's here rather than with any
 * one of them because they're spread across modules, and this module is the one that limits {@code /admin} to staff.
 */
@Controller
class AdminPagesController {

    static final String PATH = "/admin";

    private final LocalAccounts accounts;
    private final Warnings warnings;

    AdminPagesController(LocalAccounts accounts, Warnings warnings) {
        this.warnings = warnings;
        this.accounts = accounts;
    }

    /**
     * A logged in user's name is their actor ID: see {@link LocalAccounts#loadUserByUsername}.
     */
    @GetMapping(PATH)
    String index(Authentication authentication, Model model) {
        model.addAttribute("can", accounts.roleOf(UUID.fromString(authentication.getName())).permissions().stream()
                .map(Permission::name)
                .collect(Collectors.toUnmodifiableSet()));
        model.addAttribute("waitingAppeals", warnings.countWaiting());
        return "admin";
    }
}
