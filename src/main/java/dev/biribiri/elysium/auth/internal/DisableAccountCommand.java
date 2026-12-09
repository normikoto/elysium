package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.AccountActions;
import org.springframework.beans.factory.annotation.Autowired;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.util.Optional;
import java.util.concurrent.Callable;

@Command(
        name = "disable-account",
        mixinStandardHelpOptions = true,
        description = "Stops a local account logging in, ending its sessions and refusing its tokens, without hiding it. Takes effect without restarting the server.")
// picocli sets the spec and parameters before call().
@SuppressWarnings("NullAway.Init")
class DisableAccountCommand implements Callable<Integer> {

    private ActorService actors;
    private AccountActions accounts;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "USERNAME", description = "The username of a local account.")
    private String account;

    @Autowired
    void wire(ActorService actors, AccountActions accounts) {
        this.actors = actors;
        this.accounts = accounts;
    }

    @Override
    public Integer call() {
        var actor = AccountCommandTarget.find(actors, account);
        try {
            if (actor.isEmpty() || !accounts.setDisabled(actor.get().id(), true, Optional.empty())) {
                spec.commandLine().getErr().println("There's no account named " + account);
                return 1;
            }
        } catch (AccountActionRefusedException e) {
            spec.commandLine().getErr().println(e.getMessage());
            return 1;
        }
        spec.commandLine().getOut().println(account + " can no longer log in.");
        return 0;
    }
}
