package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.AccountMigrations;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.InvalidMigrationException;
import dev.biribiri.elysium.actor.RemoteActorResolver;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.AccountSettings;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.moderation.EmailBlocks;
import dev.biribiri.elysium.moderation.MailServersUnknownException;
import dev.biribiri.elysium.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Account settings shared by the web pages and Pleroma clients. A session or token alone mustn't be enough to
 * redirect password resets, change the password, move followers, turn two-factor login on or off, or delete the
 * account.
 */
@Service
class OwnAccount implements AccountSettings {

    private final ActorService actors;
    private final LocalAccounts accounts;
    private final AccountModeration moderation;
    private final AuthRateLimits limits;
    private final AccountMigrations migrations;
    private final MigrationTargets targets;
    private final EmailConfirmations emails;
    private final EmailBlocks emailBlocks;
    private final TwoFactorAccounts twoFactor;
    private final InstanceProperties instance;

    OwnAccount(ActorService actors, LocalAccounts accounts, AccountModeration moderation, AuthRateLimits limits,
               AccountMigrations migrations, MigrationTargets targets, EmailConfirmations emails,
               EmailBlocks emailBlocks, TwoFactorAccounts twoFactor, InstanceProperties instance) {
        this.actors = actors;
        this.accounts = accounts;
        this.moderation = moderation;
        this.limits = limits;
        this.migrations = migrations;
        this.targets = targets;
        this.emails = emails;
        this.emailBlocks = emailBlocks;
        this.twoFactor = twoFactor;
        this.instance = instance;
    }

    @Override
    public void changePassword(UUID id, HttpServletRequest request, @Nullable String password,
                               @Nullable String replacement, @Nullable String confirmation) {
        if (changePassword(id, request, password, replacement, confirmation, generation(id)).isEmpty()) {
            throw invalid("Please sign in again.");
        }
    }

    Optional<Long> changePassword(UUID id, HttpServletRequest request, @Nullable String password,
                                  @Nullable String replacement, @Nullable String confirmation, long generation) {
        // A typo in the new password shouldn't use up a login attempt.
        if (!LocalAccounts.isValidPassword(replacement)) {
            throw invalid("Passwords must be %d to %d characters."
                    .formatted(LocalAccounts.MIN_PASSWORD_LENGTH, LocalAccounts.MAX_PASSWORD_LENGTH));
        }
        if (!replacement.equals(confirmation)) {
            throw invalid("The new passwords don't match.");
        }
        checkPassword(id, request, password);
        try {
            return accounts.changePassword(id, replacement, generation);
        } catch (PasswordHashingBusyException e) {
            throw busy();
        }
    }

