package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Role;
import org.springframework.beans.factory.annotation.Autowired;
import picocli.CommandLine.Command;
import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;
import picocli.CommandLine.TypeConversionException;

import java.util.Locale;
import java.util.concurrent.Callable;

@Command(
        name = "set-role",
        mixinStandardHelpOptions = true,
        description = "Gives a local account the admin or moderator role, or makes it a regular user. Takes effect without "
                + "restarting the server.")
// picocli sets the spec and parameters before call().
@SuppressWarnings("NullAway.Init")
class SetRoleCommand implements Callable<Integer> {

    private ActorService actors;
    private LocalAccounts accounts;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "USERNAME", description = "The account's username.")
    private String username;

    @Parameters(
            index = "1",
            paramLabel = "ROLE",
            description = "admin, moderator, or user to remove the account's role.",
            converter = RoleConverter.class)
    private Role role;

    @Autowired
    void wire(ActorService actors, LocalAccounts accounts) {
        this.actors = actors;
        this.accounts = accounts;
    }

    @Override
    public Integer call() {
        var out = spec.commandLine().getOut();
        var err = spec.commandLine().getErr();
        // Including a suspended account, which may be suspended because it's compromised.
        var actor = actors.findAnyLocalByUsername(username).filter(found -> !found.isDeleted());
        if (actor.isEmpty()) {
            err.println("There's no local account named " + username);
            return 1;
        }

        var change = accounts.setRole(actor.get().id(), role);
        if (change.isEmpty()) {
            err.println(username + " has no password, so it can't log in. Set one first with reset-password.");
            return 1;
        }

        var name = switch (role) {
            case ADMIN -> "an admin";
            case MODERATOR -> "a moderator";
            case USER -> "a regular user";
        };
        if (change.get().changed()) {
            out.println(username + " is now " + name + ".");
            if (change.get().revokedApps()) {
                out.println("Applications that had admin scopes on this account lost their access, and need authorizing again.");
            }
            if (role == Role.USER) {
                out.println("Anyone already logged in through a browser stays logged in, and would have the role again if "
                        + "it comes back. If the account may be compromised, run reset-password before giving it back.");
            }
        } else {
            out.println(username + " is already " + name + ".");
        }
        if (!change.get().roleManagersRemain()) {
            out.println("This server has no admins. Use this command to choose one.");
        }
        return 0;
    }

    static class RoleConverter implements ITypeConverter<Role> {

        @Override
        public Role convert(String value) {
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "admin" -> Role.ADMIN;
                case "moderator" -> Role.MODERATOR;
                case "user" -> Role.USER;
                default -> throw new TypeConversionException("expected admin, moderator, or user");
            };
        }
    }
}
