package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RegistrationProperties;
import dev.biribiri.elysium.auth.AppSignUps;
import dev.biribiri.elysium.auth.ConfirmationRefusedException;
import dev.biribiri.elysium.auth.InvalidAccessTokenException;
import dev.biribiri.elysium.auth.InvalidSignUpException;
import dev.biribiri.elysium.auth.InvalidSignUpException.Problem;
import dev.biribiri.elysium.auth.SignUpLimitException;
import dev.biribiri.elysium.auth.SignUpRefusedException;
import dev.biribiri.elysium.auth.SignUpUnavailableException;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
import dev.biribiri.elysium.moderation.MailServersUnknownException;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Makes sign-ups from apps as the sign-up page makes them: with an invite, the account is created straight away, and an
 * address it gives is kept once confirmed, if the server can send email. Without one, the sign-up waits for its address to be confirmed,
 * and for an admin if the registration mode asks for that. An IP block can refuse either, or make either wait for an admin. While it waits for its address, the app can have the email sent
 * again.
 */
@Service
class SignUpsFromApps implements AppSignUps {

    private static final String MAIL_FAILED = "The server couldn't send the email to confirm your address. Try again later.";
    private static final String CHECK_FAILED = "The server couldn't check your email address. Try again later.";

    private final DefaultBearerTokenResolver bearerTokens = new DefaultBearerTokenResolver();
    private final LocalAccounts accounts;
    private final SignUps signUps;
    private final SignUpTokens tokens;
    private final RegistrationProperties registration;
    private final AuthRateLimits limits;
    private final OAuth2AuthorizationService authorizations;
    private final ActorService actors;
    private final IpBlocks ipBlocks;

    SignUpsFromApps(
            LocalAccounts accounts,
            SignUps signUps,
            SignUpTokens tokens,
            RegistrationProperties registration,
            AuthRateLimits limits,
            OAuth2AuthorizationService authorizations,
            ActorService actors,
            IpBlocks ipBlocks) {
        this.accounts = accounts;
        this.signUps = signUps;
        this.tokens = tokens;
        this.registration = registration;
        this.limits = limits;
        this.authorizations = authorizations;
        this.actors = actors;
        this.ipBlocks = ipBlocks;
    }

