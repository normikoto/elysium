package dev.biribiri.elysium.federation.inbound;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.federation.signature.ActivityDocuments;
import dev.biribiri.elysium.federation.signature.DocumentFetchException;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.content.CustomEmoji;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.RemoteStatuses;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusTranslation;
import dev.biribiri.elysium.jobs.PermanentJobFailure;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.jobs.TemporaryJobFailure;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Calls the handlers directly with no worker running, as {@link CreateIntegrationTests} does. It has the same configuration,
 * so that the two share a context, which keeps the test run within its memory, and each test uses a host of its own.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"elysium.instance.base-url=https://elysium.example", "elysium.jobs.worker-enabled=false"})
class UpdateIntegrationTests {

    private static final String PUBLIC = "https://www.w3.org/ns/activitystreams#Public";

    @Autowired
    private UpdateHandler handler;
    @Autowired
    private CreateHandler creates;
    @Autowired
    private ActorService actors;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private StatusService statuses;
    @Autowired
    private JsonMapper json;
    @Autowired
    private DomainBlocks blocks;
    @Autowired
    private RemoteStatuses remoteStatuses;
    @Autowired
    private MediaAttachments attachments;
    @Autowired
    private ProfileService profiles;
    @Autowired
    private CustomEmojis emojis;
    @Autowired
    private ActorRefetch refetch;
    @Autowired
    private SchedulerClient scheduler;
    @MockitoBean
    private ActivityDocuments documents;

    private Actor local;
    private Actor author;
    private Actor neighbour;
    private String host;
    private String followers;

    @BeforeEach
    void setUp() {
        local = actors.createLocalIfAbsent("u" + UUID.randomUUID().toString().replace("-", "").substring(0, 20), actor -> {
        }).orElseThrow();
        host = "h" + UUID.randomUUID() + ".test";
        author = remote("s");
        neighbour = remote("t");
        followers = author.uri() + "/followers";
        follow(local, author);
        follow(local, neighbour);
    }

    // Statuses

