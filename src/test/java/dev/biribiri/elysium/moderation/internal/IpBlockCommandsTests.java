package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class IpBlockCommandsTests {

    private static final String OWN_ADDRESS = "127.0.0.1";

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    @Autowired
    private IpBlocks blocks;

    @BeforeEach
    void removeBlocks() {
        blocks.all().forEach(block -> blocks.delete(block.id()));
    }

    @Test
    void listsBlocks() {
        assertThat(list()).isZero();
        assertThat(out.toString()).contains("No IP addresses are blocked");

        var expiresAt = Instant.now().plus(Duration.ofDays(1));
        var block = blocks.create("192.0.2.0/24", IpBlock.Severity.NO_ACCESS, "Spam\u001b[2J", expiresAt, OWN_ADDRESS);
        blocks.create("2001:db8::/64", IpBlock.Severity.SIGN_UP_BLOCK, null, null, OWN_ADDRESS);

        assertThat(list()).isZero();
        assertThat(out.toString())
                .contains(block.id() + "  192.0.2.0/24  no_access  expires " + block.expiresAt())
                .contains("    Spam?[2J")
                .contains("2001:db8::/64  sign_up_block  never expires");
    }

    @Test
    void removesABlockByItsRangeOrId() {
        blocks.create("192.0.2.0/24", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);
        var other = blocks.create("192.0.2.1", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);

        assertThat(remove("192.0.2.0/24")).isZero();
        assertThat(blocks.all()).containsExactly(other);
        assertThat(remove(other.id().toString())).isZero();
        assertThat(blocks.all()).isEmpty();
    }

    @Test
    void saysWhenThereIsNoSuchBlock() {
        blocks.create("192.0.2.0/24", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);

        assertThat(remove("192.0.2.1")).isOne();
        assertThat(remove("nonsense")).isOne();

        assertThat(err.toString()).contains("There's no block on 192.0.2.1").contains("There's no block on nonsense");
        assertThat(blocks.all()).hasSize(1);
    }

    private int list() {
        var command = new ListIpBlocksCommand();
        command.wire(blocks);
        return run(command);
    }

    private int remove(String block) {
        var command = new RemoveIpBlockCommand();
        command.wire(blocks);
        return run(command, block);
    }

    private int run(Callable<Integer> command, String... args) {
        return new CommandLine(command)
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(args);
    }
}