    @Override
    public SignedUp signUp(HttpServletRequest request, String applicationId, Form form) {
        var invite = form.inviteCode() != null && !form.inviteCode().isBlank() ? form.inviteCode() : null;
        var invited = invite != null;
        if ((!invited && !registration.acceptsUninvited()) || accounts.hasNoAccounts()) {
            throw new SignUpRefusedException();
        }
        var blocked = ipBlocks.severityFor(request.getRemoteAddr()).orElse(null);
        if (blocked != null && blocked != IpBlock.Severity.SIGN_UP_REQUIRES_APPROVAL) {
            throw new SignUpRefusedException();
        }
        // Without an SMTP server, nothing could confirm an invited sign-up's address, so it's ignored, as Mastodon apps
        // may send one with every sign-up.
        var given = form.email();
        var email = given != null && !given.isBlank() && (!invited || signUps.invitesTakeEmail()) ? given.strip() : null;
        var invalid = check(form, invited, email);
        if (!invalid.isEmpty()) {
            throw new InvalidSignUpException(invalid);
        }
        var username = Objects.requireNonNull(form.username(), "check() turns away a missing username");
        var password = Objects.requireNonNull(form.password(), "check() turns away a missing password");

        // As on the page, this comes after validating, so that a typing mistake doesn't use up an attempt. A taken
        // username does use one, which limits using sign-ups to find out which ones exist.
        var wait = limits.beginSignUp(request);
        if (wait.isPresent()) {
            throw new SignUpLimitException(wait.get());
        }
        var id = UUID.randomUUID();
        InvalidSignUpException taken = null;
        try {
            if (invite != null && blocked != null) {
                taken = switch (signUps.requestWithInvite(
                        id, invite, username, password, email, form.reason(), applicationId)) {
                    case SENT, AWAITING_APPROVAL, AWAITING_APPROVAL_EMAIL_NOT_SENT -> null;
                    case USERNAME_TAKEN -> InvalidSignUpException.of("username", Problem.TAKEN);
                    case EMAIL_TAKEN -> InvalidSignUpException.of("email", Problem.TAKEN);
                };
            } else if (invite != null) {
                taken = switch (signUps.signUpWithInvite(id, invite, username, password, email, applicationId)) {
                    // Without the email, the account is still there for the token to use, only without an address.
                    case CREATED, CREATED_EMAIL_NOT_SENT -> null;
                    case USERNAME_TAKEN -> InvalidSignUpException.of("username", Problem.TAKEN);
                    case EMAIL_TAKEN -> InvalidSignUpException.of("email", Problem.TAKEN);
                };
            } else {
                var address = Objects.requireNonNull(email, "check() turns away a missing address");
                taken = switch (signUps.request(
                        id, username, address, password, form.reason(), blocked != null, applicationId)) {
                    case SENT -> null;
                    case USERNAME_TAKEN -> InvalidSignUpException.of("username", Problem.TAKEN);
                    case EMAIL_TAKEN -> InvalidSignUpException.of("email", Problem.TAKEN);
                    case PROVIDER_BLOCKED -> InvalidSignUpException.of("email", Problem.BLOCKED);
                };
            }
        } catch (InviteUnusableException e) {
            throw InvalidSignUpException.of("invite_code", Problem.INVALID);
        } catch (FirstAccountRefusedException e) {
            limits.signUpNotCounted(request);
            throw new SignUpRefusedException();
        } catch (PasswordHashingBusyException e) {
            limits.signUpNotCounted(request);
            throw new SignUpUnavailableException("The server is busy. Try again in a moment.");
        } catch (MailNotSentException e) {
            limits.signUpNotCounted(request);
            throw new SignUpUnavailableException(MAIL_FAILED);
        } catch (MailServersUnknownException e) {
            limits.signUpNotCounted(request);
            throw new SignUpUnavailableException(CHECK_FAILED);
        } catch (RuntimeException e) {
            // Such as the database being down, which shouldn't use up the attempts of people retrying.
            limits.signUpNotCounted(request);
            throw e;
        }
        if (taken != null) {
            throw taken;
        }

        // The account or sign-up has already been committed, so if this fails, it's still there, and they can log in
        // through OAuth once it's ready, as with a sign-up from the page.
        var token = tokens.issue(applicationId, id);
        return new SignedUp(
                token.getTokenValue(), token.getScopes(), Objects.requireNonNull(token.getIssuedAt(), "issue() sets it"));
    }

    @Override
    public void resendConfirmation(HttpServletRequest request, @Nullable String email) {
        var id = signUpAwaitingConfirmation(request);
        var address = email == null ? null : email.strip();
        if (address != null && !SignUps.isValidEmail(address)) {
            throw InvalidSignUpException.of("email", Problem.INVALID);
        }
        var wait = limits.beginConfirmationEmail(request, id);
        if (wait.isPresent()) {
            throw new SignUpLimitException(wait.get());
        }
        // An address can be tried as often as by signing up, which would otherwise let each sign-up from one client
        // check five more addresses for accounts.
        if (address != null) {
            var signUpWait = limits.beginSignUp(request);
            if (signUpWait.isPresent()) {
                limits.confirmationEmailNotCounted(request);
                throw new SignUpLimitException(signUpWait.get());
            }
        }
        SignUps.Resent resent;
        try {
            resent = signUps.resend(id, address);
        } catch (MailNotSentException e) {
            notCounted(request);
            throw new SignUpUnavailableException(MAIL_FAILED);
        } catch (MailServersUnknownException e) {
            notCounted(request);
            throw new SignUpUnavailableException(CHECK_FAILED);
        } catch (RuntimeException e) {
            notCounted(request);
            throw e;
        }
        switch (resent) {
            case SENT -> {
            }
            case EMAIL_TAKEN -> throw InvalidSignUpException.of("email", Problem.TAKEN);
            case PROVIDER_BLOCKED -> throw InvalidSignUpException.of("email", Problem.BLOCKED);
            // It was confirmed or expired since the token was checked. An expired one is gone, as when it's found expired
            // before sending.
            case NOT_WAITING -> {
                if (signUps.waiting(id).isPresent() || actors.findLocalById(id).isPresent()) {
                    throw ConfirmationRefusedException.notAwaitingConfirmation();
                }
                throw new InvalidAccessTokenException();
            }
        }
    }

