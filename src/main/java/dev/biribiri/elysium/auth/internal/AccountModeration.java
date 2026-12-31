package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.StaffAction;
import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.CanonicalEmailBlocks;
import dev.biribiri.elysium.moderation.InvalidWarningException;
import dev.biribiri.elysium.moderation.Reports;
import dev.biribiri.elysium.moderation.Warnings;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The server's {@link AccountActions}. It refuses to let staff act on their own account or on one they don't outrank, or
 * to leave the server without an active admin.
 */
@Service
class AccountModeration implements AccountActions {

    private final ActorService actors;
    private final LocalAccounts accounts;
    private final SignUps signUps;
    private final CanonicalEmailBlocks emailBlocks;
    private final Reports reports;
    private final Warnings warnings;
    private final TransactionTemplate transaction;

    AccountModeration(
            ActorService actors,
            LocalAccounts accounts,
            SignUps signUps,
            CanonicalEmailBlocks emailBlocks,
            Reports reports,
            Warnings warnings,
            PlatformTransactionManager transactionManager) {
        this.actors = actors;
        this.accounts = accounts;
        this.signUps = signUps;
        this.emailBlocks = emailBlocks;
        this.reports = reports;
        this.warnings = warnings;
        this.transaction = new TransactionTemplate(transactionManager);
        // Whatever the database's default is, counting admins has to see what's been committed while waiting for the
        // lock.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public boolean act(UUID accountId, StaffAction action, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        var local = actors.isLocal(account.get());
        var text = Warnings.cleanText(action.text());
        transaction.executeWithoutResult(status -> {
            // These join this transaction, so that a refusal or a failure leaves nothing done.
            switch (action.action()) {
                case NONE -> refuseWarning(account.get(), actingAccount);
                case DISABLE -> setDisabled(accountId, true, actingAccount);
                case SENSITIVE -> setSensitized(accountId, true, actingAccount);
                case SILENCE -> setLimited(accountId, true, actingAccount);
                case SUSPEND -> suspend(accountId, actingAccount);
                case DELETE_STATUSES -> throw new IllegalArgumentException("Not done to an account");
            }
            var report = Optional.ofNullable(action.reportId()).map(id -> reports.find(id)
                    .filter(found -> found.targetId().equals(accountId))
                    .orElseThrow(() -> new InvalidWarningException("The report has to be about this account.")));
            report.ifPresent(found -> reports.resolve(found.id(), actingAccount.orElse(null)));
            if (local) {
                warnings.issue(accountId, actingAccount.orElse(null), action.action(), text, report.orElse(null),
                        action.notified());
            }
        });
        return true;
    }

    private void refuseWarning(Actor account, Optional<UUID> actingAccount) {
        if (!actors.isLocal(account)) {
            throw new AccountActionRefusedException("Only local accounts can be warned.");
        }
        refuseIfSelf(account.id(), actingAccount, "You can't warn your own account.");
        refuseIfOutranked(account, actingAccount);
    }

    /**
     * Approves or rejects an account's appeal of a warning. Approving one undoes what the warning was for if it's still
     * so, whoever did it last. A plain warning and removed statuses have nothing to undo.
     *
     * @return whether the appeal was waiting, which it isn't if someone else decided on it first
     * @throws AccountActionRefusedException if it's the appeal of who's asking, or of an account they don't outrank
     */
    boolean decideAppeal(UUID warningId, boolean approve, UUID actingAccount) {
        var warning = warnings.find(warningId);
        var account = warning.flatMap(found -> find(found.targetId()));
        if (account.isEmpty()) {
            return false;
        }
        var acting = Optional.of(actingAccount);
        // Checked by itself, since admins outrank each other, which includes themselves.
        refuseIfSelf(account.get().id(), acting, "You can't decide on your own appeal.");
        return Boolean.TRUE.equals(transaction.execute(status -> {
            // Taken first, as suspending does, so that the two can't each wait for the other.
            accounts.lockRoleManagers();
            refuseIfOutranked(account.get(), acting);
            if (!warnings.decide(warning.get(), actingAccount, approve)) {
                return false;
            }
            if (approve) {
                undo(warning.get(), acting);
            }
            return true;
        }));
    }

