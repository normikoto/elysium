package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.AccountSettings.Refused;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

/**
 * Signs the browser out after the user deletes their own account.
 */
@Controller
class DeleteAccountController {

    private final OwnAccount own;

    DeleteAccountController(OwnAccount own) {
        this.own = own;
    }

    @GetMapping(SecurityConfig.DELETE_ACCOUNT_PATH)
    String form() {
        return "delete-account";
    }

    @PostMapping(SecurityConfig.DELETE_ACCOUNT_PATH)
    String delete(
            @RequestParam(required = false) @Nullable String password,
            Authentication authentication,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        // A logged in user's name is their actor ID: see LocalAccounts.loadUserByUsername.
        var accountId = UUID.fromString(authentication.getName());
        try {
            own.delete(accountId, request, password);
        } catch (Refused e) {
            e.report(response, model);
            return "delete-account";
        }
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        return "redirect:" + SecurityConfig.LOGIN_PATH + "?deleted";
    }
}
