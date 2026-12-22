package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.InvalidIpBlockException;
import dev.biribiri.elysium.moderation.IpBlocks;
import dev.biribiri.elysium.moderation.IpRange;
import org.springframework.beans.factory.annotation.Autowired;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

@Command(
        name = "remove-ip-block",
        mixinStandardHelpOptions = true,
        description = "Removes a block on an IP address or range. A running server follows within a minute.")
// picocli sets the spec and parameters before call().
@SuppressWarnings("NullAway.Init")
class RemoveIpBlockCommand implements Callable<Integer> {

    private IpBlocks blocks;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", paramLabel = "BLOCK", description = "The block's range or ID, from list-ip-blocks.")
    private String block;

    @Autowired
    void wire(IpBlocks blocks) {
        this.blocks = blocks;
    }

    @Override
    public Integer call() {
        boolean removed;
        try {
            var id = Ids.parse(block);
            removed = id.isPresent() ? blocks.delete(id.get()) : blocks.delete(IpRange.parse(block));
        } catch (InvalidIpBlockException _) {
            removed = false;
        }
        if (!removed) {
            spec.commandLine().getErr().println("There's no block on " + block + ". See list-ip-blocks for those there are.");
            return 1;
        }
        spec.commandLine().getOut().println("Removed the block on " + block);
        return 0;
    }
}
