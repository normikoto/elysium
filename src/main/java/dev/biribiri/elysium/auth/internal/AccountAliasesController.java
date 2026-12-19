package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.AccountMigrations;
import dev.biribiri.elysium.auth.AccountSettings.Refused;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.UUID;

/**
 * Lists the accounts that can move here. An alias alone never moves followers.
 */
@Controller
class AccountAliasesController {

    private static final String PAGE = "account-aliases";

    private final AccountMigrations migrations;
    private final OwnAccount own;

    AccountAliasesController(AccountMigrations migrations, OwnAccount own) {
        this.migrations = migrations;
        this.own = own;
    }

    @GetMapping(SecurityConfig.ALIASES_PATH)
    String list(Authentication authentication, Model model) {
        return show(accountId(authentication), model);
    }

    @PostMapping(SecurityConfig.ALIASES_PATH)
    String add(
            @RequestParam(required = false) @Nullable String address,
            Authentication authentication,
            Model model,
            HttpServletResponse response) {
        var accountId = accountId(authentication);
        try {
            own.addAlias(accountId, address);
        } catch (Refused e) {
            e.report(response, model);
            return show(accountId, model);
        }
        return "redirect:" + SecurityConfig.ALIASES_PATH;
    }

    @PostMapping(SecurityConfig.ALIASES_REMOVE_PATH)
    String remove(@RequestParam(required = false) @Nullable String uri, Authentication authentication) {
        if (uri != null) {
            try {
                migrations.removeAlias(accountId(authentication), new URI(uri));
            } catch (URISyntaxException e) {
                // It can't be an alias, so there's nothing to remove.
            }
        }
        return "redirect:" + SecurityConfig.ALIASES_PATH;
    }

    private String show(UUID accountId, Model model) {
        model.addAttribute("aliases", migrations.aliases(accountId).stream().map(URI::toString).toList());
        model.addAttribute("maxAliases", AccountMigrations.MAX_ALIASES);
        return PAGE;
    }

    /**
     * A logged in user's name is their actor ID: see {@code LocalAccounts.loadUserByUsername}.
     */
    private static UUID accountId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
