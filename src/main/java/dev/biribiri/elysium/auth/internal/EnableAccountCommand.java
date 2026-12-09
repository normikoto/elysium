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
        name = "enable-account",
        mixinStandardHelpOptions = true,
        description = "Lets a local account whose logins were disabled log in again, and its tokens work again. Takes effect without restarting the server.")
// picocli sets the spec and parameters before call().
@SuppressWarnings("NullAway.Init")
class EnableAccountCommand implements Callable<Integer> {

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
            if (actor.isEmpty() || !accounts.setDisabled(actor.get().id(), false, Optional.empty())) {
                spec.commandLine().getErr().println("There's no account named " + account);
                return 1;
            }
        } catch (AccountActionRefusedException e) {
            spec.commandLine().getErr().println(e.getMessage());
            return 1;
        }
        spec.commandLine().getOut().println(account + " can log in again.");
        return 0;
    }
}