    @Test
    void replacesWhatAnEditCanChange() {
        var noteId = stored();
        var edited = new HashMap<>(note(noteId, "2026-02-01T00:00:00Z"));
        edited.put("content", "<p>Edited <script>alert(1)</script><b>text</b></p>");
        edited.put("summary", "<p>Spoiler</p>");
        edited.put("contentMap", Map.of("fr", "<p>Modifié</p>"));
        // None of these can change in an edit.
        edited.put("to", List.of(followers));
        edited.put("cc", List.of());
        edited.put("inReplyTo", "https://" + host + "/notes/parent");
        edited.put("published", "2026-01-15T00:00:00Z");
        edited.put("url", "https://" + host + "/@s/other");

        handler.handle(update(edited));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("content")).isEqualTo("<p>Edited <b>text</b></p>");
        assertThat(row.get("text")).isEqualTo("Edited text");
        assertThat(row.get("spoiler_text")).isEqualTo("Spoiler");
        assertThat(row.get("sensitive")).isEqualTo(true);
        assertThat(row.get("language")).isEqualTo("fr");
        assertThat(requireNonNull((Timestamp) row.get("edited_at")).toInstant()).hasToString("2026-02-01T00:00:00Z");
        assertThat(row.get("visibility")).isEqualTo("public");
        assertThat(row.get("reply")).isEqualTo(false);
        assertThat(row.get("in_reply_to_uri")).isNull();
        assertThat(requireNonNull((Timestamp) row.get("published_at")).toInstant()).hasToString("2026-01-01T00:00:00Z");
        assertThat(row.get("url")).isNull();
    }

    @Test
    void replacesTheOtherLanguages() {
        var noteId = noteId();
        var note = note(noteId, null);
        note.put("contentMap", Map.of("en", "<p>Hi</p>", "fr", "<p>Salut</p>"));
        creates.handle(create(note));
        var statusId = (UUID) requireNonNull(status(noteId).orElseThrow().get("id"));
        var edited = note(noteId, "2026-02-01T00:00:00Z");
        edited.put("contentMap", Map.of("en", "<p>Hi</p>", "de", "<p>Hallo</p>"));

        handler.handle(update(edited));

        assertThat(statuses.findTranslations(statusId)).extracting(StatusTranslation::language).containsExactly("de");
        // Only the translations changed, which isn't a version of its own.
        assertThat(status(noteId).orElseThrow().get("edited_at")).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM status_edit WHERE status_id = :id").param("id", statusId)
                .query(Long.class).single()).isZero();
    }

    @Test
    void keepsNewerOtherLanguagesWhenAnOlderUpdateArrivesLate() {
        var noteId = noteId();
        var note = note(noteId, null);
        note.put("contentMap", Map.of("en", "<p>Hi</p>", "fr", "<p>Salut</p>"));
        creates.handle(create(note));
        var statusId = (UUID) requireNonNull(status(noteId).orElseThrow().get("id"));
        var older = note(noteId, "2026-02-01T00:00:00Z");
        older.put("contentMap", Map.of("en", "<p>Hi</p>", "es", "<p>Hola</p>"));
        var newer = note(noteId, "2026-02-02T00:00:00Z");
        newer.put("contentMap", Map.of("en", "<p>Hi</p>", "de", "<p>Hallo</p>"));

        handler.handle(update(newer));
        handler.handle(update(older));

        assertThat(statuses.findTranslations(statusId)).extracting(StatusTranslation::language).containsExactly("de");
    }

    @Test
    void keepsOtherLanguagesFromALaterUpdateWhenAnEditBeforeItArrivesLate() {
        var noteId = noteId();
        var note = note(noteId, null);
        note.put("contentMap", Map.of("en", "<p>Hi</p>"));
        creates.handle(create(note));
        var statusId = (UUID) requireNonNull(status(noteId).orElseThrow().get("id"));
        var edit = note(noteId, "2026-02-01T00:00:00Z");
        edit.put("contentMap", Map.of("en", "<p>Hello</p>", "es", "<p>Hola</p>"));
        edit.put("content", "<p>Hello</p>");
        var later = note(noteId, "2026-02-02T00:00:00Z");
        later.put("contentMap", Map.of("en", "<p>Hi</p>", "de", "<p>Hallo</p>"));

        handler.handle(update(later));
        handler.handle(update(edit));

        // The edit is newer than the version stored, so it's kept, but its translations are older than the ones stored.
        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Hello</p>");
        assertThat(statuses.findTranslations(statusId)).extracting(StatusTranslation::language).containsExactly("de");
    }

    @Test
    void replacesTheHashtags() {
        var noteId = noteId();
        var tagged = note(noteId, null);
        tagged.put("tag", List.of(Map.of("type", "Hashtag", "name", "#old"), Map.of("type", "Hashtag", "name", "#kept")));
        creates.handle(create(tagged));
        var edited = edit(noteId, "2026-02-01T00:00:00Z", "<p>Edited</p>");
        edited.put("tag", List.of(Map.of("type", "Hashtag", "name", "#Kept"), Map.of("type", "Hashtag", "name", "#new")));

        handler.handle(update(edited));
        assertThat(tags(noteId)).containsExactlyInAnyOrder("kept", "new");

        // An edit that isn't applied leaves them as they are.
        var older = edit(noteId, "2026-01-15T00:00:00Z", "<p>Older</p>");
        handler.handle(update(older));
        assertThat(tags(noteId)).containsExactlyInAnyOrder("kept", "new");
    }

    @Test
    void anEditReplacesTheAttachmentsAndKeepsThoseItStillHas() {
        var noteId = noteId();
        var note = note(noteId, null);
        note.put("attachment", List.of(image("kept.png", "Old"), image("gone.png", null)));
        creates.handle(create(note));
        var statusId = (UUID) status(noteId).orElseThrow().get("id");
        var kept = requireNonNull(attachments.findByStatuses(List.of(statusId)).get(statusId)).getFirst();

        var edited = edit(noteId, "2026-02-01T00:00:00Z", "<p>Edited</p>");
        edited.put("attachment", List.of(image("new.png", null), image("kept.png", "New")));
        handler.handle(update(edited));

        var now = requireNonNull(attachments.findByStatuses(List.of(statusId)).get(statusId));
        assertThat(now).extracting(attachment -> requireNonNull(attachment.remoteUrl()).getPath())
                .containsExactly("/new.png", "/kept.png");
        assertThat(now.get(1).id()).isEqualTo(kept.id());
        assertThat(now.get(1).description()).isEqualTo("New");

        // An edit without attachments removes them.
        handler.handle(update(edit(noteId, "2026-03-01T00:00:00Z", "<p>Again</p>")));
        assertThat(attachments.findByStatuses(List.of(statusId))).isEmpty();
    }

    @Test
    void deletingANoteRemovesItsAttachments() {
        var noteId = noteId();
        var note = note(noteId, null);
        note.put("attachment", List.of(image("a.png", null)));
        creates.handle(create(note));
        var authorId = author.id();

        remoteStatuses.deleteRemote(URI.create(noteId), author.uri());

        assertThat(jdbc.sql("SELECT count(*) FROM media_attachment WHERE account_id = :id").param("id", authorId)
                .query(Long.class).single()).isZero();
    }

    private Map<String, Object> image(String name, @Nullable String description) {
        var image = new HashMap<String, Object>(Map.of(
                "type", "Document", "mediaType", "image/png", "url", "https://" + host + "/" + name));
        if (description != null) {
            image.put("name", description);
        }
        return image;
    }

    @Test
    void ignoresAnOlderOrRepeatedEdit() {
        var noteId = stored();
        handler.handle(update(edit(noteId, "2026-03-01T00:00:00Z", "<p>Newest</p>")));

        handler.handle(update(edit(noteId, "2026-02-01T00:00:00Z", "<p>Older</p>")));
        handler.handle(update(edit(noteId, "2026-03-01T00:00:00Z", "<p>Same time</p>")));

        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Newest</p>");
    }

    /**
     * Published is 2026-01-01, so these are an edit with no time, one at the same time, and one before.
     */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"2026-01-01T00:00:00Z", "2025-12-31T00:00:00Z"})
    void ignoresAnEditThatIsntAfterPublished(String updated) {
        var noteId = stored();

        handler.handle(update(edit(noteId, updated, "<p>Not an edit</p>")));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("content")).isEqualTo("<p>Hi</p>");
        assertThat(row.get("edited_at")).isNull();
    }

    @Test
    void anUpdatedInTheFutureIsIgnored() {
        var noteId = stored();
        var future = Instant.now().plus(Duration.ofDays(1)).toString();

        handler.handle(update(edit(noteId, future, "<p>Future</p>")));
        handler.handle(update(edit(noteId, Instant.now().toString(), "<p>Now</p>")));

        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Now</p>");
    }

    @Test
    void aCreateWhoseUpdatedIsItsPublishedOrInTheFutureIsntStoredAsEdited() {
        for (var updated : List.of("2026-01-01T00:00:00Z", Instant.now().plus(Duration.ofDays(1)).toString())) {
            var noteId = noteId();

            creates.handle(create(note(noteId, updated)));

            assertThat(status(noteId).orElseThrow().get("edited_at")).isNull();
        }
    }

    @Test
    void anEditOlderThanTheStoredVersionIsIgnored() {
        var noteId = noteId();
        creates.handle(create(edit(noteId, "2026-03-01T00:00:00Z", "<p>Already edited</p>")));

        handler.handle(update(edit(noteId, "2026-02-01T00:00:00Z", "<p>Older</p>")));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("content")).isEqualTo("<p>Already edited</p>");
        assertThat(requireNonNull((Timestamp) row.get("edited_at")).toInstant()).hasToString("2026-03-01T00:00:00Z");
    }

    // Updates that run before their Create

    @Test
    void storesARecentNoteThatIsntStoredYet() {
        var noteId = noteId();
        var published = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        var updated = published.plus(Duration.ofMinutes(5));
        var original = new HashMap<>(note(noteId, null));
        original.put("published", published.toString());
        var edited = new HashMap<>(original);
        edited.put("updated", updated.toString());
        edited.put("content", "<p>Edited</p>");

        handler.handle(update(edited));
        creates.handle(create(original));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("content")).isEqualTo("<p>Edited</p>");
        assertThat(row.get("visibility")).isEqualTo("public");
        assertThat(requireNonNull((Timestamp) row.get("edited_at")).toInstant()).isEqualTo(updated);
        assertThat(requireNonNull((Timestamp) row.get("published_at")).toInstant()).isEqualTo(published);
    }

    @Test
    void aLateUpdateOfAReplyWhoseParentIsntStoredHasItsParentsFetchedEvenOnARetry() {
        var noteId = noteId();
        var edited = new HashMap<>(note(noteId, null));
        var published = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        edited.put("published", published.toString());
        edited.put("updated", published.plus(Duration.ofMinutes(5)).toString());
        edited.put("inReplyTo", noteId());

        handler.handle(update(edited));
        var statusId = (UUID) status(noteId).orElseThrow().get("id");
        // As if the try that stored it had failed before queuing the fetch, so that its retry has to.
        jdbc.sql("DELETE FROM thread_refresh WHERE status_id = :id").param("id", statusId).update();
        scheduler.getScheduledExecutionsForTask(ThreadFetches.TASK_NAME, ThreadFetchJob.class).stream()
                .filter(execution -> execution.getData().statusId().equals(statusId))
                .forEach(execution -> scheduler.cancel(execution.getTaskInstance()));

        handler.handle(update(edited));

        assertThat(scheduler.getScheduledExecutionsForTask(ThreadFetches.TASK_NAME, ThreadFetchJob.class).stream()
                .map(execution -> execution.getData())
                .filter(job -> job.statusId().equals(statusId))
                .map(ThreadFetchJob::step)
                .toList()).containsExactly(ThreadFetchJob.Step.PARENTS);
    }

    @Test
    void storesAnOldNoteThatIsntStoredInItsPlaceByDate() {
        var arrived = stored();
        var noteId = noteId();
        var published = Instant.now().minus(Duration.ofDays(4)).truncatedTo(ChronoUnit.SECONDS);
        var updated = published.plus(Duration.ofDays(1));
        var old = new HashMap<>(edit(noteId, updated.toString(), "<p>Edited</p>"));
        old.put("published", published.toString());

        handler.handle(update(old));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("content")).isEqualTo("<p>Edited</p>");
        assertThat(requireNonNull((Timestamp) row.get("edited_at")).toInstant()).isEqualTo(updated);
        assertThat(requireNonNull((Timestamp) row.get("published_at")).toInstant()).isEqualTo(published);
        // Older than what was already here, so clients polling for new statuses aren't given it.
        assertThat(requireNonNull((UUID) row.get("id")).compareTo((UUID) status(arrived).orElseThrow().get("id")))
                .isNegative();
    }

    @Test
    void anOldFollowersOnlyNoteIsStoredWithoutNotifying() throws Exception {
        var recent = mentioning(recent(noteId()), List.of(followers));
        var old = mentioning(old(noteId()), List.of(followers));

        handler.handle(update(recent));
        handler.handle(update(old));

        await().atMost(Duration.ofSeconds(10)).until(() -> notifications((String) requireNonNull(recent.get("id"))) == 1);
        assertThat(status((String) requireNonNull(old.get("id"))).orElseThrow().get("visibility")).isEqualTo("private");
        // Listeners would have run by now, if anything had been published.
        Thread.sleep(500);
        assertThat(notifications((String) requireNonNull(old.get("id")))).isZero();
    }

    @Test
    void anOldDirectNoteIsntStored() {
        var recent = mentioning(recent(noteId()), List.of());
        var old = mentioning(old(noteId()), List.of());

        handler.handle(update(recent));
        handler.handle(update(old));

        assertThat(status((String) requireNonNull(recent.get("id"))).orElseThrow().get("visibility")).isEqualTo("direct");
        assertThat(status((String) requireNonNull(old.get("id")))).isEmpty();
    }

    @Test
    void aCreateAfterAnOldUpdateIsIgnored() {
        var noteId = noteId();
        var original = new HashMap<>(note(noteId, null));
        original.put("published", Instant.now().minus(Duration.ofDays(4)).toString());
        var edited = new HashMap<>(original);
        edited.put("updated", Instant.now().toString());
        edited.put("content", "<p>Edited</p>");

        handler.handle(update(edited));
        creates.handle(create(original));

        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Edited</p>");
    }

    @Test
    void ignoresANoteThatIsntStoredAndDoesNotSayWhenItWasPublished() {
        var noteId = noteId();
        var undated = new HashMap<>(edit(noteId, Instant.now().toString(), "<p>Edited</p>"));
        undated.remove("published");

        handler.handle(update(undated));

        assertThat(status(noteId)).isEmpty();
    }

    @Test
    void aLateUpdateHasTheSameChecksAsACreate() {
        var stranger = remote("stranger");
        var notForAnyone = "https://" + host + "/notes/" + UUID.randomUUID();
        var note = new HashMap<>(recent(notForAnyone));
        note.put("attributedTo", stranger.uri().toString());
        note.put("cc", List.of(stranger.uri() + "/followers"));
        var oldNotForAnyone = "https://" + host + "/notes/" + UUID.randomUUID();
        var oldNote = new HashMap<>(old(oldNotForAnyone));
        oldNote.put("attributedTo", stranger.uri().toString());
        oldNote.put("cc", List.of(stranger.uri() + "/followers"));
        var direct = noteId();
        var directNote = new HashMap<>(recent(direct));
        directNote.put("to", List.of());
        directNote.put("cc", List.of());

        handler.handle(updateOf(notForAnyone + "#updates/1", stranger.uri(), json.writeValueAsString(note)));
        handler.handle(updateOf(oldNotForAnyone + "#updates/1", stranger.uri(), json.writeValueAsString(oldNote)));
        handler.handle(update(directNote));

        assertThat(status(notForAnyone)).isEmpty();
        assertThat(status(oldNotForAnyone)).isEmpty();
        assertThat(status(direct)).isEmpty();
    }

    @Test
    void aDeletedNoteIsntStoredByALateUpdate() {
        var noteId = noteId();
        remoteStatuses.deleteRemote(URI.create(noteId), author.uri());

        handler.handle(update(recent(noteId)));

        assertThat(status(noteId)).isEmpty();
    }

    @Test
    void cannotEditAnotherActorsStatus() {
        var noteId = stored();
        var edited = new HashMap<>(edit(noteId, "2026-02-01T00:00:00Z", "<p>Not yours</p>"));
        edited.put("attributedTo", neighbour.uri().toString());

        handler.handle(updateOf(noteId + "#updates/1", neighbour.uri(), json.writeValueAsString(edited)));

        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Hi</p>");
    }

    @Test
    void fetchesANoteSentAsAnId() throws Exception {
        var noteId = stored();
        when(documents.fetch(eq(URI.create(noteId)))).thenReturn(json.readTree(json.writeValueAsString(
                edit(noteId, "2026-02-01T00:00:00Z", "<p>Fetched</p>"))));

        handler.handle(updateOf(noteId + "#updates/1", author.uri(), "\"" + noteId + "\""));

        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Fetched</p>");
    }

    @Test
    void ignoresEditsFromABlockedServer() {
        var noteId = stored();
        blocks.create(host, null);

        handler.handle(update(edit(noteId, "2026-02-01T00:00:00Z", "<p>Blocked</p>")));

        // The block can also have removed the status by now.
        assertThat(status(noteId).map(row -> row.get("content"))).isNotEqualTo(Optional.of("<p>Blocked</p>"));
    }

    @Test
    void anEditOfASuspendedActorsStatusIsntApplied() {
        var noteId = stored();
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", author.id()).update();

        handler.handle(update(edit(noteId, "2026-02-01T00:00:00Z", "<p>Suspended</p>")));

        assertThat(status(noteId).orElseThrow().get("content")).isEqualTo("<p>Hi</p>");
    }

    // Actors

    @Test
    void anActorsUpdateFetchesItsDocumentAgain() throws Exception {
        var embedded = actorDocument(author.uri(), "/embedded-inbox", "embedded-key");
        when(documents.fetch(eq(author.uri())))
                .thenReturn(json.readTree(json.writeValueAsString(actorDocument(author.uri(), "/new-inbox", "new-key"))));

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), json.writeValueAsString(embedded)));

        var refreshed = actors.findByUri(author.uri()).orElseThrow();
        assertThat(refreshed.inboxUri()).hasToString(author.uri() + "/new-inbox");
        assertThat(refreshed.publicKeyPem()).isEqualTo("new-key");
    }

    @Test
    void anActorsUpdateReplacesItsProfile() throws Exception {
        var document = new HashMap<>(actorDocument(author.uri(), "/inbox", "key"));
        document.put("type", "Service");
        document.put("name", "Sam :wave:");
        document.put("summary", "<p>Hello <script>x</script>there</p>");
        document.put("attachment", List.of(
                Map.of("type", "PropertyValue", "name", "Site", "value", "<a href=\"https://sam.test\">sam.test</a>")));
        document.put("tag", List.of(Map.of("type", "Emoji", "name", ":wave:",
                "icon", Map.of("type", "Image", "url", "https://" + host + "/emoji/wave.png"))));
        document.put("manuallyApprovesFollowers", true);
        document.put("isCat", true);
        when(documents.fetch(eq(author.uri()))).thenReturn(json.readTree(json.writeValueAsString(document)));

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\""));

        var profile = profiles.find(author.id());
        assertThat(profile.displayName()).isEqualTo("Sam :wave:");
        assertThat(profile.noteHtml(URI.create("https://elysium.example/"))).isEqualTo("<p>Hello there</p>");
        assertThat(profile.manuallyApprovesFollowers()).isTrue();
        assertThat(profile.bot()).isTrue();
        assertThat(profile.cat()).isTrue();
        assertThat(profile.fields()).singleElement().satisfies(field -> {
            assertThat(field.name()).isEqualTo("Site");
            assertThat(field.valueHtml()).contains("https://sam.test");
        });
        assertThat(emojis.findForRemoteProfiles(List.of(author.id())).get(author.id()))
                .extracting(CustomEmoji::shortcode).containsExactly("wave");
        // A profile keeps its emoji from being removed as unused.
        makeEmojiOld();
        emojis.removeUnused();
        assertThat(emojis.findRemote("wave", host)).isPresent();

        // The next version replaces all of it, and the emoji it no longer lists aren't kept for it.
        when(documents.fetch(eq(author.uri())))
                .thenReturn(json.readTree(json.writeValueAsString(actorDocument(author.uri(), "/inbox", "key"))));
        handler.handle(updateOf(author.uri() + "#updates/2", author.uri(), "\"" + author.uri() + "\""));

        var replaced = profiles.find(author.id());
        assertThat(replaced.displayName()).isEmpty();
        assertThat(replaced.noteHtml(URI.create("https://elysium.example/"))).isEmpty();
        assertThat(replaced.fields()).isEmpty();
        assertThat(replaced.manuallyApprovesFollowers()).isFalse();
        assertThat(replaced.bot()).isFalse();
        assertThat(replaced.cat()).isFalse();
        assertThat(emojis.findForRemoteProfiles(List.of(author.id()))).isEmpty();
        makeEmojiOld();
        emojis.removeUnused();
        assertThat(emojis.findRemote("wave", host)).isEmpty();
    }

    private void makeEmojiOld() {
        jdbc.sql("UPDATE custom_emoji SET seen_at = now() - interval '30 days' WHERE domain = :domain")
                .param("domain", host)
                .update();
    }

    @Test
    void anActorsDocumentIsFetchedAgainLaterInCaseItsServerServedAnOldCopy() throws Exception {
        var stale = new HashMap<>(actorDocument(author.uri(), "/inbox", "key"));
        stale.put("name", "Old");
        var current = new HashMap<>(stale);
        current.put("name", "New");
        when(documents.fetch(eq(author.uri())))
                .thenReturn(json.readTree(json.writeValueAsString(stale)))
                .thenReturn(json.readTree(json.writeValueAsString(current)));
        var before = Instant.now();

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\""));

        assertThat(profiles.find(author.id()).displayName()).isEqualTo("Old");
        var job = jdbc.sql("""
                        SELECT execution_time FROM scheduled_tasks
                        WHERE task_name = 'actor-refetch' AND convert_from(task_data, 'UTF8') LIKE :uri
                        """)
                .param("uri", "%" + author.uri() + "%")
                .query(Timestamp.class)
                .single();
        assertThat(job.toInstant()).isAfterOrEqualTo(before.plus(ActorRefetch.DELAY));

        refetch.run(new ActorRefetchJob(author.uri().toString(), Instant.now()));

        assertThat(profiles.find(author.id()).displayName()).isEqualTo("New");
    }

    @Test
    void anActorCannotUpdateAnotherActor() throws Exception {
        var other = actorDocument(neighbour.uri(), "/new-inbox", "new-key");

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), json.writeValueAsString(other)));

        verify(documents, never()).fetch(any());
        assertThat(actors.findByUri(neighbour.uri()).orElseThrow().inboxUri()).hasToString(neighbour.uri() + "/inbox");
    }

    @Test
    void anActorThatIsntStoredIsLeftAlone() throws Exception {
        var stranger = URI.create("https://" + host + "/users/stranger");

        handler.handle(updateOf(stranger + "#updates/1", stranger,
                json.writeValueAsString(actorDocument(stranger, "/inbox", "key"))));

        verify(documents, never()).fetch(any());
        assertThat(actors.findByUri(stranger)).isEmpty();
    }

    @Test
    void anActorSuspendedWhileItsBeingFetchedIsLeftAlone() throws Exception {
        var document = new HashMap<>(actorDocument(author.uri(), "/new-inbox", "new-key"));
        document.put("name", "Changed");
        when(documents.fetch(eq(author.uri()))).thenAnswer(invocation -> {
            jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", author.id()).update();
            return json.readTree(json.writeValueAsString(document));
        });

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\""));

        var kept = actors.findByUri(author.uri()).orElseThrow();
        assertThat(kept.inboxUri()).hasToString(author.uri() + "/inbox");
        assertThat(kept.publicKeyPem()).isNull();
        assertThat(profiles.find(author.id()).displayName()).isEmpty();
    }

    @Test
    void anActorDeletedWhileItsBeingFetchedIsLeftAlone() throws Exception {
        when(documents.fetch(eq(author.uri()))).thenAnswer(invocation -> {
            actors.markRemoteDeleted(author.id());
            return json.readTree(json.writeValueAsString(actorDocument(author.uri(), "/new-inbox", "new-key")));
        });

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\""));

        var kept = actors.findByUri(author.uri()).orElseThrow();
        assertThat(kept.isDeleted()).isTrue();
        assertThat(kept.publicKeyPem()).isNull();
        assertThat(kept.inboxUri()).hasToString(author.uri() + "/inbox");
    }

    @Test
    void anActorWhoseServerRefusesKeepsItsOlderCopy() throws Exception {
        when(documents.fetch(eq(author.uri()))).thenThrow(DocumentFetchException.gone("gone"));

        handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\""));

        var kept = actors.findByUri(author.uri()).orElseThrow();
        assertThat(kept.isActive()).isTrue();
        assertThat(kept.inboxUri()).hasToString(author.uri() + "/inbox");
    }

    @Test
    void anActorsUpdateIsRetriedWhenItsServerCantBeReached() throws Exception {
        when(documents.fetch(eq(author.uri()))).thenThrow(DocumentFetchException.temporary("down", null));

        assertThatThrownBy(() -> handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\"")))
                .isInstanceOf(TemporaryJobFailure.class);
    }

    @Test
    void anActorWhoseNewDocumentCantBeUsedKeepsItsOlderCopy() throws Exception {
        var unusable = new HashMap<>(actorDocument(author.uri(), "/new-inbox", "new-key"));
        unusable.put("inbox", "https://elsewhere.test/inbox");
        when(documents.fetch(eq(author.uri()))).thenReturn(json.readTree(json.writeValueAsString(unusable)));

        assertThatThrownBy(() -> handler.handle(updateOf(author.uri() + "#updates/1", author.uri(), "\"" + author.uri() + "\"")))
                .isInstanceOf(PermanentJobFailure.class);
        assertThat(actors.findByUri(author.uri()).orElseThrow().inboxUri()).hasToString(author.uri() + "/inbox");
    }

    // Helpers

    /**
     * @return the URI of a public status of the author's, published at the start of 2026
     */
    private String stored() {
        var noteId = noteId();
        creates.handle(create(note(noteId, null)));
        assertThat(status(noteId)).isPresent();
        return noteId;
    }

    private String noteId() {
        return "https://" + host + "/notes/" + UUID.randomUUID();
    }

    private Map<String, Object> note(String id, @Nullable String updated) {
        var note = new HashMap<String, Object>(Map.of(
                "id", id,
                "type", "Note",
                "attributedTo", author.uri().toString(),
                "to", List.of(PUBLIC),
                "cc", List.of(followers),
                "content", "<p>Hi</p>",
                "published", "2026-01-01T00:00:00Z"));
        if (updated != null) {
            note.put("updated", updated);
        }
        return note;
    }

    /**
     * An edited note that was published an hour ago.
     */
    private Map<String, Object> recent(String id) {
        var now = Instant.now();
        var note = edit(id, now.toString(), "<p>Edited</p>");
        note.put("published", now.minus(Duration.ofHours(1)).toString());
        return note;
    }

    /**
     * An edited note that was published 4 days ago, too long ago for its {@code Create} to still be coming.
     */
    private Map<String, Object> old(String id) {
        var now = Instant.now();
        var note = edit(id, now.toString(), "<p>Edited</p>");
        note.put("published", now.minus(Duration.ofDays(4)).toString());
        return note;
    }

    /**
     * The note, addressed to and mentioning the local follower, and to {@code to}.
     */
    private Map<String, Object> mentioning(Map<String, Object> note, List<String> to) {
        note.put("to", to);
        note.put("cc", List.of(local.uri().toString()));
        note.put("tag", List.of(Map.of("type", "Mention", "href", local.uri().toString())));
        return note;
    }

    private long notifications(String uri) {
        return jdbc.sql("SELECT count(*) FROM notification n JOIN status s ON s.id = n.status_id WHERE s.uri = :uri")
                .param("uri", uri)
                .query(Long.class)
                .single();
    }

    private Map<String, Object> edit(String id, String updated, String content) {
        var note = note(id, updated);
        note.put("content", content);
        return note;
    }

    private Map<String, Object> actorDocument(URI uri, String inbox, String key) {
        return Map.of(
                "id", uri.toString(),
                "type", "Person",
                "preferredUsername", uri.getPath().substring(uri.getPath().lastIndexOf('/') + 1),
                "inbox", uri + inbox,
                "followers", uri + "/followers",
                "publicKey", Map.of("id", uri + "#main-key", "owner", uri.toString(), "publicKeyPem", key));
    }

    private InboundActivity create(Map<String, Object> note) {
        var id = note.get("id") + "/activity";
        var body = "{\"id\":\"%s\",\"type\":\"Create\",\"actor\":\"%s\",\"object\":%s}"
                .formatted(id, author.uri(), json.writeValueAsString(note));
        return new InboundActivity(id, author.uri().toString(), "Create", body);
    }

    private InboundActivity update(Map<String, Object> note) {
        return updateOf(note.get("id") + "#updates/" + UUID.randomUUID(), author.uri(), json.writeValueAsString(note));
    }

    private InboundActivity updateOf(String id, URI actor, String object) {
        var body = "{\"id\":\"%s\",\"type\":\"Update\",\"actor\":\"%s\",\"object\":%s}".formatted(id, actor, object);
        return new InboundActivity(id, actor.toString(), "Update", body);
    }

    private List<String> tags(String uri) {
        return jdbc.sql("SELECT t.name FROM status_tag t JOIN status s ON s.id = t.status_id WHERE s.uri = :uri")
                .param("uri", uri)
                .query((rs, _) -> rs.getString(1))
                .list();
    }

    private Optional<Map<String, @Nullable Object>> status(String uri) {
        return jdbc.sql("SELECT * FROM status WHERE uri = :uri").param("uri", uri).query().listOfRows().stream().findFirst();
    }

    private Actor remote(String username) {
        var uri = URI.create("https://" + host + "/users/" + username);
        return actors.upsertRemote(new RemoteActorProfile(
                uri, username, host, URI.create(uri + "/inbox"), null, null, null, URI.create(uri + "/followers")));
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
