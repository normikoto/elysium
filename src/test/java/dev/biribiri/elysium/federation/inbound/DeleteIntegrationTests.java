package dev.biribiri.elysium.federation.inbound;

import dev.biribiri.elysium.federation.signature.TestBudgets;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.jobs.PermanentJobFailure;
import dev.biribiri.elysium.federation.signature.ActivityDocuments;
import dev.biribiri.elysium.federation.signature.DocumentFetchException;
import dev.biribiri.elysium.federation.signature.VerifiedSignature;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.jobs.TemporaryJobFailure;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Calls the handlers and checks directly with no worker running, as {@link CreateIntegrationTests} does. Other servers are a
 * mock, and real ones are tested by the federation lab.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"elysium.instance.base-url=https://elysium.example", "elysium.jobs.worker-enabled=false"})
class DeleteIntegrationTests {

    private static final String PUBLIC = "https://www.w3.org/ns/activitystreams#Public";

    @Autowired
    private DeleteHandler handler;
    @Autowired
    private CreateHandler creates;
    @Autowired
    private DeletionChecks checks;
    @Autowired
    private ForwardedActivities forwarded;
    @Autowired
    private Inbox inbox;
    @Autowired
    private RemoteActors remoteActors;
    @Autowired
    private ActorService actors;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private JsonMapper json;
    @MockitoBean
    private ActivityDocuments documents;

    private Actor follower;
    private Actor author;
    private Actor neighbour;
    private String host;

    @BeforeEach
    void setUp() {
        follower = actors.createLocalIfAbsent("u" + UUID.randomUUID().toString().replace("-", "").substring(0, 20), actor -> {
        }).orElseThrow();
        host = "h" + UUID.randomUUID() + ".test";
        author = remote("s");
        neighbour = remote("t");
        follow(follower, author);
        follow(follower, neighbour);
    }

    @Test
    void deletesAStatusSentAsAnIdOrATombstone() {
        var byId = stored(author);
        var byTombstone = stored(author);

        handler.handle(delete(author, "\"" + byId + "\""));
        handler.handle(delete(author, json.writeValueAsString(Map.of("id", byTombstone, "type", "Tombstone"))));

        assertThat(exists(byId)).isFalse();
        assertThat(exists(byTombstone)).isFalse();
    }

    @Test
    void deletingAFollowersOnlyStatusForgetsItsAuthorOnRepliesFromOthers() {
        var parent = stored(author);
        jdbc.sql("UPDATE status SET visibility = 'private' WHERE uri = :uri").param("uri", parent).update();
        var reply = replyTo(neighbour, parent);
        var ownReply = replyTo(author, parent);

        handler.handle(delete(author, "\"" + parent + "\""));

        assertThat(exists(parent)).isFalse();
        assertThat(inReplyTo(reply)).containsEntry("in_reply_to_id", null).containsEntry("in_reply_to_account_id", null);
        assertThat(inReplyTo(ownReply)).containsEntry("in_reply_to_account_id", author.id());
    }

    @Test
    void cannotDeleteAnotherActorsStatus() {
        var status = stored(author);

        handler.handle(delete(neighbour, "\"" + status + "\""));

        assertThat(exists(status)).isTrue();
    }

    @Test
    void ignoresAnObjectOnAnotherServer() {
        var other = remoteOn("o" + UUID.randomUUID() + ".test");
        follow(follower, other);
        var status = stored(other);

        handler.handle(delete(author, "\"" + status + "\""));

        assertThat(exists(status)).isTrue();
    }

    @Test
    void aDeleteThatRunsBeforeItsCreateKeepsTheStatusFromBeingStored() {
        var status = statusId();

        handler.handle(delete(author, "\"" + status + "\""));
        creates.handle(create(author, status));

        assertThat(exists(status)).isFalse();
    }

    @Test
    void aDeleteFromAnotherActorDoesNotStopTheCreate() {
        var status = statusId();

        handler.handle(delete(neighbour, "\"" + status + "\""));
        creates.handle(create(author, status));

        assertThat(exists(status)).isTrue();
    }