    @Override
    public void changeEmail(UUID id, HttpServletRequest request, @Nullable String password, @Nullable String email) {
        var account = account(id);
        var generation = generation(id);
        if (email == null || !SignUps.isValidEmail(email.strip())) {
            throw invalid("Enter a valid email address.");
        }
        check(request, account, () -> accounts.passwordMatches(id, password));
        limits.beginConfirmationEmail(request, id).ifPresent(OwnAccount::tooMany);
        try {
            // Otherwise someone could sign up with an allowed address and then switch.
            switch (emailBlocks.check(email.strip())) {
                case PROVIDER_BLOCKED ->
                        throw invalid("You can't use that email provider here. Use an address from another one.");
                case ADDRESS_BLOCKED -> throw invalid(EmailConfirmations.TAKEN);
                // The account already exists, so there's nothing left to approve.
                case ALLOWED, NEEDS_APPROVAL -> emails.change(account, email.strip(), generation);
            }
        } catch (MailNotSentException e) {
            limits.confirmationEmailNotCounted(request);
            throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "Couldn't send the confirmation email.");
        } catch (MailServersUnknownException e) {
            limits.confirmationEmailNotCounted(request);
            throw new Refused(HttpStatus.SERVICE_UNAVAILABLE, "Couldn't check that email address. Try again later.");
        } catch (Refused e) {
            throw e;
        } catch (RuntimeException e) {
            // Such as the database being down, which shouldn't use up the account's requests.
            limits.confirmationEmailNotCounted(request);
            throw e;
        }
    }

    @Override
    public void delete(UUID id, HttpServletRequest request, @Nullable String password) {
        check(request, account(id), () -> moderation.deleteOwn(id, password));
    }

    @Override
    public void move(UUID id, HttpServletRequest request, @Nullable String password, @Nullable String target) {
        var account = account(id);
        check(request, account, () -> accounts.passwordMatches(id, password));
        try {
            // The target may have only just listed this account.
            var found = targets.findFresh(id, target, account.uri()).orElseThrow(OwnAccount::unknown);
            migrations.moveLocal(id, found);
        } catch (RemoteActorResolver.ResolveLimitException e) {
            throw lookupLimit();
        } catch (InvalidMigrationException e) {
            throw invalid(e.getMessage() + ".");
        }
    }

    @Override
    public List<String> aliases(UUID id) {
        return List.copyOf(aliasAddresses(id).values());
    }

    private Map<URI, String> aliasAddresses(UUID id) {
        var aliases = migrations.aliases(id);
        var addresses = new LinkedHashMap<URI, String>();
        // Keep an alias removable even when its server has disappeared.
        aliases.forEach(uri -> addresses.put(uri, uri.toString()));
        actors.findByUris(aliases).stream().filter(Actor::isActive)
                .forEach(actor -> addresses.put(actor.uri(), actor.address()));
        return addresses;
    }

    @Override
    public void addAlias(UUID id, @Nullable String address) {
        try {
            migrations.addAlias(id, targets.find(id, address).orElseThrow(OwnAccount::unknown));
        } catch (RemoteActorResolver.ResolveLimitException e) {
            throw lookupLimit();
        } catch (InvalidMigrationException e) {
            throw invalid(e.getMessage() + ".");
        }
    }

    @Override
    public void removeAlias(UUID id, @Nullable String address) {
        var name = address == null ? "" : address.strip().replaceFirst("^@", "");
        var uri = Actor.isValidLocalUsername(name)
                ? actors.findLocalByUsername(name).map(Actor::uri)
                : aliasAddresses(id).entrySet().stream()
                        .filter(entry -> entry.getKey().toString().equals(name)
                                || (name.contains("@") && entry.getValue().equalsIgnoreCase(name)))
                        .map(Map.Entry::getKey).findFirst();
        if (uri.isEmpty() || !migrations.removeAlias(id, uri.get())) {
            throw invalid("That account isn't an alias.");
        }
    }

    @Override
    public boolean isTwoFactorOn(UUID id) {
        return twoFactor.isEnabled(id);
    }

    @Override
    public List<String> createRecoveryCodes(UUID id) {
        return twoFactor.createRecoveryCodes(id).orElseThrow(OwnAccount::unknown);
    }

    @Override
    public TwoFactorSetup startTwoFactorSetup(UUID id) {
        var account = account(id);
        var secret = TotpCodes.newSecret();
        if (!twoFactor.startSetup(id, secret)) {
            throw invalid("Two-factor login is already on.");
        }
        return new TwoFactorSetup(Base32.encode(secret), otpAuthUri(account, secret));
    }

    String otpAuthUri(Actor account, byte[] secret) {
        return TotpCodes.otpAuthUri(
                secret, instance.baseUrl().getHost(), account.username() + "@" + instance.accountDomain());
    }

    @Override
    public void confirmTwoFactor(UUID id, HttpServletRequest request, @Nullable String password, @Nullable String code) {
        // Read before the password is checked, so that a password reset meanwhile makes this fail.
        var generation = generation(id);
        var secret = twoFactor.pendingSecret(id)
                .orElseThrow(() -> invalid("Two-factor login isn't being set up, or is already on."));
        if (twoFactor.recoveryCodesLeft(id) == 0) {
            throw invalid("Get recovery codes before turning on two-factor login.");
        }
        checkPassword(id, request, password);
        limits.beginCodeCheck(request, id).ifPresent(OwnAccount::tooMany);
        boolean confirmed;
        try {
            var step = TotpCodes.matchingStep(secret, code == null ? "" : code.strip(), Instant.now());
            if (step.isEmpty()) {
                limits.loginFailed(request);
                throw invalid("That code didn't match. Check your phone's clock, and try the next code.");
            }
            confirmed = twoFactor.confirmWithPreparedCodes(id, secret, step.getAsLong(), generation);
            limits.loginSucceeded(request);
        } catch (RuntimeException e) {
            // This has no effect on a wrong code, which has already been counted.
            limits.loginNotCounted(request);
            throw e;
        }
        if (!confirmed) {
            throw invalid("Something changed during setup. Start setting up two-factor login again.");
        }
    }

    @Override
    public void disableTwoFactor(UUID id, HttpServletRequest request, @Nullable String password) {
        checkPassword(id, request, password);
        twoFactor.disable(id);
    }

    /**
     * @throws Refused if the password is wrong or can't be checked now
     */
    void checkPassword(UUID id, HttpServletRequest request, @Nullable String password) {
        check(request, account(id), () -> accounts.passwordMatches(id, password));
    }

    private Actor account(UUID id) {
        return actors.findLocalById(id).orElseThrow(OwnAccount::unknown);
    }

    private long generation(UUID id) {
        return accounts.loginGeneration(id).orElseThrow(OwnAccount::unknown);
    }

    private void check(HttpServletRequest request, Actor account, BooleanSupplier attempt) {
        limits.beginPasswordCheck(request, account.username()).ifPresent(OwnAccount::tooMany);
        boolean matched;
        try {
            matched = attempt.getAsBoolean();
        } catch (AccountActionRefusedException e) {
            limits.loginNotCounted(request);
            throw invalid(Objects.requireNonNull(e.getMessage()));
        } catch (PasswordHashingBusyException e) {
            limits.loginNotCounted(request);
            throw busy();
        } catch (RuntimeException e) {
            limits.loginNotCounted(request);
            throw e;
        }
        if (!matched) {
            limits.loginFailed(request);
            throw invalid("Incorrect password.");
        }
        limits.loginSucceeded(request);
    }

    private static void tooMany(Duration wait) {
        throw new Refused(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.",
                RateLimiter.retryAfterSeconds(wait));
    }

    private static Refused busy() {
        return new Refused(HttpStatus.SERVICE_UNAVAILABLE, "The server is busy. Try again in a moment.");
    }

    private static Refused lookupLimit() {
        return new Refused(HttpStatus.TOO_MANY_REQUESTS, "Too many lookups. Try again later.");
    }

    private static Refused unknown() {
        return invalid("That account couldn't be found.");
    }

    private static Refused invalid(String message) {
        return new Refused(HttpStatus.UNPROCESSABLE_CONTENT, message);
    }
}
