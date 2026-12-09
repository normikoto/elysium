package dev.biribiri.elysium.federation.inbound;

import dev.biribiri.elysium.content.AttachmentType;
import dev.biribiri.elysium.content.CustomEmoji;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.moderation.DomainBlock;
import dev.biribiri.elysium.content.Focus;
import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.MediaAttachments;
import java.util.stream.IntStream;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.jobs.PermanentJobFailure;
import dev.biribiri.elysium.federation.signature.ActivityDocuments;
import dev.biribiri.elysium.federation.signature.DocumentFetchException;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.content.NewStatus;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusTranslation;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.jobs.TemporaryJobFailure;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.net.URI;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Calls the handler directly with no worker running, as {@link FollowIntegrationTests} does. Remote actors are stored
 * beforehand, so they're fresh and aren't fetched.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"elysium.instance.base-url=https://elysium.example", "elysium.jobs.worker-enabled=false"})
class CreateIntegrationTests {

    private static final String PUBLIC = "https://www.w3.org/ns/activitystreams#Public";

    @Autowired
    private CreateHandler handler;
    @Autowired
    private ActorService actors;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private DomainBlocks blocks;
    @Autowired
    private StatusService statuses;
    @Autowired
    private MediaAttachments attachments;
    @Autowired
    private CustomEmojis emojis;
    @Autowired
    private SchedulerClient scheduler;
    @MockitoBean
    private ActivityDocuments documents;

    private Actor follower;
    private Actor bystander;
    private Actor author;
    private String host;
    private String followers;

    @BeforeEach
    void setUp() {
        follower = local();
        bystander = local();
        host = "h" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/s");
        followers = uri + "/followers";
        author = actors.upsertRemote(new RemoteActorProfile(
                uri, "s", host, URI.create(uri + "/inbox"), null, null, null, URI.create(followers)));
        follow(follower, author);
    }