    @Test
    void aRepeatIsHarmless() {
        var status = stored(author);
        var delete = delete(author, "\"" + status + "\"");

        handler.handle(delete);
        handler.handle(delete);

        assertThat(exists(status)).isFalse();
    }

    @Test
    void anActorDeletingItselfIsGoneForGood() {
        handler.handle(delete(author, "\"" + author.uri() + "\""));

        var stored = actors.findById(author.id()).orElseThrow();
        assertThat(stored.isDeleted()).isTrue();
        assertThat(actors.isInactive(author.uri())).isTrue();
        assertThatThrownBy(() -> remoteActors.fetchOrRefresh(author.uri())).isInstanceOf(PermanentJobFailure.class);
        var signer = new VerifiedSignature(author.uri() + "#main-key", author.uri());
        var later = "{\"id\":\"%s/follows/1\",\"type\":\"Follow\",\"actor\":\"%s\",\"object\":\"%s\"}"
                .formatted(author.uri(), author.uri(), follower.uri());
        assertThat(inbox.receive(signer, later.getBytes(StandardCharsets.UTF_8), TestBudgets.UNLIMITED).outcome())
                .isEqualTo(Inbox.Outcome.FORBIDDEN);
    }

    @Test
    void anActorThatIsntStoredIsLeftAlone() {
        var uri = URI.create("https://" + host + "/users/" + UUID.randomUUID());

        handler.handle(delete(uri, "\"" + uri + "\""));

        assertThat(actors.findByUri(uri)).isEmpty();
        assertThat(markers()).isZero();
    }

    // Checking with the object's server

    @Test
    void aCheckDeletesWhatItsServerSaysIsGone() throws Exception {
        var gone = stored(author);
        var tombstone = stored(author);
        when(documents.fetch(URI.create(gone))).thenThrow(DocumentFetchException.gone("gone"));
        when(documents.fetch(URI.create(tombstone)))
                .thenReturn(json.readTree(json.writeValueAsString(Map.of("id", tombstone, "type", "Tombstone"))));

        checks.confirm(URI.create(gone), author.uri());
        checks.confirm(URI.create(tombstone), author.uri());

        assertThat(exists(gone)).isFalse();
        assertThat(exists(tombstone)).isFalse();
    }

    @Test
    void aCheckKeepsWhatItsServerStillServes() throws Exception {
        var status = stored(author);
        when(documents.fetch(URI.create(status))).thenReturn(json.readTree(json.writeValueAsString(note(status))));

        checks.confirm(URI.create(status), author.uri());

        assertThat(exists(status)).isTrue();
    }

    @Test
    void aCheckKeepsAFollowersOnlyStatusThatItsServerWontShow() throws Exception {
        var status = stored(author);
        jdbc.sql("UPDATE status SET visibility = 'private' WHERE uri = :uri").param("uri", status).update();
        when(documents.fetch(URI.create(status))).thenThrow(DocumentFetchException.gone("not found"));

        checks.confirm(URI.create(status), author.uri());

        assertThat(exists(status)).isTrue();
    }

    @Test
    void aCheckIsRetriedWhenTheServerCantBeReached() throws Exception {
        var status = stored(author);
        when(documents.fetch(URI.create(status))).thenThrow(DocumentFetchException.temporary("down", null));

        assertThatThrownBy(() -> checks.confirm(URI.create(status), author.uri())).isInstanceOf(TemporaryJobFailure.class);
        assertThat(exists(status)).isTrue();
    }

