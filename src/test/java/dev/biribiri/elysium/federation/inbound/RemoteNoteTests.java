package dev.biribiri.elysium.federation.inbound;

import dev.biribiri.elysium.content.RemoteTranslation;
import dev.biribiri.elysium.content.StatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RemoteNoteTests {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void keepsAMobilizonEventsTitleContentAndLink() {
        var note = read("""
                {"id": "https://m.test/events/1", "type": "Event", "attributedTo": "https://m.test/@a",
                 "name": "Meetup", "content": "<p>Details</p>", "startTime": "2026-12-01T18:00:00Z",
                 "url": "https://m.test/events/1"}
                """);

        assertThat(note.content()).isEqualTo("<p><strong>Meetup</strong></p><p>Details</p><p><a href=\"https://m.test/events/1\" "
                + "rel=\"nofollow noopener noreferrer\" target=\"_blank\">https://m.test/events/1</a></p>");
    }

    @Test
    void linksToTheIdWhenThereIsNoUrl() {
        var note = read("""
                {"id": "https://w.test/a/1", "type": "Article", "attributedTo": "https://w.test/@a"}
                """);

        assertThat(note.content()).contains("href=\"https://w.test/a/1\"");
        assertThat(note.url()).isNull();
    }

    @Test
    void linksToTheWholeUrlEvenWhereTextWouldEndIt() {
        var note = read("""
                {"id": "https://w.test/a/1", "type": "Article", "attributedTo": "https://w.test/@a",
                 "url": "https://w.test/2026/日本語_"}
                """);

        assertThat(note.content()).isEqualTo("<p><a href=\"https://w.test/2026/日本語_\" "
                + "rel=\"nofollow noopener noreferrer\" target=\"_blank\">https://w.test/2026/日本語_</a></p>");
    }

    @Test
    void readsAConvertedObjectsSummaryAsAContentWarning() {
        var note = read("""
                {"id": "https://w.test/a/1", "type": "Article", "attributedTo": "https://w.test/@a",
                 "summary": "Spoilers", "content": "<p>Text</p>"}
                """);

        assertThat(note.summary()).isEqualTo("Spoilers");
        assertThat(note.content()).startsWith("<p>Text</p><p><a ");
    }

    @Test
    void escapesAConvertedObjectsTitle() {
        var note = read("""
                {"id": "https://w.test/a/1", "type": "Article", "attributedTo": "https://w.test/@a",
                 "name": " <tags> & things "}
                """);

        assertThat(note.content()).startsWith("<p><strong>&lt;tags&gt; &amp; things</strong></p><p><a ");
    }

    @Test
    void keepsAConvertedObjectsTitleFromLookingLikeAVote() {
        var note = read("""
                {"id": "https://w.test/a/1", "type": "Page", "attributedTo": "https://w.test/@a",
                 "name": "Option A", "inReplyTo": "https://elysium.example/users/b/statuses/1"}
                """);

        assertThat(note.name()).isNull();
    }

    @Test
    void readsANotesContentAndNameAsTheyAre() {
        var note = read("""
                {"id": "https://n.test/1", "type": "Note", "attributedTo": "https://n.test/@a",
                 "name": "Option A", "summary": "CW", "content": "<p>Hi</p>"}
                """);

        assertThat(note.content()).isEqualTo("<p>Hi</p>");
        assertThat(note.summary()).isEqualTo("CW");
        assertThat(note.name()).isEqualTo("Option A");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Place", "Tombstone", "Collection", "Person"})
    void ignoresOtherTypes(String type) {
        assertThat(RemoteNote.read(json.readTree("""
                {"id": "https://n.test/1", "type": "%s", "attributedTo": "https://n.test/@a"}
                """.formatted(type)))).isEmpty();
    }

    @Test
    void leavesOutAGroupAttributedAlongsideAnAuthor() {
        var note = read("""
                {"id": "https://p.test/videos/1", "type": "Video",
                 "attributedTo": [{"type": "Group", "id": "https://p.test/video-channels/c"},
                                  {"type": "Person", "id": "https://p.test/accounts/a"}]}
                """);

        assertThat(note.attributedTo()).containsExactly("https://p.test/accounts/a");
    }

    @Test
    void keepsAGroupThatIsTheOnlyAuthorAndOneSentAsAnId() {
        var alone = read("""
                {"id": "https://l.test/post/1", "type": "Page",
                 "attributedTo": [{"type": "Group", "id": "https://l.test/c/a"}]}
                """);
        var byId = read("""
                {"id": "https://l.test/post/2", "type": "Page",
                 "attributedTo": ["https://l.test/c/a", {"type": "Person", "id": "https://l.test/u/a"}]}
                """);

        assertThat(alone.attributedTo()).containsExactly("https://l.test/c/a");
        assertThat(byId.attributedTo()).containsExactly("https://l.test/c/a", "https://l.test/u/a");
    }

    @Test
    void doesNotReadALinkAttachmentAsMedia() {
        var note = read("""
                {"id": "https://l.test/post/1", "type": "Page", "attributedTo": "https://l.test/u/a",
                 "attachment": [{"type": "Link", "href": "https://elsewhere.test/story"}]}
                """);

        assertThat(note.attachments()).isEmpty();
    }

    @Test
    void treatsAStatusTypeAlongsideAConvertedOneAsTheStatusType() {
        var note = read("""
                {"id": "https://n.test/1", "type": ["Article", "Note"], "attributedTo": "https://n.test/@a",
                 "content": "<p>Hi</p>"}
                """);

        assertThat(note.content()).isEqualTo("<p>Hi</p>");
    }

    @Test
    void takesTheLanguageWhoseTextIsTheContent() {
        var note = read("""
                {"id": "https://m.test/notes/1", "type": "Note", "attributedTo": "https://m.test/@a",
                 "content": "<p>Hallo</p>", "summary": "Achtung",
                 "contentMap": {"en": "<p>Hello</p>", "de": "<p>Hallo</p>", "fr": "<p>Bonjour</p>"},
                 "summaryMap": {"en": "Warning", "de": "Achtung"}}
                """);

        assertThat(note.content()).isEqualTo("<p>Hallo</p>");
        assertThat(note.language()).isEqualTo("de");
        assertThat(note.translations()).containsExactly(
                new RemoteTranslation("en", "<p>Hello</p>", "Warning"),
                // Without one of its own, the note's content warning, so that it isn't lost in French.
                new RemoteTranslation("fr", "<p>Bonjour</p>", "Achtung"));
    }

    @Test
    void takesTheTextAndLanguageFromTheSameEntryWithoutContent() {
        var note = read("""
                {"id": "https://m.test/notes/1", "type": "Note", "attributedTo": "https://m.test/@a",
                 "contentMap": {"not a language": "?", "fr": "<p>Bonjour</p>", "en": "<p>Hello</p>"},
                 "summaryMap": {"en": "Warning"}}
                """);

        assertThat(note.content()).isEqualTo("<p>Bonjour</p>");
        assertThat(note.language()).isEqualTo("fr");
        assertThat(note.summary()).isEqualTo("Warning");
        assertThat(note.translations()).containsExactly(new RemoteTranslation("en", "<p>Hello</p>", "Warning"));
    }

    @Test
    void keepsNoContentWarningWhenItsLanguageHasAnEmptyOne() {
        var note = read("""
                {"id": "https://m.test/notes/1", "type": "Note", "attributedTo": "https://m.test/@a",
                 "content": "<p>Hello</p>",
                 "contentMap": {"en": "<p>Hello</p>", "fr": "<p>Bonjour</p>"},
                 "summaryMap": {"en": "", "fr": "Attention"}}
                """);

        assertThat(note.summary()).isNull();
        assertThat(note.translations()).containsExactly(new RemoteTranslation("fr", "<p>Bonjour</p>", "Attention"));
    }

    @Test
    void hasNoOtherLanguagesWithoutOneOfItsOwn() {
        var note = read("""
                {"id": "https://m.test/notes/1", "type": "Note", "attributedTo": "https://m.test/@a",
                 "contentMap": {"en": "<p>Hello</p>", "und": "<p>Hi</p>"}}
                """);

        assertThat(note.content()).isEqualTo("<p>Hi</p>");
        assertThat(note.language()).isNull();
        assertThat(note.translations()).isEmpty();
    }

    @Test
    void keepsOnlySoManyOtherLanguages() {
        var languages = new StringBuilder("\"en\": \"<p>Hello</p>\"");
        for (var code : List.of("de", "fr", "es", "it", "pt", "nl", "sv", "da", "fi", "pl")) {
            languages.append(", \"").append(code).append("\": \"<p>").append(code).append("</p>\"");
        }
        var note = read("""
                {"id": "https://m.test/notes/1", "type": "Note", "attributedTo": "https://m.test/@a",
                 "content": "<p>Hello</p>", "contentMap": {%s}}
                """.formatted(languages));

        assertThat(note.translations()).hasSize(StatusService.MAX_TRANSLATIONS)
                .extracting(RemoteTranslation::language).startsWith("de", "fr").doesNotContain("en");
    }

    @Test
    void addsTheTitleAndLinkToAConvertedObjectsOtherLanguages() {
        var note = read("""
                {"id": "https://w.test/a/1", "type": "Article", "attributedTo": "https://w.test/@a",
                 "name": "Title", "contentMap": {"en": "<p>Text</p>", "fr": "<p>Texte</p>"}}
                """);
        var link = "<p><a href=\"https://w.test/a/1\" rel=\"nofollow noopener noreferrer\" target=\"_blank\">"
                + "https://w.test/a/1</a></p>";

        assertThat(note.content()).isEqualTo("<p><strong>Title</strong></p><p>Text</p>" + link);
        assertThat(note.translations()).containsExactly(
                new RemoteTranslation("fr", "<p><strong>Title</strong></p><p>Texte</p>" + link, null));
    }

    private RemoteNote read(String document) {
        return RemoteNote.read(json.readTree(document)).orElseThrow();
    }
}
