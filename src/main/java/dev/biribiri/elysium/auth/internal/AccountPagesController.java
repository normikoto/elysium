package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.RegistrationProperties;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
import dev.biribiri.elysium.moderation.MailServersUnknownException;
import dev.biribiri.elysium.moderation.Rules;
import dev.biribiri.elysium.ratelimit.RateLimiter;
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

import java.util.Objects;
import java.util.UUID;

/**
 * The login and sign-up pages. Spring Security handles the login form's submission itself.
 */
@Controller
class AccountPagesController {

    private final LocalAccounts accounts;
    private final SignUps signUps;
    private final EmailConfirmations emailConfirmations;
    private final Invites invites;
    private final RegistrationProperties registration;
    private final AuthRateLimits limits;
    private final Rules rules;
    private final PasswordResets passwordResets;
    private final IpBlocks ipBlocks;

    AccountPagesController(
            LocalAccounts accounts,
            SignUps signUps,
            EmailConfirmations emailConfirmations,
            Invites invites,
            RegistrationProperties registration,
            AuthRateLimits limits,
            Rules rules,
            PasswordResets passwordResets,
            IpBlocks ipBlocks) {
        this.accounts = accounts;
        this.signUps = signUps;
        this.emailConfirmations = emailConfirmations;
        this.invites = invites;
        this.registration = registration;
        this.limits = limits;
        this.rules = rules;
        this.passwordResets = passwordResets;
        this.ipBlocks = ipBlocks;
    }

    @GetMapping(SecurityConfig.LOGIN_PATH)
    String login(
            @RequestParam(required = false) @Nullable String error,
            @RequestParam(required = false) @Nullable String logout,
            @RequestParam(required = false) @Nullable String registered,
            @RequestParam(required = false) @Nullable String busy,
            @RequestParam(required = false) @Nullable String deleted,
            @RequestParam(required = false) @Nullable String disabled,
            @RequestParam(required = false) @Nullable String confirmEmail,
            @RequestParam(required = false) @Nullable String emailNotSent,
            @RequestParam(required = false) @Nullable String passwordReset,
            CsrfToken csrf,
            Model model) {
        addCsrf(model, csrf);
        model.addAttribute("failed", error != null);
        model.addAttribute("busy", busy != null);
        model.addAttribute("loggedOut", logout != null);
        model.addAttribute("registered", registered != null);
        model.addAttribute("deleted", deleted != null);
        model.addAttribute("disabled", disabled != null);
        model.addAttribute("confirmEmail", confirmEmail != null);
        model.addAttribute("emailNotSent", emailNotSent != null);
        model.addAttribute("passwordReset", passwordReset != null);
        model.addAttribute("passwordResetAvailable", passwordResets.isAvailable());
        model.addAttribute("registrationEnabled", registration.acceptsUninvited());
        return "login";
    }

    /**
     * Asks for a code, once a password was right for an account with two-factor login: see {@link TwoFactorLoginFilter}.
     */
    @GetMapping(SecurityConfig.TWO_FACTOR_LOGIN_PATH)
    String twoFactorLogin(
            @RequestParam(required = false) @Nullable String error,
            CsrfToken csrf,
            Model model,
            HttpServletRequest request) {
        if (TwoFactorChallenge.current(request).isEmpty()) {
            return "redirect:" + SecurityConfig.LOGIN_PATH;
        }
        addCsrf(model, csrf);
        model.addAttribute("failed", error != null);
        model.addAttribute("codeParameter", TwoFactorLoginFilter.CODE_PARAMETER);
        return "login-two-factor";
    }

    @GetMapping(SecurityConfig.SIGNUP_PATH)
    String signupForm(
            @RequestParam(required = false) @Nullable String invite,
            CsrfToken csrf,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        var code = isPresent(invite) ? invite : null;
        if (code == null) {
            requireUninvitedSignUps();
        }
        if (accounts.hasNoAccounts()) {
            return signupUnavailable(response);
        }
        var blocked = ipBlocks.severityFor(request.getRemoteAddr()).orElse(null);
        if (stopsSignUps(blocked)) {
            return signupBlocked(response);
        }
        if (code != null && !invites.isUsable(code)) {
            return inviteUnusable(response);
        }
        return form(model, csrf, code, "", "", "", blocked != null);
    }