    @Test
    void aForwardedDeleteThatItsOriginDoesNotServeIsCheckedWithTheObjectsServer() throws Exception {
        var status = stored(author);
        var id = status + "#delete";
        var forwarder = URI.create("https://f" + UUID.randomUUID() + ".test/users/f");
        var signer = new VerifiedSignature(forwarder + "#main-key", forwarder);

        var result = inbox.receive(signer, bytes(delete(author, "\"" + status + "\"", id)), TestBudgets.UNLIMITED);

        assertThat(result.outcome()).isEqualTo(Inbox.Outcome.FORWARDED);
        var job = jdbc.sql("SELECT convert_from(task_data, 'UTF8') FROM scheduled_tasks WHERE task_name = 'forwarded-activity' "
                        + "AND convert_from(task_data, 'UTF8') LIKE :id")
                .param("id", "%" + status + "#delete%")
                .query(String.class)
                .single();
        assertThat(json.readTree(job).get("deletedObject").asString()).isEqualTo(status);

        when(documents.fetch(URI.create(id))).thenThrow(DocumentFetchException.gone("gone"));
        when(documents.fetch(URI.create(status))).thenThrow(DocumentFetchException.gone("gone"));
        forwarded.fetch(new ForwardedJob(id, Instant.now(), status, null, null, author.uri().toString(), null, null));

        assertThat(exists(status)).isTrue();
        assertThat(checkJobs(URI.create(status))).isOne();
        checks.confirm(URI.create(status), author.uri());
        assertThat(exists(status)).isFalse();
    }

    // Deletes whose key is gone

    @Test
    void anActorsOwnDeleteWithAGoneKeyIsCheckedAndThenDeletesIt() throws Exception {
        var result = inbox.receiveUnverifiedDelete(author.uri(), bytes(delete(author, "\"" + author.uri() + "\"")));

        assertThat(result).map(Inbox.Result::outcome).contains(Inbox.Outcome.ACCEPTED);
        assertThat(checkJobs(author.uri())).isOne();
        assertThat(actors.findById(author.id()).orElseThrow().isDeleted()).as("deleted before the check").isFalse();

        when(documents.fetch(author.uri())).thenThrow(DocumentFetchException.gone("gone"));
        checks.confirm(author.uri(), author.uri());

        assertThat(actors.findById(author.id()).orElseThrow().isDeleted()).as("deleted after the check").isTrue();
    }

    @Test
    void aSuspendedActorsOwnDeleteIsCheckedAndThenDeletesIt() throws Exception {
        var status = stored(author);
        actors.suspend(author.id());
        when(documents.fetch(author.uri())).thenThrow(DocumentFetchException.gone("gone"));

        var result = inbox.receiveUnverifiedDelete(author.uri(), bytes(delete(author, "\"" + author.uri() + "\"")));
        checks.confirm(author.uri(), author.uri());

        assertThat(result).map(Inbox.Result::outcome).contains(Inbox.Outcome.ACCEPTED);
        assertThat(checkJobs(author.uri())).isOne();
        assertThat(actors.findById(author.id()).orElseThrow().isDeleted()).isTrue();
        // The account cleanup job removes it, and it isn't running here.
        assertThat(exists(status)).isTrue();
    }

    @Test
    void aDeletedActorsDeleteIsntCheckedAgain() {
        actors.markRemoteDeleted(author.id());

        assertThat(inbox.receiveUnverifiedDelete(author.uri(), bytes(delete(author, "\"" + author.uri() + "\"")))).isEmpty();
        assertThat(checkJobs(author.uri())).isZero();
    }

    @Test
    void aGoneKeyIsRefusedForAnythingElse() {
        var status = stored(author);
        var unknown = URI.create("https://" + host + "/users/" + UUID.randomUUID());

        assertThat(inbox.receiveUnverifiedDelete(author.uri(), bytes(delete(author, "\"" + status + "\"")))).isEmpty();
        assertThat(inbox.receiveUnverifiedDelete(neighbour.uri(), bytes(delete(author, "\"" + author.uri() + "\"")))).isEmpty();
        assertThat(inbox.receiveUnverifiedDelete(unknown, bytes(delete(unknown, "\"" + unknown + "\"")))).isEmpty();
        assertThat(inbox.receiveUnverifiedDelete(author.uri(), bytes(create(author, status)))).isEmpty();
        assertThat(checkJobs(author.uri())).isZero();
        assertThat(checkJobs(unknown)).isZero();
    }

    private Actor remote(String name) {
        return remoteOn(host, name);
    }

    private Actor remoteOn(String domain) {
        return remoteOn(domain, "s");
    }

