package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.moderation.IpBlocks;
import org.springframework.beans.factory.annotation.Autowired;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

@Command(
        name = "list-ip-blocks",
        mixinStandardHelpOptions = true,
        description = "Lists the IP addresses that are blocked, newest first.")
// picocli sets the spec before call().
@SuppressWarnings("NullAway.Init")
class ListIpBlocksCommand implements Callable<Integer> {

    private IpBlocks blocks;

    @Spec
    private CommandSpec spec;

    @Autowired
    void wire(IpBlocks blocks) {
        this.blocks = blocks;
    }

    @Override
    public Integer call() {
        var out = spec.commandLine().getOut();
        var found = blocks.all();
        if (found.isEmpty()) {
            out.println("No IP addresses are blocked");
            return 0;
        }
        for (var block : found) {
            out.println(block.id() + "  " + block.range() + "  " + block.severity().value() + "  "
                    + (block.expiresAt() == null ? "never expires" : "expires " + block.expiresAt()));
            // The terminal would run escape sequences that an app had put in one.
            block.comment().lines().forEach(line -> out.println("    " + line.replaceAll("\\p{Cntrl}", "?")));
        }
        return 0;
    }
}
