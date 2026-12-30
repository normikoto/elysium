package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Role;
import org.springframework.beans.factory.annotation.Autowired;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;
import java.util.stream.Collectors;

@Command(
        name = "set-role",
        mixinStandardHelpOptions = true,
        description = "Gives a local account a role, or makes it a regular user. Takes effect without restarting the "
                + "server.")
// picocli sets the spec and parameters before call().
@SuppressWarnings("NullAway.Init")
class SetRoleCommand implements Callable<Integer> {

    private ActorService actors;
    private LocalAccounts accounts;
    private AccountRoles roles;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "USERNAME", description = "The account's username.")
    private String username;

    @Parameters(
            index = "1",
            paramLabel = "ROLE",
            description = "admin, moderator, the name of a role made at /admin/roles, or user to remove the account's role.")
    private String roleName;

    @Autowired
    void wire(ActorService actors, LocalAccounts accounts, AccountRoles roles) {
        this.actors = actors;
        this.accounts = accounts;
        this.roles = roles;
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
        // Looked up here rather than by a converter, since arguments are parsed before there's a database to ask.
        var found = roles.findByName(roleName);
        if (found.isEmpty()) {
            err.println("There's no role named " + roleName + ". The roles are "
                    + roles.list().stream().map(Role::name).collect(Collectors.joining(", ")) + ", or user for none.");
            return 1;
        }

        var role = found.get();
        var change = accounts.setRole(actor.get().id(), role.id());
        if (change.isEmpty()) {
            err.println(username + " has no password, so it can't log in. Set one first with reset-password.");
            return 1;
        }

        if (change.get().changed()) {
            out.println(username + (role.isUser() ? " is now a regular user." : " now has the " + role.name() + " role."));
            if (change.get().revokedApps()) {
                out.println("Applications that had admin scopes on this account lost their access, and need authorizing again.");
            }
            if (role.isUser()) {
                out.println("Anyone already logged in through a browser stays logged in, and would have the role again if "
                        + "it comes back. If the account may be compromised, run reset-password before giving it back.");
            }
        } else {
            out.println(username + (role.isUser() ? " is already a regular user." : " already has the " + role.name() + " role."));
        }
        if (!change.get().adminsRemain()) {
            out.println("This server has no admins. Use this command to choose one.");
        }
        return 0;
    }
}
