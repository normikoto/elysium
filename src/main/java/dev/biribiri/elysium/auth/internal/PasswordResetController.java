package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.PasswordResetLimitException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The pages for resetting a forgotten password by email: see {@link PasswordResets}. They only exist while the server can
 * send email.
 */
@Controller
class PasswordResetController {

    private static final String REQUEST_PAGE = "password-reset-request";
    private static final String RESET_PAGE = "password-reset";

    private final PasswordResets resets;

    PasswordResetController(PasswordResets resets) {
        this.resets = resets;
    }

    @GetMapping(SecurityConfig.PASSWORD_RESET_PATH)
    String requestForm(CsrfToken csrf, Model model) {
        requireAvailable();
        return requestPage(model, csrf, "");
    }

    @PostMapping(SecurityConfig.PASSWORD_RESET_PATH)
    String request(
            @RequestParam(required = false) @Nullable String email,
            CsrfToken csrf,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        requireAvailable();
        // Checked before the limit, so that a typo doesn't use up an attempt. It says nothing about any account.
        if (email == null || !SignUps.isValidEmail(email.strip())) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", "Enter a valid email address.");
            return requestPage(model, csrf, email);
        }
        try {
            resets.request(request, email);
        } catch (PasswordResetLimitException e) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, e.retryAfterSeconds());
            model.addAttribute("error", "Too many attempts. Try again later.");
            return requestPage(model, csrf, email);
        }
        model.addAttribute("email", email.strip());
        return "password-reset-sent";
    }

    /**
     * Only shows what the link is for, because mail scanners open links, and that mustn't use it up.
     */
    @GetMapping(SecurityConfig.PASSWORD_RESET_VERIFY_PATH)
    String resetForm(
            @RequestParam(required = false) @Nullable String token,
            CsrfToken csrf,
            Model model,
            HttpServletResponse response) {
        var username = resets.findAccount(token);
        if (username.isEmpty()) {
            return linkExpired(response);
        }
        return resetPage(model, csrf, token, username.get());
    }

    @PostMapping(SecurityConfig.PASSWORD_RESET_VERIFY_PATH)
    String reset(
            @RequestParam(required = false) @Nullable String token,
            @RequestParam(required = false) @Nullable String newPassword,
            @RequestParam(required = false) @Nullable String confirmation,
            CsrfToken csrf,
            Model model,
            HttpServletResponse response) {
        var username = resets.findAccount(token);
        if (username.isEmpty()) {
            return linkExpired(response);
        }
        if (!LocalAccounts.isValidPassword(newPassword)) {
            return failed(HttpStatus.UNPROCESSABLE_CONTENT, "Passwords must be %d to %d characters."
                    .formatted(LocalAccounts.MIN_PASSWORD_LENGTH, LocalAccounts.MAX_PASSWORD_LENGTH),
                    model, csrf, token, username.get(), response);
        }
        if (!newPassword.equals(confirmation)) {
            return failed(HttpStatus.UNPROCESSABLE_CONTENT, "The new passwords don't match.",
                    model, csrf, token, username.get(), response);
        }
        try {
            if (!resets.reset(token, newPassword)) {
                return linkExpired(response);
            }
        } catch (PasswordHashingBusyException e) {
            return failed(HttpStatus.SERVICE_UNAVAILABLE, "The server is busy. Try again in a moment.",
                    model, csrf, token, username.get(), response);
        }
        return "redirect:" + SecurityConfig.LOGIN_PATH + "?passwordReset";
    }

    private void requireAvailable() {
        if (!resets.isAvailable()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static String requestPage(Model model, CsrfToken csrf, @Nullable String email) {
        addCsrf(model, csrf);
        model.addAttribute("email", email == null ? "" : email);
        return REQUEST_PAGE;
    }

    private static String failed(
            HttpStatus status,
            String error,
            Model model,
            CsrfToken csrf,
            @Nullable String token,
            String username,
            HttpServletResponse response) {
        response.setStatus(status.value());
        model.addAttribute("error", error);
        return resetPage(model, csrf, token, username);
    }

    private static String resetPage(Model model, CsrfToken csrf, @Nullable String token, String username) {
        addCsrf(model, csrf);
        model.addAttribute("token", token);
        model.addAttribute("username", username);
        model.addAttribute("minLength", LocalAccounts.MIN_PASSWORD_LENGTH);
        model.addAttribute("maxLength", LocalAccounts.MAX_PASSWORD_LENGTH);
        return RESET_PAGE;
    }

    private static String linkExpired(HttpServletResponse response) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        return "password-reset-link-expired";
    }

    private static void addCsrf(Model model, CsrfToken csrf) {
        model.addAttribute("csrfParameter", csrf.getParameterName());
        model.addAttribute("csrfToken", csrf.getToken());
    }
}