    private Actor remoteOn(String domain, String name) {
        var uri = URI.create("https://" + domain + "/users/" + name);
        return actors.upsertRemote(new RemoteActorProfile(
                uri, name, domain, URI.create(uri + "/inbox"), null, null, null, URI.create(uri + "/followers")));
    }

    private String statusId() {
        return "https://" + host + "/notes/" + UUID.randomUUID();
    }

    /**
     * @return the URI of a new status by this actor, stored through its {@code Create}
     */
    private String stored(Actor actor) {
        var id = "https://" + actor.uri().getHost() + "/notes/" + UUID.randomUUID();
        creates.handle(create(actor, id));
        assertThat(exists(id)).isTrue();
        return id;
    }

    /**
     * @return the URI of a new status by this actor, made a reply to the parent with this URI after it's stored
     */
    private String replyTo(Actor actor, String parent) {
        var reply = stored(actor);
        jdbc.sql("""
                        UPDATE status r SET reply = true, in_reply_to_id = p.id, in_reply_to_account_id = p.actor_id
                        FROM status p WHERE r.uri = :reply AND p.uri = :parent
                        """)
                .param("reply", reply).param("parent", parent).update();
        return reply;
    }

    private Map<String, @Nullable Object> inReplyTo(String uri) {
        return jdbc.sql("SELECT in_reply_to_id, in_reply_to_account_id FROM status WHERE uri = :uri").param("uri", uri)
                .query().singleRow();
    }

    private Map<String, Object> note(String id) {
        return Map.of("id", id, "type", "Note", "attributedTo", author.uri().toString(), "to", List.of(PUBLIC), "content", "Hi");
    }

    private InboundActivity create(Actor actor, String noteId) {
        var note = Map.of(
                "id", noteId,
                "type", "Note",
                "attributedTo", actor.uri().toString(),
                "to", List.of(PUBLIC),
                "cc", List.of(actor.uri() + "/followers"),
                "content", "<p>Hi</p>");
        var id = noteId + "/activity";
        var body = "{\"id\":\"%s\",\"type\":\"Create\",\"actor\":\"%s\",\"object\":%s}"
                .formatted(id, actor.uri(), json.writeValueAsString(note));
        return new InboundActivity(id, actor.uri().toString(), "Create", body);
    }

    private InboundActivity delete(Actor actor, String object) {
        return delete(actor.uri(), object);
    }

    private InboundActivity delete(URI actor, String object) {
        return delete(actor, object, actor + "#deletes/" + UUID.randomUUID());
    }

    private InboundActivity delete(Actor actor, String object, String id) {
        return delete(actor.uri(), object, id);
    }

    private InboundActivity delete(URI actor, String object, String id) {
        var body = "{\"id\":\"%s\",\"type\":\"Delete\",\"actor\":\"%s\",\"object\":%s}".formatted(id, actor, object);
        return new InboundActivity(id, actor.toString(), "Delete", body);
    }

    private static byte[] bytes(InboundActivity activity) {
        return activity.body().getBytes(StandardCharsets.UTF_8);
    }

    private boolean exists(String uri) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM status WHERE uri = :uri)").param("uri", uri).query(Boolean.class).single();
    }

    private long markers() {
        return jdbc.sql("SELECT count(*) FROM deleted_remote_status WHERE actor_uri LIKE :host")
                .param("host", "https://" + host + "/%")
                .query(Long.class)
                .single();
    }

    private long checkJobs(URI actor) {
        return jdbc.sql("""
                        SELECT count(*) FROM scheduled_tasks
                        WHERE task_name = 'deletion-check' AND convert_from(task_data, 'UTF8') LIKE :actor
                        """)
                .param("actor", "%" + actor + "%")
                .query(Long.class)
                .single();
    }

    private void follow(Actor from, Actor to) {
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri)
                        VALUES (:id, :follower, :followed, 'accepted', :activity)
                        """)
                .param("id", UUID.randomUUID())
                .param("follower", from.id())
                .param("followed", to.id())
                .param("activity", from.uri() + "#follows/" + UUID.randomUUID())
                .update();
    }
}
