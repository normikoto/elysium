package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.AccountSettings.Refused;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

/**
 * Changes the password and starts a fresh session for the browser that asked.
 */
@Controller
class ChangePasswordController {

    private static final String PAGE = "change-password";

    private final OwnAccount own;

    ChangePasswordController(OwnAccount own) {
        this.own = own;
    }

    @GetMapping(SecurityConfig.CHANGE_PASSWORD_PATH)
    String form(@RequestParam(required = false) @Nullable String changed, Model model) {
        model.addAttribute("changed", changed != null);
        return show(model);
    }

    @PostMapping(SecurityConfig.CHANGE_PASSWORD_PATH)
    String change(
            @RequestParam(required = false) @Nullable String currentPassword,
            @RequestParam(required = false) @Nullable String newPassword,
            @RequestParam(required = false) @Nullable String confirmation,
            Authentication authentication,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        // A logged in user's name is their actor ID: see LocalAccounts.loadUserByUsername.
        var accountId = UUID.fromString(authentication.getName());
        var generation = LoginGenerationFilter.generationOf(request);
        if (generation.isEmpty()) {
            return "redirect:" + SecurityConfig.SETTINGS_PATH;
        }
        try {
            var newGeneration = own.changePassword(accountId, request, currentPassword, newPassword,
                    confirmation, generation.get());
            if (newGeneration.isEmpty()) {
                // The session's generation ended, so ActiveAccountFilter logs it out there.
                return "redirect:" + SecurityConfig.SETTINGS_PATH;
            }
            LoginGenerationFilter.startNewSession(authentication, newGeneration.get(), request, response);
        } catch (Refused e) {
            e.report(response, model);
            model.addAttribute("changed", false);
            return show(model);
        }
        return "redirect:" + SecurityConfig.CHANGE_PASSWORD_PATH + "?changed";
    }

    private static String show(Model model) {
        model.addAttribute("minLength", LocalAccounts.MIN_PASSWORD_LENGTH);
        model.addAttribute("maxLength", LocalAccounts.MAX_PASSWORD_LENGTH);
        return PAGE;
    }
}