    @Test
    void storesAPublicNoteWithItsDetails() {
        var noteId = noteId();
        var note = Map.<String, Object>of(
                "id", noteId,
                "type", "Note",
                "attributedTo", author.uri().toString(),
                "to", List.of(PUBLIC),
                "cc", List.of(followers),
                "content", "<p>Hello <script>alert(1)</script><b>there</b></p>",
                "contentMap", Map.of("de", "<p>Hallo</p>"),
                "summary", "<p>Careful</p>",
                "url", "https://" + host + "/@s/1",
                "published", "2026-01-02T03:04:05Z");

        handler.handle(create(note));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("actor_id")).isEqualTo(author.id());
        assertThat(row.get("visibility")).isEqualTo("public");
        assertThat(row.get("content")).isEqualTo("<p>Hello <b>there</b></p>");
        assertThat(row.get("text")).isEqualTo("Hello there");
        assertThat(row.get("spoiler_text")).isEqualTo("Careful");
        assertThat(row.get("sensitive")).isEqualTo(true);
        assertThat(row.get("language")).isEqualTo("de");
        assertThat(row.get("url")).isEqualTo("https://" + host + "/@s/1");
        assertThat(requireNonNull((Timestamp) row.get("published_at")).toInstant()).hasToString("2026-01-02T03:04:05Z");
        assertThat(row.get("reply")).isEqualTo(false);
    }

    @Test
    void storesTheCustomEmojiInItsTagUnderItsAuthorsDomain() {
        var noteId = noteId();
        var note = new HashMap<>(note(noteId, List.of(PUBLIC), List.of(followers)));
        note.put("content", "<p>Hi :blob: :cat:</p>");
        note.put("tag", List.of(
                Map.of("type", "Emoji", "id", "https://" + host + "/emojis/1", "name", ":blob:",
                        "icon", Map.of("type", "Image", "url", "https://" + host + "/blob.png")),
                Map.of("type", "Emoji", "name", ":cat:", "icon", Map.of("url", "https://" + host + "/cat.png"))));

        handler.handle(create(note));

        var stored = emojis.findForStatus(statusId(noteId));
        assertThat(stored).extracting(CustomEmoji::shortcode).containsExactlyInAnyOrder("blob", "cat");
        assertThat(stored).allSatisfy(emoji -> {
            assertThat(emoji.domain()).isEqualTo(host);
            assertThat(emoji.imageName()).isNull();
        });
        assertThat(stored).filteredOn(emoji -> emoji.shortcode().equals("blob")).singleElement().satisfies(emoji -> {
            assertThat(emoji.uri()).hasToString("https://" + host + "/emojis/1");
            assertThat(emoji.remoteUrl()).hasToString("https://" + host + "/blob.png");
        });

        // Another status that uses the same emoji shares it.
        var second = noteId();
        var again = new HashMap<>(note(second, List.of(PUBLIC), List.of(followers)));
        again.put("tag", List.of(Map.of("type", "Emoji", "name", ":blob:",
                "icon", Map.of("url", "https://" + host + "/blob.png"))));
        handler.handle(create(again));
        assertThat(emojis.findForStatus(statusId(second))).extracting(CustomEmoji::id)
                .containsExactly(stored.stream().filter(emoji -> emoji.shortcode().equals("blob")).findFirst()
                        .orElseThrow().id());

        emojis.removeForDomain(host);
        assertThat(emojis.findRemote("blob", host)).isEmpty();
    }

    @Test
    void storesTheHashtagsInItsTagNormalized() {
        var noteId = noteId();
        var note = new HashMap<>(note(noteId, List.of(PUBLIC), List.of(followers)));
        note.put("content", "<p><a href=\"https://" + host + "/tags/Cats\" class=\"mention hashtag\">#Cats</a> #inText</p>");
        note.put("tag", List.of(
                Map.of("type", "Hashtag", "href", "https://" + host + "/tags/cats", "name", "#Cats"),
                Map.of("type", "Hashtag", "name", "dogs"),
                Map.of("type", "Hashtag", "name", "#CATS"),
                Map.of("type", "Hashtag", "name", "#not a tag"),
                Map.of("type", "Mention", "href", follower.uri().toString(), "name", "#mention")));

        handler.handle(create(note));

        // Only the tag array counts, as on Mastodon, so #inText in the content isn't a tag.
        assertThat(tags(statusId(noteId))).containsExactlyInAnyOrder("cats", "dogs");
    }

    @Test
    void storesAttachmentsAsLinksToTheirServer() {
        var noteId = noteId();
        var note = new HashMap<>(note(noteId, List.of(PUBLIC), List.of(followers)));
        note.put("sensitive", true);
        note.put("content", "");
        note.put("attachment", List.of(
                Map.of("type", "Document", "mediaType", "image/jpeg", "url", "https://files." + host + "/a.jpg",
                        "name", "A cat\non a mat", "blurhash", "UEHLh[WB2yk8pyoJadR*.7kCMdnjS#M|%1%2", "width", 1200,
                        "height", 800, "focalPoint", List.of(-0.5, 2.0)),
                Map.of("type", "Video", "url", Map.of("type", "Link", "href", "https://files." + host + "/b.mp4",
                        "mediaType", "video/mp4")),
                Map.of("type", "Document", "mediaType", "application/pdf", "url", List.of("javascript:alert(1)",
                        "https://files." + host + "/c.pdf")),
                Map.of("type", "Document", "url", "javascript:alert(1)"),
                Map.of("type", "Mention", "href", follower.uri().toString()),
                Map.of("type", "Image", "url", "https://files." + host + "/d.png", "width", -3,
                        "blurhash", "<script>")));

        handler.handle(create(note));

        var id = statusId(noteId);
        var stored = requireNonNull(attachments.findByStatuses(List.of(id)).get(id));
        assertThat(stored).extracting(MediaAttachment::type)
                .containsExactly(AttachmentType.IMAGE, AttachmentType.VIDEO, AttachmentType.UNKNOWN, AttachmentType.IMAGE);
        var image = stored.getFirst();
        assertThat(image.remoteUrl()).hasToString("https://files." + host + "/a.jpg");
        assertThat(image.isCached()).isFalse();
        assertThat(image.description()).isEqualTo("A cat\non a mat");
        assertThat(image.blurhash()).isEqualTo("UEHLh[WB2yk8pyoJadR*.7kCMdnjS#M|%1%2");
        assertThat(image.width()).isEqualTo(1200);
        assertThat(image.focus()).isEqualTo(new Focus(-0.5, 1.0));
        assertThat(stored.get(1).remoteUrl()).hasToString("https://files." + host + "/b.mp4");
        assertThat(stored.get(2).remoteUrl()).hasToString("https://files." + host + "/c.pdf");
        assertThat(stored.get(3).width()).isNull();
        assertThat(stored.get(3).blurhash()).isNull();
        assertThat(status(noteId).orElseThrow().get("sensitive")).isEqualTo(true);
    }

    @Test
    void storesAttachmentsAsRejectedWhenItsServerOrAuthorsMediaIs() {
        var note = new HashMap<>(note(noteId(), List.of(PUBLIC), List.of(followers)));
        note.put("attachment", List.of(Map.of("type", "Document", "mediaType", "image/png",
                "url", "https://" + host + "/a.png")));
        blocks.create(host, DomainBlock.Severity.NOOP, true, null);

        handler.handle(create(note));

        var id = statusId((String) requireNonNull(note.get("id")));
        assertThat(attachments.findByStatuses(List.of(id)).get(id)).singleElement()
                .satisfies(attachment -> assertThat(attachment.rejected()).isTrue());
        var attachment = requireNonNull(attachments.findByStatuses(List.of(id)).get(id)).getFirst();
        assertThat(attachments.findForDownload(attachment.id())).isEmpty();

        // A limited server still federates.
        assertThat(status((String) requireNonNull(note.get("id")))).isPresent();
    }

    @Test
    void keepsAtMostSixteenAttachments() {
        var noteId = noteId();
        var note = new HashMap<>(note(noteId, List.of(PUBLIC), List.of(followers)));
        note.put("attachment", IntStream.range(0, 20)
                .mapToObj(i -> Map.of("type", "Document", "mediaType", "image/png", "url", "https://" + host + "/" + i + ".png"))
                .toList());

        handler.handle(create(note));

        var id = statusId(noteId);
        assertThat(attachments.findByStatuses(List.of(id)).get(id)).hasSize(16)
                .last().extracting(MediaAttachment::remoteUrl).hasToString("https://" + host + "/15.png");
    }

    @Test
    void readsVisibilityFromTheNotesAddressing() {
        var unlisted = noteId();
        var followersOnly = noteId();
        var direct = noteId();

        handler.handle(create(note(unlisted, List.of(followers), List.of(PUBLIC))));
        handler.handle(create(note(followersOnly, List.of(followers), List.of())));
        handler.handle(create(note(direct, List.of(follower.uri().toString()), List.of())));

        assertThat(status(unlisted).orElseThrow().get("visibility")).isEqualTo("unlisted");
        assertThat(status(followersOnly).orElseThrow().get("visibility")).isEqualTo("private");
        assertThat(status(direct).orElseThrow().get("visibility")).isEqualTo("direct");
    }

    @Test
    void showsADirectNoteOnlyToTheAccountsItsAddressedTo() {
        var noteId = noteId();

        handler.handle(create(tagged(note(noteId, List.of(follower.uri().toString()), List.of()), follower.uri())));

        var id = statusId(noteId);
        assertThat(mentions(id)).containsExactlyEntriesOf(Map.of(follower.id(), false));
        assertThat(statuses.findVisible(id, Optional.of(follower.id()))).isPresent();
        assertThat(statuses.findVisible(id, Optional.of(bystander.id()))).isEmpty();
        assertThat(statuses.findVisible(id, Optional.empty())).isEmpty();
    }

    @Test
    void showsADirectNoteToAnAccountThatOnlyItsCreateAddresses() {
        var noteId = noteId();
        var body = """
                {"id":"%s/activity","type":"Create","actor":"%s","to":["%s"],"object":%s}"""
                .formatted(noteId, author.uri(), follower.uri(), json.writeValueAsString(note(noteId, List.of(), List.of())));

        handler.handle(new InboundActivity(noteId + "/activity", author.uri().toString(), "Create", body));

        var id = statusId(noteId);
        assertThat(status(noteId).orElseThrow().get("visibility")).isEqualTo("direct");
        assertThat(mentions(id)).containsExactlyEntriesOf(Map.of(follower.id(), true));
        assertThat(statuses.findVisible(id, Optional.of(follower.id()))).isPresent();
    }

    @Test
    void mentionsAnAccountSilentlyWhenItsAddressedWithoutATag() {
        var noteId = noteId();

        handler.handle(create(note(noteId, List.of(follower.uri().toString()), List.of())));

        var id = statusId(noteId);
        assertThat(mentions(id)).containsExactlyEntriesOf(Map.of(follower.id(), true));
        assertThat(statuses.findMentions(List.of(id))).isEmpty();
        assertThat(statuses.findVisible(id, Optional.of(follower.id()))).isPresent();
    }

    @Test
    void aTagAloneDoesNotShowAFollowersOnlyOrDirectNoteToAnAccount() {
        for (var to : List.of(List.of(followers), List.of(follower.uri().toString()))) {
            var noteId = noteId();

            handler.handle(create(tagged(note(noteId, to, List.of()), bystander.uri())));

            var id = statusId(noteId);
            assertThat(mentions(id)).doesNotContainKey(bystander.id());
            assertThat(statuses.findVisible(id, Optional.of(bystander.id()))).isEmpty();
        }
    }

    @Test
    void mentionsATaggedAccountInAPublicNoteWithoutItBeingAddressed() {
        var noteId = noteId();

        handler.handle(create(tagged(note(noteId, List.of(PUBLIC), List.of(followers)), bystander.uri())));

        assertThat(mentions(statusId(noteId))).containsExactlyEntriesOf(Map.of(bystander.id(), false));
    }

    @Test
    void onlyMentionsStoredAccountsOnOtherServersWithoutFetchingAny() {
        var known = stranger();
        var unknown = URI.create("https://h" + UUID.randomUUID() + ".test/users/x");
        var noteId = noteId();

        handler.handle(create(tagged(note(noteId, List.of(PUBLIC), List.of(followers)), known, unknown)));

        var knownId = actors.findByUri(known).orElseThrow().id();
        assertThat(mentions(statusId(noteId))).containsExactlyEntriesOf(Map.of(knownId, false));
        verifyNoInteractions(documents);
    }

    @Test
    void storesANoteThatAddressesALocalAccountWithoutAFollow() {
        jdbc.sql("DELETE FROM follow WHERE followed_id = :id").param("id", author.id()).update();
        var noteId = noteId();

        handler.handle(create(note(noteId, List.of(PUBLIC), List.of(bystander.uri().toString()))));

        assertThat(status(noteId)).isPresent();
    }

    @Test
    void ignoresANoteThatIsntForAnyLocalAccount() {
        jdbc.sql("DELETE FROM follow WHERE followed_id = :id").param("id", author.id()).update();
        var noteId = noteId();

        handler.handle(create(note(noteId, List.of(PUBLIC), List.of(followers))));

        assertThat(status(noteId)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"attributedTo", "id", "type"})
    void dropsWhatIsntANoteOfTheActorsOwn(String changed) {
        var note = new HashMap<>(note(noteId(), List.of(PUBLIC), List.of(followers)));
        note.put(changed, switch (changed) {
            case "attributedTo" -> "https://" + host + "/users/other";
            case "id" -> "https://elsewhere.test/notes/" + UUID.randomUUID();
            default -> "Place";
        });

        handler.handle(create(note));

        assertThat(status((String) requireNonNull(note.get("id")))).isEmpty();
    }

    @Test
    void storesAnArticleAsItsTitleContentAndLink() {
        var articleId = noteId();
        var article = Map.<String, Object>of(
                "id", articleId,
                "type", "Article",
                "attributedTo", author.uri().toString(),
                "to", List.of(PUBLIC),
                "cc", List.of(followers),
                "name", "On <tags> & things",
                "summary", "<p>A short <b>summary</b></p>",
                "content", "<h1>The whole article</h1><p>Too long for a timeline</p>",
                "url", "https://" + host + "/s/on-tags");

        handler.handle(create(article));

        var row = status(articleId).orElseThrow();
        assertThat(row.get("content")).isEqualTo("<p><strong>On &lt;tags&gt; &amp; things</strong></p>"
                + "<p><strong>The whole article</strong></p><p>Too long for a timeline</p><p>"
                + "<a href=\"https://" + host + "/s/on-tags\" rel=\"nofollow noopener noreferrer\" target=\"_blank\">"
                + "https://" + host + "/s/on-tags</a></p>");
        assertThat(row.get("spoiler_text")).isEqualTo("A short summary");
        assertThat(row.get("url")).isEqualTo("https://" + host + "/s/on-tags");
    }

    @Test
    void storesAPeerTubeVideoAttributedToItsChannelToo() {
        var videoId = "https://" + host + "/videos/watch/" + UUID.randomUUID();
        var video = Map.<String, Object>of(
                "id", videoId,
                "type", "Video",
                "attributedTo", List.of(
                        Map.of("type", "Person", "id", author.uri().toString()),
                        Map.of("type", "Group", "id", "https://" + host + "/video-channels/c")),
                "to", List.of(PUBLIC),
                "cc", List.of(followers),
                "name", "A video",
                "content", "<p>Its description</p>",
                "url", List.of(
                        Map.of("type", "Link", "mediaType", "text/html", "href", "https://" + host + "/w/1"),
                        Map.of("type", "Link", "mediaType", "video/mp4", "href", "https://" + host + "/v.mp4")));

        handler.handle(create(video));

        var row = status(videoId).orElseThrow();
        assertThat((String) row.get("text")).isEqualTo("A video\n\nIts description\n\nhttps://" + host + "/w/1");
        assertThat(attachments.findByStatuses(List.of((UUID) row.get("id"))).getOrDefault(row.get("id"), List.of())).isEmpty();
    }

    @Test
    void storesALemmyReplyToAPageAsAReply() {
        var pageId = "https://" + host + "/post/" + UUID.randomUUID();
        var page = new HashMap<>(note(pageId, List.of(PUBLIC), List.of(followers)));
        page.put("type", "Page");
        page.put("name", "A link post");
        page.put("attachment", List.of(Map.of("type", "Link", "href", "https://elsewhere.test/story")));
        handler.handle(create(page));
        var replyId = noteId();
        var reply = new HashMap<>(note(replyId, List.of(PUBLIC), List.of(followers)));
        reply.put("inReplyTo", pageId);

        handler.handle(create(reply));

        var pageStatus = statusId(pageId);
        assertThat(attachments.findByStatuses(List.of(pageStatus)).getOrDefault(pageStatus, List.of())).isEmpty();
        assertThat(status(replyId).orElseThrow().get("in_reply_to_id")).isEqualTo(pageStatus);
    }

    @Test
    void dropsNotesFromSuspendedOrBlockedActors() {
        var suspended = noteId();
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", author.id()).update();
        assertThatThrownBy(() -> handler.handle(create(note(suspended, List.of(PUBLIC), List.of(followers)))))
                .isInstanceOf(PermanentJobFailure.class);
        jdbc.sql("UPDATE actor SET suspended_at = NULL WHERE id = :id").param("id", author.id()).update();

        var blocked = noteId();
        blocks.create(host, null);
        handler.handle(create(note(blocked, List.of(PUBLIC), List.of(followers))));

        assertThat(status(suspended)).isEmpty();
        assertThat(status(blocked)).isEmpty();
    }

    @Test
    void storesARepeatOnce() {
        var noteId = noteId();
        var activity = create(note(noteId, List.of(PUBLIC), List.of(followers)));

        handler.handle(activity);
        handler.handle(activity);

        assertThat(jdbc.sql("SELECT count(*) FROM status WHERE uri = :uri").param("uri", noteId)
                .query(Long.class).single()).isOne();
    }

    @Test
    void fetchesANoteSentAsAnId() throws Exception {
        var noteId = noteId();
        when(documents.fetch(eq(URI.create(noteId))))
                .thenReturn(json.readTree(json.writeValueAsString(note(noteId, List.of(PUBLIC), List.of(followers)))));

        handler.handle(createOf(noteId, "\"" + noteId + "\""));

        assertThat(status(noteId)).isPresent();
    }

    @Test
    void retriesWhenANoteCantBeFetchedYet() throws Exception {
        var noteId = noteId();
        when(documents.fetch(eq(URI.create(noteId)))).thenThrow(DocumentFetchException.temporary("down", null));

        assertThatThrownBy(() -> handler.handle(createOf(noteId, "\"" + noteId + "\"")))
                .isInstanceOf(TemporaryJobFailure.class);
    }

    @Test
    void doesNotFetchANoteOnAnotherServer() throws Exception {
        var noteId = "https://elsewhere.test/notes/" + UUID.randomUUID();

        handler.handle(createOf(noteId, "\"" + noteId + "\""));

        verify(documents, never()).fetch(any());
    }

    @Test
    void dropsAFetchedNoteWithAnotherId() throws Exception {
        var noteId = noteId();
        when(documents.fetch(eq(URI.create(noteId))))
                .thenReturn(json.readTree(json.writeValueAsString(note(noteId(), List.of(PUBLIC), List.of(followers)))));

        handler.handle(createOf(noteId, "\"" + noteId + "\""));

        assertThat(status(noteId)).isEmpty();
    }

    @Test
    void linksARepliesParentWhenItsStored() {
        var parent = noteId();
        handler.handle(create(note(parent, List.of(PUBLIC), List.of(followers))));
        var reply = noteId();
        var replyNote = new HashMap<>(note(reply, List.of(PUBLIC), List.of(followers)));
        replyNote.put("inReplyTo", parent);
        var orphan = noteId();
        var orphanNote = new HashMap<>(note(orphan, List.of(PUBLIC), List.of(followers)));
        orphanNote.put("inReplyTo", "https://elsewhere.test/notes/1");

        handler.handle(create(replyNote));
        handler.handle(create(orphanNote));

        var linked = status(reply).orElseThrow();
        assertThat(linked.get("reply")).isEqualTo(true);
        assertThat(linked.get("in_reply_to_id")).isEqualTo(status(parent).orElseThrow().get("id"));
        assertThat(linked.get("in_reply_to_account_id")).isEqualTo(author.id());
        var unlinked = status(orphan).orElseThrow();
        assertThat(unlinked.get("reply")).isEqualTo(true);
        assertThat(unlinked.get("in_reply_to_id")).isNull();
        assertThat(unlinked.get("in_reply_to_uri")).isEqualTo("https://elsewhere.test/notes/1");
    }

    @Test
    void linksARepliesParentWhenTheParentArrivesLater() {
        var parent = noteId();
        var reply = noteId();
        var replyNote = new HashMap<>(note(reply, List.of(PUBLIC), List.of(followers)));
        replyNote.put("inReplyTo", parent);

        handler.handle(create(replyNote));
        handler.handle(create(note(parent, List.of(PUBLIC), List.of(followers))));

        var linked = status(reply).orElseThrow();
        assertThat(linked.get("in_reply_to_id")).isEqualTo(status(parent).orElseThrow().get("id"));
        assertThat(linked.get("in_reply_to_account_id")).isEqualTo(author.id());
    }

    @Test
    void storesAPublicReplyToAFollowedAccountFromSomeoneNobodyFollows() {
        var parent = noteId();
        handler.handle(create(note(parent, List.of(PUBLIC), List.of(followers))));
        var replier = stranger();
        var unlisted = replierNoteId(replier);
        var publicReply = replierNoteId(replier);

        handler.handle(reply(replier, publicReply, parent, List.of(PUBLIC), List.of(replier + "/followers")));
        handler.handle(reply(replier, unlisted, parent, List.of(replier + "/followers"), List.of(PUBLIC)));

        assertThat(status(publicReply).orElseThrow().get("in_reply_to_id")).isEqualTo(status(parent).orElseThrow().get("id"));
        assertThat(status(unlisted).orElseThrow().get("visibility")).isEqualTo("unlisted");
    }

    @Test
    void storesAPublicReplyToALocalAccountsStatusWithoutAddressingThem() {
        var parent = statuses.create(bystander.id(), new NewStatus("hello", null, null, Visibility.PUBLIC, false, null));
        var replier = stranger();
        var reply = replierNoteId(replier);

        handler.handle(reply(replier, reply, parent.uri().toString(), List.of(PUBLIC), List.of()));

        assertThat(status(reply).orElseThrow().get("in_reply_to_id")).isEqualTo(parent.id());
    }

    @Test
    void ignoresRepliesToALocalAccountThatBlocksItsAuthorOrTheirServer() {
        var parent = statuses.create(bystander.id(), new NewStatus("hello", null, null, Visibility.PUBLIC, false, null));
        var blocked = stranger();
        var fromBlockedServer = stranger();
        block(bystander, blocked);
        blockServer(bystander, fromBlockedServer.getHost());
        // A follower of the parent's author doesn't overrule its author's block.
        follow(follower, bystander);
        var reply = replierNoteId(blocked);
        var serverReply = replierNoteId(fromBlockedServer);

        handler.handle(reply(blocked, reply, parent.uri().toString(), List.of(PUBLIC), List.of()));
        handler.handle(reply(fromBlockedServer, serverReply, parent.uri().toString(), List.of(PUBLIC), List.of()));

        assertThat(status(reply)).isEmpty();
        assertThat(status(serverReply)).isEmpty();
    }

    @Test
    void storesAReplyToAFollowedAccountOnlyWhileAFollowerDoesNotBlockItsAuthor() {
        var parent = noteId();
        handler.handle(create(note(parent, List.of(PUBLIC), List.of(followers))));
        var replier = stranger();
        var withAnotherFollower = replierNoteId(replier);
        var withNone = replierNoteId(replier);
        block(follower, replier);
        follow(bystander, author);

        handler.handle(reply(replier, withAnotherFollower, parent, List.of(PUBLIC), List.of()));
        jdbc.sql("DELETE FROM follow WHERE follower_id = :id").param("id", bystander.id()).update();
        handler.handle(reply(replier, withNone, parent, List.of(PUBLIC), List.of()));

        assertThat(status(withAnotherFollower)).isPresent();
        assertThat(status(withNone)).isEmpty();
    }

    @Test
    void ignoresRepliesThatNobodyHereFollowsTheParentOf() {
        var parent = noteId();
        handler.handle(create(note(parent, List.of(PUBLIC), List.of(followers))));
        var replier = stranger();
        var followersOnly = replierNoteId(replier);
        var toUnstored = replierNoteId(replier);
        var afterUnfollow = replierNoteId(replier);

        handler.handle(reply(replier, followersOnly, parent, List.of(replier + "/followers"), List.of(author.uri().toString())));
        handler.handle(reply(replier, toUnstored, "https://" + host + "/notes/missing", List.of(PUBLIC), List.of()));
        jdbc.sql("DELETE FROM follow WHERE followed_id = :id").param("id", author.id()).update();
        handler.handle(reply(replier, afterUnfollow, parent, List.of(PUBLIC), List.of()));

        assertThat(status(followersOnly)).isEmpty();
        assertThat(status(toUnstored)).isEmpty();
        assertThat(status(afterUnfollow)).isEmpty();
    }

    @Test
    void linksAReplyToASuspendedAuthorsStatus() {
        var other = actors.upsertRemote(new RemoteActorProfile(
                URI.create("https://" + host + "/users/other"), "other", host,
                URI.create("https://" + host + "/users/other/inbox"), null, null, null, null));
        var parent = "https://" + host + "/notes/" + UUID.randomUUID();
        var parentNote = new HashMap<>(note(parent, List.of(PUBLIC), List.of(follower.uri().toString())));
        parentNote.put("attributedTo", other.uri().toString());
        handler.handle(createOf(parent + "/activity", other.uri(), json.writeValueAsString(parentNote)));
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", other.id()).update();
        var reply = noteId();
        var replyNote = new HashMap<>(note(reply, List.of(PUBLIC), List.of(followers)));
        replyNote.put("inReplyTo", parent);

        handler.handle(create(replyNote));

        assertThat(status(reply).orElseThrow().get("in_reply_to_account_id")).isEqualTo(other.id());
    }

    @Test
    void storesTheOtherLanguages() {
        var noteId = noteId();
        var note = new HashMap<>(note(noteId, List.of(PUBLIC), List.of(followers)));
        var contentMap = new LinkedHashMap<String, String>();
        contentMap.put("en", "<p>Hello</p>");
        contentMap.put("fr", "<p>Bonjour <script>alert(1)</script></p>");
        note.put("content", "<p>Hello</p>");
        note.put("contentMap", contentMap);
        note.put("summaryMap", Map.of("fr", "<p>Attention</p>"));

        handler.handle(create(note));

        var row = status(noteId).orElseThrow();
        assertThat(row.get("language")).isEqualTo("en");
        assertThat(statuses.findTranslations((UUID) requireNonNull(row.get("id"))))
                .containsExactly(new StatusTranslation("fr", "Bonjour", "<p>Bonjour </p>", "Attention"));
    }

    @Test
    void takesTheFirstValidLanguage() {
        var noteId = noteId();
        var note = new HashMap<>(note(noteId, List.of(PUBLIC), List.of(followers)));
        var contentMap = new LinkedHashMap<String, String>();
        contentMap.put("not a language", "<p>Hi</p>");
        contentMap.put("pt-BR", "<p>Oi</p>");
        note.put("contentMap", contentMap);

        handler.handle(create(note));

        assertThat(status(noteId).orElseThrow().get("language")).isEqualTo("pt-BR");
    }

    @Test
    void aReplyWhoseParentIsntStoredHasItsParentsFetched() {
        var reply = new HashMap<>(note(noteId(), List.of(PUBLIC), List.of(followers)));
        reply.put("inReplyTo", noteId());
        var topLevel = note(noteId(), List.of(PUBLIC), List.of(followers));

        handler.handle(create(reply));
        handler.handle(create(topLevel));

        assertThat(threadFetches(statusId((String) requireNonNull(reply.get("id")))))
                .containsExactly(ThreadFetchJob.Step.PARENTS);
        assertThat(threadFetches(statusId((String) requireNonNull(topLevel.get("id"))))).isEmpty();
    }

    @Test
    void aRetriedCreateFetchesTheParentsThatTheTryThatStoredItDidnt() {
        var reply = new HashMap<>(note(noteId(), List.of(PUBLIC), List.of(followers)));
        reply.put("inReplyTo", noteId());
        handler.handle(create(reply));
        var statusId = statusId((String) requireNonNull(reply.get("id")));
        // As if the try that stored it had failed before queuing the fetch.
        forgetThreadFetches(statusId);

        handler.handle(create(reply));

        assertThat(threadFetches(statusId)).containsExactly(ThreadFetchJob.Step.PARENTS);
    }

    // Helpers

    private String noteId() {
        return "https://" + host + "/notes/" + UUID.randomUUID();
    }

    private Map<String, Object> note(String id, List<String> to, List<String> cc) {
        return Map.of(
                "id", id,
                "type", "Note",
                "attributedTo", author.uri().toString(),
                "to", to,
                "cc", cc,
                "content", "<p>Hi</p>");
    }

    private static Map<String, Object> tagged(Map<String, Object> note, URI... mentioned) {
        var tagged = new HashMap<>(note);
        tagged.put("tag", Stream.of(mentioned)
                .map(uri -> Map.of("type", "Mention", "href", uri.toString(), "name", "@x@" + uri.getHost()))
                .toList());
        return tagged;
    }

    private void forgetThreadFetches(UUID statusId) {
        jdbc.sql("DELETE FROM thread_refresh WHERE status_id = :id").param("id", statusId).update();
        scheduler.getScheduledExecutionsForTask(ThreadFetches.TASK_NAME, ThreadFetchJob.class).stream()
                .filter(execution -> execution.getData().statusId().equals(statusId))
                .forEach(execution -> scheduler.cancel(execution.getTaskInstance()));
    }

    private List<ThreadFetchJob.Step> threadFetches(UUID statusId) {
        return scheduler.getScheduledExecutionsForTask(ThreadFetches.TASK_NAME, ThreadFetchJob.class).stream()
                .map(execution -> execution.getData())
                .filter(job -> job.statusId().equals(statusId))
                .map(ThreadFetchJob::step)
                .toList();
    }

    private UUID statusId(String uri) {
        return (UUID) requireNonNull(status(uri).orElseThrow().get("id"));
    }

    private List<String> tags(UUID statusId) {
        return jdbc.sql("SELECT name FROM status_tag WHERE status_id = :id").param("id", statusId)
                .query((rs, _) -> rs.getString(1)).list();
    }

    private Map<UUID, Boolean> mentions(UUID statusId) {
        var mentions = new HashMap<UUID, Boolean>();
        jdbc.sql("SELECT actor_id, silent FROM status_mention WHERE status_id = :id")
                .param("id", statusId)
                .query(rs -> {
                    mentions.put(rs.getObject("actor_id", UUID.class), rs.getBoolean("silent"));
                });
        return mentions;
    }

    private InboundActivity create(Map<String, Object> note) {
        return createOf(note.get("id") + "/activity", json.writeValueAsString(note));
    }

    private InboundActivity createOf(String id, String object) {
        return createOf(id, author.uri(), object);
    }

    private InboundActivity createOf(String id, URI actor, String object) {
        var body = "{\"id\":\"%s\",\"type\":\"Create\",\"actor\":\"%s\",\"object\":%s}".formatted(id, actor, object);
        return new InboundActivity(id, actor.toString(), "Create", body);
    }

    /**
     * A remote actor on another server, whom nobody here follows.
     */
    private URI stranger() {
        var strangerHost = "h" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + strangerHost + "/users/c");
        actors.upsertRemote(new RemoteActorProfile(
                uri, "c", strangerHost, URI.create(uri + "/inbox"), null, null, null, URI.create(uri + "/followers")));
        return uri;
    }

    private static String replierNoteId(URI replier) {
        return "https://" + replier.getHost() + "/notes/" + UUID.randomUUID();
    }

    private InboundActivity reply(URI replier, String id, String parent, List<String> to, List<String> cc) {
        var note = new HashMap<>(note(id, to, cc));
        note.put("attributedTo", replier.toString());
        note.put("inReplyTo", parent);
        return createOf(id + "/activity", replier, json.writeValueAsString(note));
    }

    private Optional<Map<String, @Nullable Object>> status(String uri) {
        return jdbc.sql("SELECT * FROM status WHERE uri = :uri").param("uri", uri).query().listOfRows().stream().findFirst();
    }

    private Actor local() {
        var name = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return actors.createLocalIfAbsent(name, actor -> {
        }).orElseThrow();
    }

    private void block(Actor blocker, URI target) {
        jdbc.sql("""
                        INSERT INTO account_block (id, account_id, target_id, activity_uri)
                        SELECT :id, :blocker, a.id, :activity FROM actor a WHERE a.uri = :target
                        """)
                .param("id", UUID.randomUUID())
                .param("blocker", blocker.id())
                .param("target", target.toString())
                .param("activity", blocker.uri() + "#blocks/" + UUID.randomUUID())
                .update();
    }

    private void blockServer(Actor blocker, String domain) {
        jdbc.sql("INSERT INTO account_domain_block (id, account_id, domain) VALUES (:id, :account, :domain)")
                .param("id", UUID.randomUUID())
                .param("account", blocker.id())
                .param("domain", domain)
                .update();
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