    private void notCounted(HttpServletRequest request) {
        limits.confirmationEmailNotCounted(request);
        limits.signUpNotCounted(request);
    }

    /**
     * Reads the request's token as {@link TokenIntrospector} does, except that the sign-up it's for has to be waiting for its
     * address to be confirmed, which is when the introspector refuses it. Only {@link SignUpTokens} issues a user token
     * before its account exists, so the token is the one the app that made the sign-up got, as Mastodon requires.
     */
    private UUID signUpAwaitingConfirmation(HttpServletRequest request) {
        String value;
        try {
            value = bearerTokens.resolve(request);
        } catch (OAuth2AuthenticationException e) {
            throw new InvalidAccessTokenException();
        }
        if (value == null) {
            throw new InvalidAccessTokenException();
        }
        var authorization = authorizations.findByToken(value, OAuth2TokenType.ACCESS_TOKEN);
        var token = authorization == null ? null : authorization.getToken(OAuth2AccessToken.class);
        if (authorization == null || token == null || !token.isActive()) {
            throw new InvalidAccessTokenException();
        }
        if (!AuthorizationGrantType.AUTHORIZATION_CODE.equals(authorization.getAuthorizationGrantType())) {
            throw ConfirmationRefusedException.notSigningUpApp();
        }
        var id = UUID.fromString(authorization.getPrincipalName());
        var waiting = signUps.waiting(id);
        if (waiting.isPresent()) {
            if (waiting.get() == SignUps.Waiting.FOR_CONFIRMATION) {
                return id;
            }
            throw ConfirmationRefusedException.notAwaitingConfirmation();
        }
        // The sign-up may have become the account since it was read.
        if (actors.findLocalById(id).isPresent()) {
            throw ConfirmationRefusedException.notAwaitingConfirmation();
        }
        throw new InvalidAccessTokenException();
    }

    private static Map<String, List<Problem>> check(Form form, boolean invited, @Nullable String email) {
        var details = new LinkedHashMap<String, List<Problem>>();
        for (var problem : SignUpFields.check(form.username(), form.password(), invited, email, form.reason())) {
            switch (problem) {
                case USERNAME_BLANK -> details.put("username", List.of(Problem.BLANK));
                case USERNAME_INVALID -> details.put("username", List.of(new Problem("ERR_INVALID",
                        "must contain only letters, numbers and underscores, and be at most 30 characters")));
                case PASSWORD_BLANK -> details.put("password", List.of(Problem.BLANK));
                case PASSWORD_TOO_SHORT -> details.put("password",
                        List.of(Problem.tooShort(LocalAccounts.MIN_PASSWORD_LENGTH)));
                case PASSWORD_TOO_LONG -> details.put("password",
                        List.of(Problem.tooLong(LocalAccounts.MAX_PASSWORD_LENGTH)));
                case EMAIL_BLANK -> details.put("email", List.of(Problem.BLANK));
                case EMAIL_INVALID -> details.put("email", List.of(Problem.INVALID));
                case REASON_TOO_LONG -> details.put("reason", List.of(Problem.tooLong(SignUps.MAX_REASON_LENGTH)));
            }
        }
        if (!form.agreement()) {
            details.put("agreement", List.of(Problem.NOT_ACCEPTED));
        }
        return details;
    }
}
