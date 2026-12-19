package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.PendingAccount;
import dev.biribiri.elysium.auth.Role;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Builds admin account responses, loading roles and email addresses for all of the accounts together rather than one
 * query each.
 */
@Component
class AdminAccountResponses {

    private final ActorService actors;
    private final AccountActions accounts;
    private final AccountResponses accountResponses;
    private final InstanceProperties instance;

    AdminAccountResponses(
            ActorService actors, AccountActions accounts, AccountResponses accountResponses, InstanceProperties instance) {
        this.actors = actors;
        this.accounts = accounts;
        this.accountResponses = accountResponses;
        this.instance = instance;
    }

    AdminAccountResponse one(Actor account) {
        return list(List.of(account)).getFirst();
    }

    List<AdminAccountResponse> list(Collection<Actor> found) {
        var ids = found.stream().map(Actor::id).toList();
        var roles = accounts.rolesAmong(ids);
        var emails = accounts.emailsOf(ids);
        var disabled = accounts.disabledAmong(ids);
        var sensitized = accounts.sensitizedAmong(ids);
        var built = accountResponses.byId(found);
        return found.stream()
                .map(account -> from(
                        account, Objects.requireNonNull(built.get(account.id())), roles.get(account.id()),
                        disabled.contains(account.id()), sensitized.contains(account.id()), emails.get(account.id())))
                .toList();
    }

    /**
     * Shows a sign-up waiting for approval as the account it would become, which is never an admin.
     */
    AdminAccountResponse pending(PendingAccount signUp) {
        return new AdminAccountResponse(
                signUp.id().toString(),
                signUp.username(),
                null,
                signUp.email(),
                ApiTimestamps.format(signUp.createdAt()),
                new AdminAccountResponse.Role("User"),
                true,
                false,
                false,
                false,
                false,
                false,
                signUp.reason(),
                AccountResponse.forSignUp(signUp, instance));
    }

    /**
     * @return a {@link java.util.HashMap}, so that looking up a null ID finds nothing
     */
    Map<UUID, AdminAccountResponse> byId(Collection<Actor> found) {
        var accounts = List.copyOf(found);
        var responses = list(accounts);
        var byId = new HashMap<UUID, AdminAccountResponse>();
        for (var i = 0; i < accounts.size(); i++) {
            byId.put(accounts.get(i).id(), responses.get(i));
        }
        return byId;
    }

    private AdminAccountResponse from(
            Actor account, AccountResponse response, @Nullable Role role, boolean disabled, boolean sensitized,
            @Nullable String email) {
        var local = actors.isLocal(account);
        return new AdminAccountResponse(
                account.id().toString(),
                account.username(),
                local ? null : account.domain(),
                email,
                ApiTimestamps.format(account.createdAt()),
                local ? new AdminAccountResponse.Role(name(role)) : null,
                true,
                true,
                disabled,
                !account.isActive(),
                Boolean.TRUE.equals(response.limited()),
                sensitized,
                null,
                response);
    }

    private static String name(@Nullable Role role) {
        return switch (role == null ? Role.USER : role) {
            case ADMIN -> "Admin";
            case MODERATOR -> "Moderator";
            case USER -> "User";
        };
    }
}
