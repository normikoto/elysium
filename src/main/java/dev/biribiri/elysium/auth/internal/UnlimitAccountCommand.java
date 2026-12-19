package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.AccountActions;
import org.springframework.beans.factory.annotation.Autowired;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.util.Optional;
import java.util.concurrent.Callable;

@Command(
        name = "unlimit-account",
        mixinStandardHelpOptions = true,
        description = "Ends an admin's limit on a local or remote account. A limit on its server still applies. Takes effect without restarting the server.")
// picocli sets the spec and parameters before call().
@SuppressWarnings("NullAway.Init")
class UnlimitAccountCommand implements Callable<Integer> {

    private ActorService actors;
    private AccountActions accounts;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "ACCOUNT", description = "A local username, or the URI of a remote account.")
    private String account;

    @Autowired
    void wire(ActorService actors, AccountActions accounts) {
        this.actors = actors;
        this.accounts = accounts;
    }

    @Override
    public Integer call() {
        var actor = AccountCommandTarget.find(actors, account);
        if (actor.isEmpty() || !accounts.setLimited(actor.get().id(), false, Optional.empty())) {
            spec.commandLine().getErr().println("There's no account named " + account);
            return 1;
        }
        spec.commandLine().getOut().println(account + " is no longer limited. A limit on its server still applies.");
        return 0;
    }
}