    @PostMapping(SecurityConfig.SIGNUP_PATH)
    String signup(
            @RequestParam String username,
            @RequestParam String password,
            @RequestParam String confirmPassword,
            @RequestParam(required = false) @Nullable String email,
            @RequestParam(required = false) @Nullable String reason,
            @RequestParam(required = false) @Nullable String invite,
            CsrfToken csrf,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        var code = isPresent(invite) ? invite : null;
        var invited = code != null;
        if (!invited) {
            requireUninvitedSignUps();
        }
        if (accounts.hasNoAccounts()) {
            return signupUnavailable(response);
        }
        var blocked = ipBlocks.severityFor(request.getRemoteAddr()).orElse(null);
        if (stopsSignUps(blocked)) {
            return signupBlocked(response);
        }

        var status = HttpStatus.UNPROCESSABLE_CONTENT;
        // Without an SMTP server, nothing could confirm an invited sign-up's address, so it isn't asked for or checked.
        var address = email != null && !email.isBlank() && (!invited || signUps.invitesTakeEmail())
                ? email.strip()
                : null;
        var error = validate(username, password, confirmPassword, invited, address, reason);
        if (error == null) {
            // This comes after validating, so that a mistyped password doesn't use up an attempt.
            var wait = limits.beginSignUp(request);
            if (wait.isPresent()) {
                response.setHeader(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(wait.get()));
                status = HttpStatus.TOO_MANY_REQUESTS;
                error = "Too many sign-ups from your network. Try again later.";
            } else {
                try {
                    if (code != null && blocked != null) {
                        switch (signUps.requestWithInvite(
                                UUID.randomUUID(), code, username, password, address, reason, null)) {
                            case SENT -> {
                                model.addAttribute("email", address);
                                return "signup-sent";
                            }
                            case AWAITING_APPROVAL -> {
                                model.addAttribute("withoutEmail", true);
                                return "signup-awaiting-approval";
                            }
                            case AWAITING_APPROVAL_EMAIL_NOT_SENT -> {
                                model.addAttribute("withoutEmail", true);
                                model.addAttribute("emailNotSent", true);
                                return "signup-awaiting-approval";
                            }
                            case USERNAME_TAKEN -> error = "That username is taken.";
                            case EMAIL_TAKEN -> error = "That email address is already in use.";
                        }
                    } else if (code != null) {
                        switch (signUps.signUpWithInvite(code, username, password, address)) {
                            case CREATED -> {
                                return "redirect:" + SecurityConfig.LOGIN_PATH + "?registered"
                                        + (address == null ? "" : "&confirmEmail");
                            }
                            case CREATED_EMAIL_NOT_SENT -> {
                                return "redirect:" + SecurityConfig.LOGIN_PATH + "?registered&emailNotSent";
                            }
                            case USERNAME_TAKEN -> error = "That username is taken.";
                            case EMAIL_TAKEN -> error = "That email address is already in use.";
                        }
                    } else {
                        var to = Objects.requireNonNull(address, "Only an invite does without an address");
                        switch (signUps.request(username, to, password, reason, blocked != null)) {
                            case SENT -> {
                                model.addAttribute("email", to);
                                return "signup-sent";
                            }
                            case USERNAME_TAKEN -> error = "That username is taken.";
                            case EMAIL_TAKEN -> error = "That email address is already in use.";
                            case PROVIDER_BLOCKED -> error = "You can't sign up with that email provider. Use an address "
                                    + "from another one.";
                        }
                    }
                } catch (InviteUnusableException e) {
                    return inviteUnusable(response);
                } catch (FirstAccountRefusedException e) {
                    limits.signUpNotCounted(request);
                    return signupUnavailable(response);
                } catch (PasswordHashingBusyException e) {
                    limits.signUpNotCounted(request);
                    status = HttpStatus.SERVICE_UNAVAILABLE;
                    error = "The server is busy. Try again in a moment.";
                } catch (MailNotSentException e) {
                    limits.signUpNotCounted(request);
                    status = HttpStatus.SERVICE_UNAVAILABLE;
                    error = "The server couldn't send the email to confirm your address. Try again later.";
                } catch (MailServersUnknownException e) {
                    limits.signUpNotCounted(request);
                    status = HttpStatus.SERVICE_UNAVAILABLE;
                    error = "The server couldn't check your email address. Try again later.";
                } catch (RuntimeException e) {
                    // Such as the database being down, which shouldn't use up the attempts of people retrying.
                    limits.signUpNotCounted(request);
                    throw e;
                }
            }
        }
        if (error == null) {
            return "redirect:" + SecurityConfig.LOGIN_PATH + "?registered";
        }

        response.setStatus(status.value());
        model.addAttribute("error", error);
        return form(model, csrf, code, username, email, reason, blocked != null);
    }

    /**
     * Only shows what the link is for, because mail scanners open links, and that mustn't confirm anything.
     */
    @GetMapping(SecurityConfig.SIGNUP_VERIFY_PATH)
    String confirmForm(
            @RequestParam(required = false) @Nullable String token,
            CsrfToken csrf,
            Model model,
            HttpServletResponse response) {
        // Existing accounts' addresses are confirmed whatever the registration mode.
        var existing = emailConfirmations.findUnconfirmed(token);
        if (existing.isPresent()) {
            addCsrf(model, csrf);
            model.addAttribute("token", token);
            model.addAttribute("username", existing.get());
            return "email-confirm";
        }
        var pending = signUps.findUnconfirmed(token);
        if (pending.isEmpty()) {
            return linkExpired(response, model);
        }
        return confirmPage(pending.get(), token, csrf, model);
    }

