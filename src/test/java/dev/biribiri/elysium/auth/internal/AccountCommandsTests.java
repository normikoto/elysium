package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"elysium.instance.base-url=https://elysium.example", "elysium.jobs.worker-enabled=false"})
class AccountCommandsTests {

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    @Autowired
    private ActorService actors;
    @Autowired
    private AccountActions accounts;
    @Autowired
    private LocalAccounts localAccounts;

    @Autowired
    private AccountRoles roles;
    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @Test
    void suspendsAndUnsuspendsALocalAccount() {
        var name = account();

        assertThat(suspend(name)).isZero();
        assertThat(actors.findLocalByUsername(name)).isEmpty();
        assertThat(actors.findAnyLocalByUsername(name).orElseThrow().isSuspended()).isTrue();

        assertThat(unsuspend(name)).isZero();
        assertThat(actors.findLocalByUsername(name)).isPresent();
    }

    @Test
    void suspendsARemoteAccountByItsUri() {
        var domain = "r" + UUID.randomUUID() + ".example";
        var uri = URI.create("https://" + domain + "/users/bob");
        actors.upsertRemote(new RemoteActorProfile(uri, "bob", domain, URI.create(uri + "/inbox"), null, null, null));

        assertThat(suspend(uri.toString())).isZero();

        assertThat(actors.findByUri(uri).orElseThrow().isSuspended()).isTrue();
    }

    @Test
    void reportsAnAccountThatDoesNotExist() {
        assertThat(suspend("nobodyhere")).isOne();
        assertThat(err.toString()).contains("There's no account named nobodyhere");
    }

    @Test
    void reportsUnsuspendingAnAccountThatIsNotSuspended() {
        assertThat(unsuspend(account())).isOne();
        assertThat(err.toString()).contains("isn't suspended");
    }

    @Test
    void deletesWithoutAskingWhenToldTo() {
        var name = account();

        assertThat(new CommandLine(wired(new DeleteAccountCommand()))
                .setOut(new PrintWriter(out))
                .setErr(new PrintWriter(err))
                .execute(name, "--yes")).isZero();

        assertThat(actors.findAnyLocalByUsername(name).orElseThrow().isDeleted()).isTrue();
        assertThat(new CommandLine(wired(new DeleteAccountCommand()))
                .setOut(new PrintWriter(out))
                .setErr(new PrintWriter(err))
                .execute(name, "--yes")).isOne();
    }

    @Test
    void aSuspendedAccountsPasswordAndRoleCanStillBeChanged() {
        var name = account();
        var id = actors.findLocalByUsername(name).orElseThrow().id();
        new CommandLine(wired(new SuspendAccountCommand())).execute(name);
        var reset = new ResetPasswordCommand();
        reset.wire(actors, localAccounts, () -> "a long enough password");
        var setRole = new SetRoleCommand();
        setRole.wire(actors, localAccounts, roles);

        assertThat(new CommandLine(reset).setErr(new PrintWriter(err)).execute(name)).isZero();
        assertThat(new CommandLine(setRole).setErr(new PrintWriter(err)).execute(name, "admin")).isZero();

        assertThat(localAccounts.passwordMatches(id, "a long enough password")).isTrue();
        assertThat(localAccounts.roleOf(id).id()).isEqualTo(Role.ADMIN_ID);
        jdbc.sql("UPDATE account_credential SET role_id = NULL WHERE actor_id = :id").param("id", id).update();
    }

    @Test
    void limitsAndUnlimitsAnAccount() {
        var name = account();
        var id = actors.findLocalByUsername(name).orElseThrow().id();
        var limit = new LimitAccountCommand();
        limit.wire(actors, accounts);
        var unlimit = new UnlimitAccountCommand();
        unlimit.wire(actors, accounts);

        assertThat(new CommandLine(limit).setOut(new PrintWriter(out)).execute(name)).isZero();
        assertThat(accounts.limitedAmong(List.of(id))).containsExactly(id);
        assertThat(new CommandLine(unlimit).setOut(new PrintWriter(out)).execute(name)).isZero();
        assertThat(accounts.limitedAmong(List.of(id))).isEmpty();
        assertThat(new CommandLine(limit).setErr(new PrintWriter(err)).execute("nobody" + name)).isOne();
    }

    @Test
    void marksAnAccountsMediaSensitiveAndStops() {
        var name = account();
        var id = actors.findLocalByUsername(name).orElseThrow().id();
        var sensitize = new SensitizeAccountCommand();
        sensitize.wire(actors, accounts);
        var unsensitize = new UnsensitizeAccountCommand();
        unsensitize.wire(actors, accounts);

        assertThat(new CommandLine(sensitize).setOut(new PrintWriter(out)).execute(name)).isZero();
        assertThat(accounts.sensitizedAmong(List.of(id))).containsExactly(id);
        assertThat(new CommandLine(unsensitize).setOut(new PrintWriter(out)).execute(name)).isZero();
        assertThat(accounts.sensitizedAmong(List.of(id))).isEmpty();
        assertThat(new CommandLine(sensitize).setErr(new PrintWriter(err)).execute("nobody" + name)).isOne();
    }

    @Test
    void aDeletedAccountsPasswordCannotBeSet() {
        var name = account();
        accounts.delete(actors.findLocalByUsername(name).orElseThrow().id(), Optional.empty());
        var reset = new ResetPasswordCommand();
        reset.wire(actors, localAccounts, () -> "a long enough password");

        assertThat(new CommandLine(reset).setErr(new PrintWriter(err)).execute(name)).isOne();
    }

    @Test
    void createUserSaysASuspendedOrDeletedUsernameIsTakenBeforeAskingForAPassword() {
        var name = account();
        accounts.suspend(actors.findLocalByUsername(name).orElseThrow().id(), Optional.empty());
        var create = new CreateUserCommand();
        create.wire(actors, localAccounts, () -> {
            throw new AssertionError("Shouldn't ask for a password");
        });

        assertThat(new CommandLine(create).setErr(new PrintWriter(err)).execute(name)).isOne();

        assertThat(err.toString()).contains("taken");
    }

    @Test
    void refusesTheLastAdmin() {
        var name = account();
        var id = actors.findLocalByUsername(name).orElseThrow().id();
        jdbc.sql("UPDATE account_credential SET role_id = NULL WHERE actor_id <> :id").param("id", id).update();
        jdbc.sql("""
                        INSERT INTO account_credential (actor_id, password_hash, role_id) VALUES (:id, 'unused', 'admin')
                        ON CONFLICT (actor_id) DO UPDATE SET role_id = 'admin'
                        """)
                .param("id", id)
                .update();

        assertThat(suspend(name)).isOne();

        assertThat(err.toString()).contains("last admin");
        assertThat(actors.findLocalByUsername(name)).isPresent();
    }

    private int suspend(String account) {
        var command = new SuspendAccountCommand();
        command.wire(actors, accounts);
        return new CommandLine(command).setOut(new PrintWriter(out)).setErr(new PrintWriter(err)).execute(account);
    }

    private int unsuspend(String account) {
        var command = new UnsuspendAccountCommand();
        command.wire(actors, accounts);
        return new CommandLine(command).setOut(new PrintWriter(out)).setErr(new PrintWriter(err)).execute(account);
    }

    private SuspendAccountCommand wired(SuspendAccountCommand command) {
        command.wire(actors, accounts);
        return command;
    }

    private DeleteAccountCommand wired(DeleteAccountCommand command) {
        command.wire(actors, accounts);
        return command;
    }

    private String account() {
        var name = "c" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        actors.createLocalIfAbsent(name, actor -> {
        });
        return name;
    }
}
