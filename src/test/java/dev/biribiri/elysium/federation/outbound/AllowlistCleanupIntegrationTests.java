package dev.biribiri.elysium.federation.outbound;

import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.moderation.DomainAllows;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Runs the real scheduler, in a context of its own, since turning allowlist mode on removes what every other server has
 * stored here.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://allowlist-cleanup.example",
        "db-scheduler.polling-interval=PT0.1S",
        "db-scheduler.heartbeat-interval=PT1S"
})
class AllowlistCleanupIntegrationTests {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    private DomainAllows allows;
    @Autowired
    private ActorService actors;
    @Autowired
    private JdbcClient jdbc;

    private Actor local;

    @BeforeEach
    void setUp() {
        allows.setEnabled(false);
        var name = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        actors.createLocalIfAbsent(name, actor -> {
        });
        local = actors.findLocalByUsername(name).orElseThrow();
    }

    @AfterEach
    void turnTheModeOff() {
        allows.setEnabled(false);
    }

    @Test
    void turningTheModeOnRemovesWhatServersThatArentAllowedStored() {
        var friendsDomain = newDomain();
        var friend = remote("social." + friendsDomain);
        var stranger = remote(newDomain());
        follow(friend, local);
        follow(stranger, local);
        allows.create(friendsDomain);

        allows.setEnabled(true);

        await().atMost(WAIT).until(() -> follows(stranger) == 0);
        assertThat(follows(friend)).isOne();
        // Turning the mode on can cut off every server at once, so nobody is told of what it ends.
        assertThat(jdbc.sql("SELECT count(*) FROM follow_severance WHERE account_id = :id")
                .param("id", local.id()).query(Long.class).single()).isZero();
    }

    @Test
    void removingAnAllowWhileTheModeIsOnRemovesWhatItsServerStored() {
        var domain = newDomain();
        var friend = remote(domain);
        follow(friend, local);
        var allow = allows.create(domain);
        allows.setEnabled(true);

        allows.delete(allow.id());

        await().atMost(WAIT).until(() -> follows(friend) == 0);
    }

    private Actor remote(String domain) {
        var uri = URI.create("https://" + domain + "/users/" + UUID.randomUUID());
        return actors.upsertRemote(new RemoteActorProfile(uri, "bob", domain, URI.create(uri + "/inbox"), null, null, null));
    }

    private void follow(Actor follower, Actor followed) {
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri, activity_at)
                        VALUES (:id, :follower, :followed, 'accepted', :activity, now())
                        """)
                .param("id", UUID.randomUUID())
                .param("follower", follower.id())
                .param("followed", followed.id())
                .param("activity", "https://example.test/activities/" + UUID.randomUUID())
                .update();
    }

    private long follows(Actor actor) {
        return jdbc.sql("SELECT count(*) FROM follow WHERE follower_id = :id OR followed_id = :id")
                .param("id", actor.id())
                .query(Long.class)
                .single();
    }

    private static String newDomain() {
        return "h" + UUID.randomUUID() + ".test";
    }
}