    private String confirmPage(SignUps.Pending pending, @Nullable String token, CsrfToken csrf, Model model) {
        addCsrf(model, csrf);
        model.addAttribute("token", token);
        model.addAttribute("username", pending.username());
        model.addAttribute("approvalRequired", pending.requiresApproval() || registration.approvalRequired());
        return "signup-confirm";
    }

    @PostMapping(SecurityConfig.SIGNUP_VERIFY_PATH)
    String confirm(
            @RequestParam(required = false) @Nullable String token,
            CsrfToken csrf,
            Model model,
            HttpServletResponse response) {
        if (emailConfirmations.confirm(token)) {
            return "email-confirmed";
        }
        try {
            return switch (signUps.confirm(token)) {
                case CREATED -> "redirect:" + SecurityConfig.LOGIN_PATH + "?registered";
                case AWAITING_APPROVAL -> "signup-awaiting-approval";
                case EMAIL_BLOCKED -> {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    yield "signup-email-blocked";
                }
                case NOT_FOUND -> linkExpired(response, model);
            };
        } catch (FirstAccountRefusedException e) {
            return signupUnavailable(response);
        } catch (MailServersUnknownException e) {
            var pending = signUps.findUnconfirmed(token);
            if (pending.isEmpty()) {
                return linkExpired(response, model);
            }
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            model.addAttribute("error", "The server couldn't check your email address. Try again later.");
            return confirmPage(pending.get(), token, csrf, model);
        }
    }

    private String form(
            Model model,
            CsrfToken csrf,
            @Nullable String invite,
            String username,
            @Nullable String email,
            @Nullable String reason,
            boolean requiresApproval) {
        addCsrf(model, csrf);
        model.addAttribute("invite", invite);
        model.addAttribute("username", username);
        model.addAttribute("email", email == null ? "" : email);
        model.addAttribute("reason", reason == null ? "" : reason);
        model.addAttribute("askForEmail", invite == null || signUps.invitesTakeEmail());
        model.addAttribute("askForReason", requiresApproval || (invite == null && registration.approvalRequired()));
        model.addAttribute("maxReasonLength", SignUps.MAX_REASON_LENGTH);
        model.addAttribute("rules", rules.list());
        return "signup";
    }

    private static @Nullable String validate(
            String username,
            String password,
            String confirmPassword,
            boolean invited,
            @Nullable String email,
            @Nullable String reason) {
        // Problems come in the order the form shows its fields, so the first is the one to show.
        var first = SignUpFields.check(username, password, invited, email, reason).stream().findFirst().orElse(null);
        if (first == SignUpFields.Problem.USERNAME_BLANK || first == SignUpFields.Problem.USERNAME_INVALID) {
            return "Usernames must be 1 to 30 letters, digits, or underscores.";
        }
        if (first == SignUpFields.Problem.PASSWORD_BLANK || first == SignUpFields.Problem.PASSWORD_TOO_SHORT
                || first == SignUpFields.Problem.PASSWORD_TOO_LONG) {
            return "Passwords must be %d to %d characters."
                    .formatted(LocalAccounts.MIN_PASSWORD_LENGTH, LocalAccounts.MAX_PASSWORD_LENGTH);
        }
        if (!password.equals(confirmPassword)) {
            return "The passwords don't match.";
        }
        if (first == null) {
            return null;
        }
        return first == SignUpFields.Problem.REASON_TOO_LONG
                ? "Keep the reason to %d characters.".formatted(SignUps.MAX_REASON_LENGTH)
                : "Enter a valid email address.";
    }

    /**
     * The first account has to come from the {@code create-user} command: see {@link FirstAccountRefusedException}.
     */
    private static String signupUnavailable(HttpServletResponse response) {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        return "signup-unavailable";
    }

    /**
     * @param blocked the strictest IP block on whoever is signing up, or null. One that only makes them wait for an admin
     *                still lets them sign up.
     */
    private static boolean stopsSignUps(IpBlock.@Nullable Severity blocked) {
        return blocked != null && blocked != IpBlock.Severity.SIGN_UP_REQUIRES_APPROVAL;
    }

    private static String signupBlocked(HttpServletResponse response) {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        return "signup-blocked";
    }

    private static String inviteUnusable(HttpServletResponse response) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        return "signup-invite-unusable";
    }

    private String linkExpired(HttpServletResponse response, Model model) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        model.addAttribute("signUpOpen", registration.acceptsUninvited());
        return "signup-link-expired";
    }

    private void requireUninvitedSignUps() {
        if (!registration.acceptsUninvited()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static boolean isPresent(@Nullable String value) {
        return value != null && !value.isBlank();
    }

    private static void addCsrf(Model model, CsrfToken csrf) {
        model.addAttribute("csrfParameter", csrf.getParameterName());
        model.addAttribute("csrfToken", csrf.getToken());
    }
}