    private void undo(AccountWarning warning, Optional<UUID> actingAccount) {
        var accountId = warning.targetId();
        switch (warning.action()) {
            case SUSPEND -> {
                if (actors.findById(accountId).filter(Actor::isSuspended).isPresent()) {
                    unsuspend(accountId, actingAccount);
                }
            }
            case SILENCE -> setLimited(accountId, false, actingAccount);
            case SENSITIVE -> setSensitized(accountId, false, actingAccount);
            case DISABLE -> setDisabled(accountId, false, actingAccount);
            case NONE, DELETE_STATUSES -> {
            }
        }
    }

    @Override
    public boolean suspend(UUID accountId, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        refuseIfSelf(accountId, actingAccount, "You can't suspend your own account.");
        transaction.executeWithoutResult(status -> {
            accounts.lockRoleManagers();
            refuseIfOutranked(account.get(), actingAccount);
            refuseIfLastAdmin(accountId, "This server's last admin can't be suspended. Choose another admin first.");
            // Only when this starts the suspension, so that suspending again doesn't restore a block an admin has removed.
            if (actors.suspend(accountId)) {
                // Waits for an address that's being confirmed right now, which would otherwise be missed.
                accounts.lockRoles(List.of(accountId));
                // Keeps them from signing up again with a variant of the same address.
                accounts.emailsOf(List.of(accountId)).values()
                        .forEach(email -> emailBlocks.createForSuspended(accountId, email));
            }
            // Otherwise a session that isn't used during the suspension would work again once it ends.
            accounts.endSessions(accountId);
        });
        return true;
    }

    /**
     * Only accounts on other servers have attachments that are downloaded, so only theirs can be rejected.
     *
     * @return whether there's an account with this ID
     * @throws AccountActionRefusedException if it's a local account
     */
    public boolean setMediaRejected(UUID accountId, boolean rejected) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        // Remote accounts have no role, so there's no rank to check.
        if (actors.isLocal(account.get())) {
            throw new AccountActionRefusedException("Only the media of accounts on other servers can be rejected.");
        }
        actors.setMediaRejected(accountId, rejected);
        return true;
    }

    public Set<UUID> mediaRejectedAmong(Collection<UUID> accountIds) {
        return actors.mediaRejectedAmong(accountIds);
    }

    @Override
    public boolean setLimited(UUID accountId, boolean limited, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        transaction.executeWithoutResult(status -> {
            refuseIfOutranked(account.get(), actingAccount);
            actors.setLimited(accountId, limited);
        });
        return true;
    }

    @Override
    public Set<UUID> limitedAmong(Collection<UUID> accountIds) {
        return actors.limitedAmong(accountIds);
    }

    @Override
    public boolean setSensitized(UUID accountId, boolean sensitized, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        transaction.executeWithoutResult(status -> {
            refuseIfOutranked(account.get(), actingAccount);
            actors.setSensitized(accountId, sensitized);
        });
        return true;
    }

    @Override
    public Set<UUID> sensitizedAmong(Collection<UUID> accountIds) {
        return actors.sensitizedAmong(accountIds);
    }

    /**
     * @return those of these accounts that an admin has limited, which is what can be undone on the account
     */
    public Set<UUID> limitedByAdminAmong(Collection<UUID> accountIds) {
        return actors.limitedByAdminAmong(accountIds);
    }

    @Override
    public boolean unsuspend(UUID accountId, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        transaction.executeWithoutResult(status -> {
            // Otherwise an account with a variant of the address that's being suspended meanwhile could end up without a block.
            accounts.lockRoleManagers();
            refuseIfOutranked(account.get(), actingAccount);
            if (!actors.unsuspend(accountId)) {
                throw new AccountActionRefusedException("That account isn't suspended.");
            }
            emailBlocks.removeForUnsuspended(accountId, accounts.emailsOfSuspended());
        });
        return true;
    }

    @Override
    public boolean setDisabled(UUID accountId, boolean disabled, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        if (!actors.isLocal(account.get())) {
            throw new AccountActionRefusedException(
                    "Only local accounts log in here, so only theirs can be disabled. Suspend it instead.");
        }
        if (!disabled) {
            transaction.executeWithoutResult(status -> {
                refuseIfOutranked(account.get(), actingAccount);
                accounts.setDisabled(accountId, false);
            });
            return true;
        }
        refuseIfSelf(accountId, actingAccount, "You can't disable your own account.");
        transaction.executeWithoutResult(status -> {
            accounts.lockRoleManagers();
            refuseIfOutranked(account.get(), actingAccount);
            refuseIfLastAdmin(accountId, "This server's last admin can't be disabled. Choose another admin first.");
            accounts.setDisabled(accountId, true);
        });
        return true;
    }

    @Override
    public Set<UUID> disabledAmong(Collection<UUID> accountIds) {
        return accounts.disabledAmong(accountIds);
    }

    /**
     * An admin is asking, so there's already an account, and {@link FirstAccountRefusedException} can't happen.
     */
    @Override
    public boolean approve(UUID signUpId) {
        return signUps.approve(signUpId);
    }

    @Override
    public boolean reject(UUID signUpId) {
        return signUps.reject(signUpId);
    }

    @Override
    public boolean delete(UUID accountId, Optional<UUID> actingAccount) {
        var account = find(accountId);
        if (account.isEmpty()) {
            return false;
        }
        if (!actors.isLocal(account.get())) {
            throw new AccountActionRefusedException(
                    "Only local accounts can be deleted, because another server has this one. Suspend it instead.");
        }
        refuseIfSelf(accountId, actingAccount, "You can't delete your own account from here.");
        remove(account.get(), actingAccount);
        return true;
    }

    /**
     * Deletes the account of whoever's logged in, which only needs their password.
     *
     * @return whether the password was right. If it wasn't, nothing has changed.
     * @throws AccountActionRefusedException if this is the server's last admin
     * @throws PasswordHashingBusyException  if too many passwords are being checked already
     */
    boolean deleteOwn(UUID accountId, @Nullable String password) {
        if (!accounts.passwordMatches(accountId, password)) {
            return false;
        }
        // Nobody acts on it but its own user, so there's no rank to check.
        find(accountId).ifPresent(account -> remove(account, Optional.empty()));
        return true;
    }

    @Override
    public Map<UUID, Role> rolesAmong(Collection<UUID> accountIds) {
        return accounts.rolesAmong(accountIds);
    }

    @Override
    public Set<UUID> activeWith(Permission permission) {
        return accounts.activeWith(permission);
    }

    @Override
    public Map<UUID, String> emailsOf(Collection<UUID> accountIds) {
        return accounts.emailsOf(accountIds);
    }

    private void remove(Actor account, Optional<UUID> actingAccount) {
        transaction.executeWithoutResult(status -> {
            accounts.lockRoleManagers();
            refuseIfOutranked(account, actingAccount);
            refuseIfLastAdmin(account.id(), "This server's last admin can't be deleted. Choose another admin first.");
            var suspendedEmail = accounts.emailsOfSuspended().get(account.id());
            if (actors.markDeleted(account.id())) {
                if (suspendedEmail != null) {
                    emailBlocks.keepForDeleted(suspendedEmail);
                }
                accounts.removeCredentials(account.id());
            }
        });
    }

    private Optional<Actor> find(UUID accountId) {
        return actors.findById(accountId).filter(account -> !account.isDeleted());
    }

    private static void refuseIfSelf(UUID accountId, Optional<UUID> actingAccount, String message) {
        if (actingAccount.filter(accountId::equals).isPresent()) {
            throw new AccountActionRefusedException(message);
        }
    }

    /**
     * Stops staff from acting on accounts whose role doesn't rank below theirs, their own included, so that they can't undo
     * what an admin did to their account. Only local accounts have roles. It has to run in the transaction that makes the
     * change, after {@link LocalAccounts#lockRoleManagers} if that takes it, since it locks both accounts' roles until
     * the change commits, so that a role given meanwhile can't let it act on an account it no longer outranks.
     */
    private void refuseIfOutranked(Actor account, Optional<UUID> actingAccount) {
        if (actingAccount.isEmpty() || !actors.isLocal(account)) {
            return;
        }
        var roles = accounts.lockRoles(List.of(account.id(), actingAccount.get()));
        var target = roles.getOrDefault(account.id(), Role.USER);
        if (!roles.getOrDefault(actingAccount.get(), Role.USER).outranks(target)) {
            throw outranked(target);
        }
    }

    static AccountActionRefusedException outranked(Role target) {
        return new AccountActionRefusedException("That account has the " + target.name()
                + " role, so only someone whose role ranks above it can do that.");
    }

    /**
     * Refuses to leave the server without an active admin, which would need a command to choose a new one. The caller has to
     * have taken {@link LocalAccounts#lockRoleManagers} in the same transaction, so that this is still true when the change
     * commits.
     */
    private void refuseIfLastAdmin(UUID accountId, String message) {
        if (accounts.isLastAdmin(accountId)) {
            throw new AccountActionRefusedException(message);
        }
    }
}
