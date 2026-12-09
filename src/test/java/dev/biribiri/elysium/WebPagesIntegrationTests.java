package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ProfileChange;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.ContentType;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.MediaDisplay;
import dev.biribiri.elysium.content.MediaUpload;
import dev.biribiri.elysium.content.NewStatus;
import dev.biribiri.elysium.content.NewTranslation;
import dev.biribiri.elysium.content.ReadingPreferences;
import dev.biribiri.elysium.content.ReadingPreferences.Reading;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusPinService;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusEdit;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.graph.BlockService;
import dev.biribiri.elysium.graph.FollowService;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.parser.Parser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.hamcrest.Matchers.stringContainsInOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example",
        "elysium.registration.mode=open"
})
@AutoConfigureMockMvc
class WebPagesIntegrationTests {

    private static final String BROWSER_ACCEPT =
            "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8";
    private static final MediaType ACTIVITY_JSON = MediaType.parseMediaType("application/activity+json");
    private static final String PUBLIC_COLLECTION = "https://www.w3.org/ns/activitystreams#Public";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ActorService actors;

    @Autowired
    private StatusService statuses;

    @Autowired
    private StatusPinService pins;

    @Autowired
    private FollowService follows;

    @Autowired
    private BlockService blocks;

    @Autowired
    private BoostService boosts;

    @Autowired
    private ProfileService profiles;

    @Autowired
    private MediaAttachments attachments;

    @Autowired
    private ReadingPreferences readingPreferences;

    private Actor wanda;
    private Actor walt;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM status").update();
        wanda = account("wanda");
        walt = account("walt");
    }

    @Test
    void searchTabsKeepTheQueryAndShowOnlyTheSelectedCategory() throws Exception {
        post(wanda, "See #Wandering", Visibility.PUBLIC);
        var results = mockMvc.perform(get("/search").param("q", "wan"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var page = Jsoup.parse(results);
        assertThat(page.select(".topbar a[href=/search]").text()).isEqualTo("Search");
        assertThat(page.select(".tabs a").eachText()).containsExactly("Posts", "Users", "Hashtags");
        assertThat(page.select(".tabs [aria-current=page]").text()).isEqualTo("Users");
        assertThat(page.select(".search-account a").eachAttr("href")).containsExactly("/users/wanda");
        assertThat(page.select("#search-query").eachAttr("value")).containsExactly("wan");

        var hashtags = page.select(".tabs a").get(2).attr("href");
        mockMvc.perform(get(URI.create(hashtags)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/tags/wandering\"")))
                .andExpect(content().string(not(containsString("href=\"/users/wanda\""))));
    }

    @Test
    void postSearchUsesTheSignedInViewersVisibility() throws Exception {
        var direct = post(wanda, "@walt guillemot sighting", Visibility.DIRECT);
        mockMvc.perform(get("/search").param("q", "guillemot").param("type", "statuses"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("to search posts.")))
                .andExpect(content().string(not(containsString("guillemot sighting"))));
        mockMvc.perform(get("/search").param("q", "guillemot").with(loggedIn(walt)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString(path(wanda, direct))))
                .andExpect(content().string(containsString("guillemot sighting")));
        mockMvc.perform(get("/search").param("q", "guillemot").with(loggedIn(account("searchvisitor"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No posts found.")));
    }

    @Test
    void hashtagPaginationKeepsTheHashPrefixAndShowsTheRemainingResults() throws Exception {
        post(wanda, String.join(" ", IntStream.range(10, 31)
                .mapToObj(number -> "#bird" + number).toList()), Visibility.PUBLIC);
        var first = mockMvc.perform(get("/search").param("q", "#bird").param("type", "hashtags"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var page = Jsoup.parse(first);
        assertThat(page.select(".search-tag")).hasSize(20);
        assertThat(page.select(".search-tag").eachText().getFirst()).isEqualTo("#bird");
        var more = page.select(".posts-more a").attr("href");

        var next = mockMvc.perform(get(URI.create(more)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var remaining = Jsoup.parse(next);
        assertThat(remaining.select(".search-tag").eachText()).containsExactly("#bird29", "#bird30");
        assertThat(remaining.select("#search-query").eachAttr("value")).containsExactly("#bird");
        assertThat(remaining.select(".posts-more")).isEmpty();
    }

    // Choosing between the page and the actor document

    @Test
    void servesTheProfilePageToClientsThatAcceptHtml() throws Exception {
        for (var accept : new String[]{BROWSER_ACCEPT, "text/html", "text/*", "*/*", "application/json, */*;q=0.1"}) {
            expectProfilePage(get("/users/wanda").header("Accept", accept));
        }
        expectProfilePage(get("/users/wanda"));
    }

    @Test
    void rejectsClientsThatCannotReadThePages() throws Exception {
        var status = post(wanda, "public text", Visibility.PUBLIC);
        for (var path : new String[]{"/users/wanda", path(wanda, status)}) {
            for (var accept : new String[]{"application/json", "image/png", "nonsense"}) {
                mockMvc.perform(get(path).header("Accept", accept)).andExpect(status().isNotAcceptable());
            }
        }
    }

    @Test
    void servesTheActorDocumentToActivityPubClients() throws Exception {
        for (var accept : new String[]{
                "application/activity+json",
                "application/ld+json; profile=\"https://www.w3.org/ns/activitystreams\"",
                "application/ld+json; profile=\"http://www.w3.org/ns/activitystreams\"",
                "application/ld+json; profile=\"https://www.w3.org/ns/activitystreams https://example.com/other\"",
                "application/ld+json",
                "application/activity+json, */*;q=0.1"}) {
            mockMvc.perform(get("/users/wanda").header("Accept", accept))
                    .andExpect(status().isOk())
                    .andExpect(header().stringValues("Vary", hasItem("Accept")))
                    .andExpect(jsonPath("$.preferredUsername").value("wanda"));
        }
    }

    @Test
    void allowsCrossOriginRequestsForBothRepresentations() throws Exception {
        mockMvc.perform(options("/users/wanda")
                        .header("Origin", "https://client.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));

        for (var accept : new String[]{"application/activity+json", "*/*"}) {
            mockMvc.perform(get("/users/wanda").header("Accept", accept).header("Origin", "https://client.example"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        }
    }

    @Test
    void returnsNotFoundForUnknownProfiles() throws Exception {
        for (var accept : new String[]{"text/html", "application/activity+json"}) {
            mockMvc.perform(get("/users/nobody").header("Accept", accept))
                    .andExpect(status().isNotFound())
                    .andExpect(header().stringValues("Vary", hasItem("Accept")));
        }
        mockMvc.perform(get("/users/not-valid")).andExpect(status().isNotFound());
    }

    // Stylesheet

    @Test
    void linksAStylesheetThatCanBeCachedForGood() throws Exception {
        var page = mockMvc.perform(get("/")).andReturn().getResponse().getContentAsString();
        var matcher = Pattern.compile("href=\"(/css/elysium-[0-9a-f]+\\.css)\"").matcher(page);
        assertThat(matcher.find()).isTrue();

        mockMvc.perform(get(matcher.group(1)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/css"))
                .andExpect(header().string("Cache-Control", containsString("immutable")));
    }

    // Front page

    @Test
    void frontPageShowsOnlyPublicStatuses() throws Exception {
        post(wanda, "public text", Visibility.PUBLIC);
        post(wanda, "unlisted text", Visibility.UNLISTED);
        post(wanda, "private text", Visibility.PRIVATE);
        post(wanda, "direct text", Visibility.DIRECT);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("elysium.example")))
                .andExpect(content().string(containsString("href=\"/users/wanda\"")))
                .andExpect(content().string(containsString("public text")))
                .andExpect(content().string(not(containsString("unlisted text"))))
                .andExpect(content().string(not(containsString("private text"))))
                .andExpect(content().string(not(containsString("direct text"))));
    }

    @Test
    void frontPageOffersLoggingInAndSigningUpWithNoStatusesOnlyToVisitors() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/login\"")))
                .andExpect(content().string(containsString("href=\"/signup\"")))
                .andExpect(content().string(containsString("No posts yet.")));
        mockMvc.perform(get("/").with(user("wanda")))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/login\""))));
    }

    // Profile

    @Test
    void profileShowsPublicAndUnlistedStatusesOnly() throws Exception {
        post(wanda, "public text", Visibility.PUBLIC);
        post(wanda, "unlisted text", Visibility.UNLISTED);
        post(wanda, "private text", Visibility.PRIVATE);
        post(wanda, "direct text", Visibility.DIRECT);
        post(walt, "text from walt", Visibility.PUBLIC);

        mockMvc.perform(get("/users/wanda"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("@wanda@elysium.example")))
                .andExpect(content().string(containsString("public text")))
                .andExpect(content().string(containsString("unlisted text")))
                .andExpect(content().string(not(containsString("private text"))))
                .andExpect(content().string(not(containsString("direct text"))))
                .andExpect(content().string(not(containsString("text from walt"))));
    }

    @Test
    void profileShowsPinsThatAnyoneCanSeeAboveItsFirstPage() throws Exception {
        var pinned = post(wanda, "pinned text", Visibility.PUBLIC);
        pins.pin(pinned.id(), wanda.id());
        pins.pin(post(wanda, "pinned private text", Visibility.PRIVATE).id(), wanda.id());
        var newer = post(wanda, "newer text", Visibility.PUBLIC);

        var page = mockMvc.perform(get("/users/wanda"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Pinned")))
                .andExpect(content().string(not(containsString("pinned private text"))))
                .andReturn().getResponse().getContentAsString();
        var pinsHeading = page.indexOf("Pinned</h2>");
        assertThat(pinsHeading).isPositive();
        assertThat(page.indexOf("pinned text")).isBetween(pinsHeading, page.indexOf("newer text"));
        assertThat(page.lastIndexOf("pinned text")).isGreaterThan(page.indexOf("newer text"));

        for (var laterPage : new String[]{"/users/wanda?max_id=" + newer.id(), "/users/wanda/with_replies"}) {
            mockMvc.perform(get(laterPage))
                    .andExpect(content().string(not(containsString("Pinned</h2>"))));
        }
    }

    @Test
    void profileShowsRepliesOnlyInItsTabWithReplies() throws Exception {
        var parent = post(walt, "parent text", Visibility.PUBLIC);
        reply(wanda, "reply text", parent);
        post(wanda, "plain text", Visibility.PUBLIC);

        mockMvc.perform(get("/users/wanda"))
                .andExpect(content().string(containsString("plain text")))
                .andExpect(content().string(not(containsString("reply text"))));
        mockMvc.perform(get("/users/wanda/with_replies"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("plain text")))
                .andExpect(content().string(containsString("reply text")));
    }

    @Test
    void profileMediaTabLeavesOutStatusesWithoutAttachments() throws Exception {
        post(wanda, "plain text", Visibility.PUBLIC);

        mockMvc.perform(get("/users/wanda/media"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("plain text"))))
                .andExpect(content().string(containsString("No posts to show.")));
    }

    // Feeds

    @Test
    void servesTheFeedToReadersWhateverTheyAccept() throws Exception {
        for (var accept : new String[]{"*/*", "application/rss+xml", "application/xml", "text/html"}) {
            mockMvc.perform(get("/users/wanda.rss").header("Accept", accept))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/rss+xml"))
                    .andExpect(header().string("Cache-Control", "max-age=60, public"));
        }
        mockMvc.perform(get("/users/wanda.rss")).andExpect(status().isOk());
        mockMvc.perform(head("/users/wanda.rss")).andExpect(status().isOk());
    }

    @Test
    void feedListsOnlyPublicAndUnlistedPostsThatArentReplies() throws Exception {
        var parent = post(walt, "parent text", Visibility.PUBLIC);
        post(wanda, "public text", Visibility.PUBLIC);
        post(wanda, "unlisted text", Visibility.UNLISTED);
        post(wanda, "private text", Visibility.PRIVATE);
        post(wanda, "direct text", Visibility.DIRECT);
        statuses.create(wanda.id(), new NewStatus(
                "local-only text", null, null, Visibility.PUBLIC, false, null, List.of(), null, null, null, true));
        reply(wanda, "reply text", parent);
        boosts.reblog(parent.id(), wanda.id(), Visibility.PUBLIC).orElseThrow();

        var feed = feed("/users/wanda.rss");
        assertThat(feed.select("item > description").eachText())
                .containsExactly("<p>unlisted text</p>", "<p>public text</p>");
        assertThat(feed.select("item > title")).isEmpty();
        assertThat(feed.select("item > dc|creator").eachText()).containsExactly("@wanda", "@wanda");
    }

    @Test
    void feedDescribesTheAccountAndEachPost() throws Exception {
        profiles.update(wanda.id(), ProfileChange.NONE.withDisplayName("Wanda <& \"W\">"));
        var status = statuses.create(wanda.id(), new NewStatus(
                "text with #Cats & <b>", "spoilers & such", null, Visibility.PUBLIC, false, null));

        var feed = feed("/users/wanda.rss");
        assertThat(feed.expectFirst("channel > title").text()).isEqualTo("Wanda <& \"W\">");
        assertThat(feed.expectFirst("channel > link").text()).isEqualTo("https://elysium.example/users/wanda");
        assertThat(feed.expectFirst("channel > atom|link").attr("href"))
                .isEqualTo("https://elysium.example/users/wanda.rss");
        var item = feed.expectFirst("item");
        assertThat(item.expectFirst("link").text()).isEqualTo(status.uri().toString());
        assertThat(item.expectFirst("guid").text()).isEqualTo(status.uri().toString());
        assertThat(item.expectFirst("guid").attr("isPermaLink")).isEqualTo("true");
        assertThat(item.expectFirst("pubDate").text()).endsWith("GMT");
        assertThat(item.expectFirst("title").text()).isEqualTo("spoilers & such");
        assertThat(item.expectFirst("dc|creator").text()).isEqualTo("Wanda <& \"W\">");
        assertThat(item.select("category").eachText()).containsExactly("cats");
        var description = item.expectFirst("description").text();
        assertThat(description).startsWith("<p>spoilers &amp; such</p><hr />");
        assertThat(Jsoup.parse(description).text()).contains("text with #Cats & <b>");
    }

    @Test
    void feedListsOnlyAMarkdownPostsRealHashtags() throws Exception {
        statuses.create(wanda.id(), new NewStatus(
                "`#include` and [a section](https://elysium.example/page#section) of #real", null, null,
                Visibility.PUBLIC, false, null, List.of(), null, null, null, false, ContentType.MARKDOWN));

        assertThat(feed("/users/wanda.rss").select("item > category").eachText()).containsExactly("real");
    }

    @Test
    void feedListsAttachmentsWithTheirAltText() throws Exception {
        var upload = attachments.upload(wanda.id(), new MediaUpload(
                new ByteArrayInputStream(TestImages.png(8, 8)), null, "a tiny square", null));
        statuses.create(wanda.id(), new NewStatus(
                "with an image", null, null, Visibility.PUBLIC, false, null, List.of(upload.id()), null, null, null,
                false));

        var media = feed("/users/wanda.rss").expectFirst("item > media|content");
        assertThat(media.attr("url")).startsWith("https://elysium.example/");
        assertThat(media.attr("type")).startsWith("image/");
        assertThat(media.expectFirst("media|description").text()).isEqualTo("a tiny square");
    }

    @Test
    void feedIsOnlyForActiveLocalAccounts() throws Exception {
        var sadie = account("sadie");
        actors.suspend(sadie.id());
        var dora = account("dora");
        actors.markDeleted(dora.id());

        for (var username : new String[]{"nobody", "sadie", "dora"}) {
            mockMvc.perform(get("/users/" + username + ".rss")).andExpect(status().isNotFound());
            mockMvc.perform(get("/users/" + username + ".atom")).andExpect(status().isNotFound());
            mockMvc.perform(get("/users/" + username + ".feed.json")).andExpect(status().isNotFound());
        }
    }

    @Test
    void servesTheAtomFeedToReadersWhateverTheyAccept() throws Exception {
        for (var accept : new String[]{"*/*", "application/atom+xml", "application/xml", "text/html"}) {
            mockMvc.perform(get("/users/wanda.atom").header("Accept", accept))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/atom+xml"))
                    .andExpect(header().string("Cache-Control", "max-age=60, public"));
        }
        mockMvc.perform(get("/users/wanda.atom")).andExpect(status().isOk());
        mockMvc.perform(head("/users/wanda.atom")).andExpect(status().isOk());
    }

    @Test
    void atomFeedDescribesTheAccountAndEachPost() throws Exception {
        profiles.update(wanda.id(), ProfileChange.NONE.withDisplayName("Wanda <& \"W\">"));
        var status = statuses.create(wanda.id(), new NewStatus(
                "text with #Cats & <b>", "spoilers & such", null, Visibility.PUBLIC, false, null));

        var feed = feed("/users/wanda.atom");
        assertThat(feed.expectFirst("feed > id").text()).isEqualTo("https://elysium.example/users/wanda");
        assertThat(feed.expectFirst("feed > title").text()).isEqualTo("Wanda <& \"W\">");
        assertThat(feed.expectFirst("feed > link[rel=self]").attr("href"))
                .isEqualTo("https://elysium.example/users/wanda.atom");
        assertThat(feed.expectFirst("feed > link[rel=alternate]").attr("href"))
                .isEqualTo("https://elysium.example/users/wanda");
        assertThat(feed.expectFirst("feed > updated").text()).isEqualTo(status.publishedAt().toString());
        var entry = feed.expectFirst("entry");
        assertThat(entry.expectFirst("id").text()).isEqualTo(status.uri().toString());
        assertThat(entry.expectFirst("link[rel=alternate]").attr("href")).isEqualTo(status.uri().toString());
        assertThat(entry.expectFirst("title").text()).isEqualTo("spoilers & such");
        assertThat(entry.expectFirst("published").text()).isEqualTo(status.publishedAt().toString());
        assertThat(entry.expectFirst("updated").text()).isEqualTo(status.publishedAt().toString());
        assertThat(entry.expectFirst("author > name").text()).isEqualTo("Wanda <& \"W\">");
        assertThat(entry.select("category").eachAttr("term")).containsExactly("cats");
        var content = entry.expectFirst("content[type=html]").text();
        assertThat(content).startsWith("<p>spoilers &amp; such</p><hr />");
        assertThat(Jsoup.parse(content).text()).contains("text with #Cats & <b>");
    }

    @Test
    void atomFeedListsOnlyPublicAndUnlistedPostsThatArentReplies() throws Exception {
        var parent = post(walt, "parent text", Visibility.PUBLIC);
        post(wanda, "public text", Visibility.PUBLIC);
        post(wanda, "private text", Visibility.PRIVATE);
        reply(wanda, "reply text", parent);
        boosts.reblog(parent.id(), wanda.id(), Visibility.PUBLIC).orElseThrow();

        assertThat(feed("/users/wanda.atom").select("entry > title").eachText()).containsExactly("public text");
    }

    @Test
    void atomEntryWithoutAWarningIsTitledByTheStartOfItsText() throws Exception {
        var words = "word ".repeat(30).strip();
        post(wanda, words, Visibility.PUBLIC);
        post(wanda, "a short post", Visibility.PUBLIC);

        var titles = feed("/users/wanda.atom").select("entry > title").eachText();
        assertThat(titles.getFirst()).isEqualTo("a short post");
        assertThat(titles.getLast()).endsWith("word…").hasSizeLessThanOrEqualTo(80);
        assertThat(words).startsWith(titles.getLast().replace("…", ""));
    }

    @Test
    void atomEntryIsUpdatedWhenItsPostIsEdited() throws Exception {
        var status = post(wanda, "first draft", Visibility.PUBLIC);
        post(wanda, "a newer post", Visibility.PUBLIC);
        var edited = statuses.edit(status.id(), wanda.id(), new StatusEdit("second draft", null, null, null))
                .orElseThrow();
        var editedAt = Objects.requireNonNull(edited.editedAt()).toString();

        var feed = feed("/users/wanda.atom");
        // The feed changed when the older post was edited, after the newest was published.
        assertThat(feed.expectFirst("feed > updated").text()).isEqualTo(editedAt);
        var entry = feed.select("entry").getLast();
        assertThat(entry.expectFirst("published").text()).isEqualTo(status.publishedAt().toString());
        assertThat(entry.expectFirst("updated").text()).isEqualTo(editedAt);
    }

    @Test
    void atomFeedListsAttachmentsAsEnclosures() throws Exception {
        var upload = attachments.upload(wanda.id(), new MediaUpload(
                new ByteArrayInputStream(TestImages.png(8, 8)), null, "a tiny square", null));
        statuses.create(wanda.id(), new NewStatus(
                "", null, null, Visibility.PUBLIC, false, null, List.of(upload.id()), null, null, null, false));

        var entry = feed("/users/wanda.atom").expectFirst("entry");
        assertThat(entry.expectFirst("title").text()).isEmpty();
        var enclosure = entry.expectFirst("link[rel=enclosure]");
        assertThat(enclosure.attr("href")).startsWith("https://elysium.example/");
        assertThat(enclosure.attr("type")).startsWith("image/");
        assertThat(enclosure.attr("length")).isNotEmpty();
        assertThat(enclosure.attr("title")).isEqualTo("a tiny square");
    }

    @Test
    void servesTheJsonFeedToReadersWhateverTheyAccept() throws Exception {
        for (var accept : new String[]{"*/*", "application/feed+json", "application/json", "text/html"}) {
            mockMvc.perform(get("/users/wanda.feed.json").header("Accept", accept))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/feed+json"))
                    .andExpect(header().string("Content-Type", containsString("charset=UTF-8")))
                    .andExpect(header().string("Cache-Control", "max-age=60, public"));
        }
        mockMvc.perform(get("/users/wanda.feed.json")).andExpect(status().isOk());
        mockMvc.perform(head("/users/wanda.feed.json")).andExpect(status().isOk());
    }

    @Test
    void jsonFeedDescribesTheAccountAndEachPost() throws Exception {
        profiles.update(wanda.id(), ProfileChange.NONE.withDisplayName("Wanda <& \"W\">"));
        var status = statuses.create(wanda.id(), new NewStatus(
                "text with #Cats & <b>", "spoilers & such", null, Visibility.PUBLIC, false, null));

        mockMvc.perform(get("/users/wanda.feed.json"))
                .andExpect(jsonPath("$.version").value("https://jsonfeed.org/version/1.1"))
                .andExpect(jsonPath("$.title").value("Wanda <& \"W\">"))
                .andExpect(jsonPath("$.home_page_url").value("https://elysium.example/users/wanda"))
                .andExpect(jsonPath("$.feed_url").value("https://elysium.example/users/wanda.feed.json"))
                .andExpect(jsonPath("$.authors[0].name").value("Wanda <& \"W\">"))
                .andExpect(jsonPath("$.items[0].id").value(status.uri().toString()))
                .andExpect(jsonPath("$.items[0].url").value(status.uri().toString()))
                .andExpect(jsonPath("$.items[0].title").value("spoilers & such"))
                .andExpect(jsonPath("$.items[0].content_html", startsWith("<p>spoilers &amp; such</p><hr />")))
                .andExpect(jsonPath("$.items[0].content_html", containsString("text with")))
                .andExpect(jsonPath("$.items[0].date_published").value(status.publishedAt().toString()))
                .andExpect(jsonPath("$.items[0].date_modified").value(status.publishedAt().toString()))
                .andExpect(jsonPath("$.items[0].authors[0].name").value("Wanda <& \"W\">"))
                .andExpect(jsonPath("$.items[0].tags", contains("cats")))
                .andExpect(jsonPath("$.items[0].attachments").doesNotExist());
    }

    @Test
    void jsonFeedListsOnlyPublicAndUnlistedPostsThatArentReplies() throws Exception {
        var parent = post(walt, "parent text", Visibility.PUBLIC);
        post(wanda, "public text", Visibility.PUBLIC);
        post(wanda, "unlisted text", Visibility.UNLISTED);
        post(wanda, "private text", Visibility.PRIVATE);
        reply(wanda, "reply text", parent);
        boosts.reblog(parent.id(), wanda.id(), Visibility.PUBLIC).orElseThrow();

        mockMvc.perform(get("/users/wanda.feed.json"))
                .andExpect(jsonPath("$.items[*].content_html", contains("<p>unlisted text</p>", "<p>public text</p>")))
                .andExpect(jsonPath("$.items[*].title").isEmpty())
                .andExpect(jsonPath("$.items[*].tags").isEmpty());
    }

    @Test
    void jsonFeedItemIsModifiedWhenItsPostIsEdited() throws Exception {
        var status = post(wanda, "first draft", Visibility.PUBLIC);
        var edited = statuses.edit(status.id(), wanda.id(), new StatusEdit("second draft", null, null, null))
                .orElseThrow();

        mockMvc.perform(get("/users/wanda.feed.json"))
                .andExpect(jsonPath("$.items[0].date_published").value(status.publishedAt().toString()))
                .andExpect(jsonPath("$.items[0].date_modified")
                        .value(Objects.requireNonNull(edited.editedAt()).toString()));
    }

    @Test
    void jsonFeedListsAttachments() throws Exception {
        var upload = attachments.upload(wanda.id(), new MediaUpload(
                new ByteArrayInputStream(TestImages.png(8, 8)), null, "a tiny square", null));
        statuses.create(wanda.id(), new NewStatus(
                "", null, null, Visibility.PUBLIC, false, null, List.of(upload.id()), null, null, null, false));

        mockMvc.perform(get("/users/wanda.feed.json"))
                .andExpect(jsonPath("$.items[0].attachments[0].url", startsWith("https://elysium.example/")))
                .andExpect(jsonPath("$.items[0].attachments[0].mime_type", startsWith("image/")))
                .andExpect(jsonPath("$.items[0].attachments[0].size_in_bytes").isNumber())
                .andExpect(jsonPath("$.items[0].attachments[0].title").value("a tiny square"));
    }

    @Test
    void profilePagesLinkTheirFeeds() throws Exception {
        for (var path : new String[]{"/users/wanda", "/users/wanda/with_replies", "/users/wanda/media"}) {
            var page = Jsoup.parse(mockMvc.perform(get(path)).andReturn().getResponse().getContentAsString());
            assertThat(page.expectFirst("head link[rel=alternate][type=application/rss+xml]").attr("href"))
                    .isEqualTo("/users/wanda.rss");
            assertThat(page.expectFirst("head link[rel=alternate][type=application/atom+xml]").attr("href"))
                    .isEqualTo("/users/wanda.atom");
            assertThat(page.expectFirst("head link[rel=alternate][type=application/feed+json]").attr("href"))
                    .isEqualTo("/users/wanda.feed.json");
        }
        assertThat(Jsoup.parse(mockMvc.perform(get("/")).andReturn().getResponse().getContentAsString())
                .select("link[rel=alternate]")).isEmpty();
    }

    @Test
    void profileShowsItsCounts() throws Exception {
        var cora = account("cora");
        var cole = account("cole");
        follows.follow(cole, cora);
        post(cora, "first", Visibility.PUBLIC);
        post(cora, "second", Visibility.UNLISTED);
        post(cora, "hidden", Visibility.PRIVATE);

        mockMvc.perform(get("/users/cora"))
                .andExpect(content().string(containsString("<strong>2</strong> <span>Posts</span>")))
                .andExpect(content().string(containsString("<strong>0</strong> <span>Following</span>")))
                .andExpect(content().string(containsString("<strong>1</strong> <span>Followers</span>")));
    }

    @Test
    void statusesShowTheirAuthorsDisplayName() throws Exception {
        // An account of its own, so that its name doesn't change the other tests' pages.
        var dana = account("dana");
        profiles.update(dana.id(), ProfileChange.NONE.withDisplayName("Dana D"));
        post(dana, "public text", Visibility.PUBLIC);

        mockMvc.perform(get("/"))
                .andExpect(content().string(containsString(">Dana D</a>")));
    }

    @Test
    void showsALocalOnlyStatusOnlyToAccountsLoggedInHere() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "local-only text", null, null, Visibility.PUBLIC, false, null, List.of(), null, null, null, true));

        mockMvc.perform(get(path(wanda, status))).andExpect(status().isNotFound());
        mockMvc.perform(get(path(wanda, status)).with(loggedIn(walt)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("local-only text")))
                .andExpect(content().string(containsString("Only visible to people on this server")));
        for (var page : new String[]{"/users/wanda", "/"}) {
            mockMvc.perform(get(page)).andExpect(content().string(not(containsString("local-only text"))));
        }
    }

    @Test
    void profilePagesThroughOlderStatuses() throws Exception {
        // One more than a profile page shows.
        for (var i = 0; i < 21; i++) {
            post(wanda, "post number " + i + ".", Visibility.PUBLIC);
        }
        var oldest = "post number 0.";

        var firstPage = mockMvc.perform(get("/users/wanda"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(oldest))))
                .andExpect(content().string(containsString("max_id=")))
                .andReturn().getResponse().getContentAsString();

        var cursor = firstPage.substring(firstPage.indexOf("max_id=") + "max_id=".length()).split("\"")[0];
        mockMvc.perform(get("/users/wanda").param("max_id", cursor))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(oldest)))
                .andExpect(content().string(not(containsString("max_id="))));
    }

    @Test
    void profileReturnsNotFoundForAMalformedCursor() throws Exception {
        for (var cursor : new String[]{"nonsense", "", "1-1-1-1-1"}) {
            mockMvc.perform(get("/users/wanda").param("max_id", cursor))
                    .andExpect(status().isNotFound());
        }
    }

    // Status

    @Test
    void showsPublicAndUnlistedStatuses() throws Exception {
        for (var visibility : new Visibility[]{Visibility.PUBLIC, Visibility.UNLISTED}) {
            var status = post(wanda, "visible text", visibility);
            mockMvc.perform(get(path(wanda, status)))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                    .andExpect(content().string(containsString("visible text")))
                    .andExpect(content().string(containsString(
                            "datetime=\"" + status.publishedAt() + "\"")));
        }
    }

    @Test
    void showsAFollowersOnlyStatusToItsAuthorFollowersAndMentionedAccounts() throws Exception {
        var petra = account("petra");
        var fern = account("fern");
        follows.follow(fern, petra);
        var status = post(petra, "@walt followers text", Visibility.PRIVATE);

        for (var viewer : new Actor[]{petra, fern, walt}) {
            mockMvc.perform(get(path(petra, status)).with(loggedIn(viewer)))
                    .andExpect(status().isOk())
                    // Spring Security's default, which keeps a page that depends on who's logged in out of shared caches.
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(content().string(containsString("followers text")))
                    .andExpect(content().string(containsString("Only visible to followers")));
        }
        mockMvc.perform(get(path(petra, status)).with(loggedIn(wanda))).andExpect(status().isNotFound());
        mockMvc.perform(get(path(petra, status))).andExpect(status().isNotFound());
    }

    @Test
    void showsADirectStatusOnlyToItsAuthorAndMentionedAccounts() throws Exception {
        var petra = account("petra");
        var fern = account("fern");
        follows.follow(fern, petra);
        var status = post(petra, "@walt direct text", Visibility.DIRECT);

        for (var viewer : new Actor[]{petra, walt}) {
            mockMvc.perform(get(path(petra, status)).with(loggedIn(viewer)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("direct text")))
                    .andExpect(content().string(containsString("Only visible to mentioned accounts")));
        }
        for (var viewer : new Actor[]{fern, wanda}) {
            mockMvc.perform(get(path(petra, status)).with(loggedIn(viewer))).andExpect(status().isNotFound());
        }
        mockMvc.perform(get(path(petra, status))).andExpect(status().isNotFound());
    }

    @Test
    void aBoostOfAFollowersOnlyStatusLeadsToItForAFollower() throws Exception {
        var petra = account("petra");
        var fern = account("fern");
        follows.follow(fern, petra);
        var status = post(petra, "followers text", Visibility.PRIVATE);
        var boost = boosts.reblog(status.id(), petra.id(), Visibility.PUBLIC).orElseThrow();

        mockMvc.perform(get(path(petra, boost)).with(loggedIn(fern)))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", status.uri().toString()));
        mockMvc.perform(get(path(petra, boost))).andExpect(status().isNotFound());
    }

    @Test
    void aPublicStatusPageHasNoVisibilityNotice() throws Exception {
        var status = post(wanda, "visible text", Visibility.PUBLIC);

        mockMvc.perform(get(path(wanda, status)).with(loggedIn(wanda)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Only visible to"))));
    }

    @Test
    void hidesAStatusFromAFollowerItMentionsWhomItsAuthorBlocks() throws Exception {
        // Accounts of its own, since a block outlasts the test and would stop the others following.
        var pia = account("pia");
        var finn = account("finn");
        follows.follow(finn, pia);
        var status = post(pia, "@finn followers text", Visibility.PRIVATE);
        blocks.block(pia, finn);

        mockMvc.perform(get(path(pia, status)).with(loggedIn(finn))).andExpect(status().isNotFound());
    }

    @Test
    void aLoginSessionDoesNotRevealPrivateStatusesOnTheProfile() throws Exception {
        post(wanda, "hidden text", Visibility.PRIVATE);

        mockMvc.perform(get("/users/wanda").with(loggedIn(wanda)))
                .andExpect(content().string(not(containsString("hidden text"))));
    }

    @Test
    void showsAVisibleParentAboveTheStatus() throws Exception {
        var parent = post(walt, "text from walt", Visibility.PUBLIC);
        var reply = reply(wanda, "reply to walt", parent);

        mockMvc.perform(get(path(wanda, reply)))
                .andExpect(content().string(stringContainsInOrder("text from walt", "reply to walt")))
                .andExpect(content().string(containsString("href=\"" + path(walt, parent) + "\"")));
    }

    @Test
    void showsAHiddenParentOnlyToAViewerWhoCanSeeIt() throws Exception {
        var parent = post(wanda, "hidden text", Visibility.PRIVATE);
        var reply = reply(wanda, "reply to myself", parent);

        mockMvc.perform(get(path(wanda, reply)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("hidden text"))))
                .andExpect(content().string(not(containsString(parent.id().toString()))));
        mockMvc.perform(get(path(wanda, reply)).with(loggedIn(wanda)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("hidden text")))
                .andExpect(content().string(containsString("href=\"" + path(wanda, parent) + "\"")));
    }

    @Test
    void showsRepliesBelowTheStatusAsThreads() throws Exception {
        var root = post(wanda, "the first post", Visibility.PUBLIC);
        var reply = reply(walt, "a reply from walt", root);
        reply(wanda, "an answer to walt", reply);
        reply(wanda, "another reply", root);

        mockMvc.perform(get(path(wanda, root)))
                .andExpect(content().string(stringContainsInOrder(
                        "the first post", "a reply from walt", "an answer to walt", "class=\"posts thread\"",
                        "another reply")));
    }

    @Test
    void saysWhatAReplyAnswersWhenItIsNotThePostAboveIt() throws Exception {
        var root = post(wanda, "the first post", Visibility.PUBLIC);
        var reply = reply(walt, "a reply from walt", root);
        reply(wanda, "an answer to walt", reply);
        reply(wanda, "a second answer to walt", reply);

        var page = mockMvc.perform(get(path(wanda, root))).andReturn().getResponse().getContentAsString();

        assertThat(page).containsSubsequence(
                "a reply from walt", "an answer to walt", "Replying to", "href=\"/users/walt\"", "@walt",
                "a second answer to walt");
        assertThat(page.split("Replying to", -1)).hasSize(2);
    }

    @Test
    void breaksTheThreadWhereAParentIsHidden() throws Exception {
        // Accounts of their own, since a block outlasts the test.
        var vera = account("vera");
        var otto = account("otto");
        var first = post(wanda, "the first post", Visibility.PUBLIC);
        var hidden = reply(vera, "a reply from vera", first);
        var last = reply(wanda, "an answer to vera", hidden);
        blocks.block(otto, vera);

        var page = mockMvc.perform(get(path(wanda, last)).with(loggedIn(otto)))
                .andReturn().getResponse().getContentAsString();

        assertThat(page).containsSubsequence("the first post", "Replying to", "a post that isn't shown", "an answer to vera");
        assertThat(page).doesNotContain("a reply from vera", "@vera", "post-continues");
        mockMvc.perform(get(path(wanda, last)))
                .andExpect(content().string(containsString("post-continues")))
                .andExpect(content().string(not(containsString("Replying to"))));
    }

    @Test
    void showsTheStatusAQuoteQuotesInABox() throws Exception {
        var quoted = post(walt, "text being quoted", Visibility.PUBLIC);
        var quote = statuses.create(wanda.id(), new NewStatus(
                "quoting walt", null, null, Visibility.PUBLIC, false, null, List.of(), quoted.id(), null));

        mockMvc.perform(get(path(wanda, quote)))
                .andExpect(content().string(stringContainsInOrder(
                        "quoting walt", "class=\"post-quote\"", "text being quoted")));
        mockMvc.perform(get("/users/wanda"))
                .andExpect(content().string(stringContainsInOrder("class=\"post-quote\"", "text being quoted")));
    }

    @Test
    void leavesOutAQuotedStatusWhoseAuthorTheViewerBlocked() throws Exception {
        // Accounts of its own, since a block outlasts the test.
        var wendy = account("wendy");
        var vic = account("vic");
        var quoted = post(wendy, "text from wendy", Visibility.PUBLIC);
        var quote = statuses.create(wanda.id(), new NewStatus(
                "quoting wendy", null, null, Visibility.PUBLIC, false, null, List.of(), quoted.id(), null));
        blocks.block(vic, wendy);

        mockMvc.perform(get(path(wanda, quote)).with(loggedIn(vic)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("quoting wendy")))
                .andExpect(content().string(not(containsString("text from wendy"))));
    }

    // Followers

    @Test
    void followersCollectionCanBeReadFromAnyOrigin() throws Exception {
        mockMvc.perform(get("/users/wanda/followers").accept(ACTIVITY_JSON).header("Origin", "https://other.example"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "*"));
    }

    @Test
    void followersCollectionHasNoWebPage() throws Exception {
        mockMvc.perform(get("/users/wanda/followers").accept(MediaType.ALL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("OrderedCollection"));
        mockMvc.perform(get("/users/wanda/followers").accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotAcceptable());
    }

    @Test
    void followersCollectionOfAnUnknownUserIsNotFound() throws Exception {
        mockMvc.perform(get("/users/nobody/followers").accept(ACTIVITY_JSON)).andExpect(status().isNotFound());
    }

    // Status objects

    @Test
    void servesAPublicStatusAsANote() throws Exception {
        var status = post(wanda, "See https://example.com/page", Visibility.PUBLIC);

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(ACTIVITY_JSON))
                .andExpect(jsonPath("$['@context'][0]").value("https://www.w3.org/ns/activitystreams"))
                .andExpect(jsonPath("$['@context'][1].sensitive").value("as:sensitive"))
                .andExpect(jsonPath("$.id").value(status.uri().toString()))
                .andExpect(jsonPath("$.type").value("Note"))
                .andExpect(jsonPath("$.attributedTo").value(wanda.uri().toString()))
                .andExpect(jsonPath("$.url").value(status.uri().toString()))
                .andExpect(jsonPath("$.published")
                        .value(status.publishedAt().truncatedTo(ChronoUnit.SECONDS).toString()))
                .andExpect(jsonPath("$.to.length()").value(1))
                .andExpect(jsonPath("$.to[0]").value(PUBLIC_COLLECTION))
                .andExpect(jsonPath("$.cc.length()").value(1))
                .andExpect(jsonPath("$.cc[0]").value(wanda.uri() + "/followers"))
                .andExpect(jsonPath("$.content").value(status.content()))
                .andExpect(jsonPath("$.content").value(containsString("<a href=\"https://example.com/page\"")))
                .andExpect(jsonPath("$.sensitive").value(false))
                .andExpect(jsonPath("$.summary").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.inReplyTo").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.contentMap").doesNotHaveJsonPath());
    }

    @Test
    void addressesAnUnlistedNoteDifferently() throws Exception {
        var status = post(wanda, "unlisted text", Visibility.UNLISTED);

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.to.length()").value(1))
                .andExpect(jsonPath("$.to[0]").value(wanda.uri() + "/followers"))
                .andExpect(jsonPath("$.cc.length()").value(1))
                .andExpect(jsonPath("$.cc[0]").value(PUBLIC_COLLECTION));
    }

    @Test
    void doesNotServePrivateOrDirectStatusesAsNotes() throws Exception {
        for (var visibility : new Visibility[]{Visibility.PRIVATE, Visibility.DIRECT}) {
            var status = post(wanda, "hidden text", visibility);

            mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                    .andExpect(status().isNotFound())
                    .andExpect(content().string(not(containsString("hidden text"))));
        }
    }

    @Test
    void servesATombstoneForADeletedStatusThatAnyoneCouldSee() throws Exception {
        for (var visibility : new Visibility[]{Visibility.PUBLIC, Visibility.UNLISTED}) {
            var status = post(wanda, "deleted text", visibility);
            statuses.delete(status.id(), wanda.id());

            mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                    .andExpect(status().isGone())
                    .andExpect(content().contentTypeCompatibleWith(ACTIVITY_JSON))
                    .andExpect(jsonPath("$['@context']").value("https://www.w3.org/ns/activitystreams"))
                    .andExpect(jsonPath("$.id").value(status.uri().toString()))
                    .andExpect(jsonPath("$.type").value("Tombstone"))
                    .andExpect(jsonPath("$.formerType").value("Note"))
                    .andExpect(jsonPath("$.deleted").isString())
                    .andExpect(content().string(not(containsString("deleted text"))));
        }
    }

    @Test
    void aDeletedFollowersOnlyOrDirectStatusLooksLikeItNeverExisted() throws Exception {
        for (var visibility : new Visibility[]{Visibility.PRIVATE, Visibility.DIRECT}) {
            var status = post(wanda, "deleted text", visibility);
            statuses.delete(status.id(), wanda.id());

            mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON)).andExpect(status().isNotFound());
        }
    }

    @Test
    void aTombstoneIsOnlyServedUnderItsAuthor() throws Exception {
        var status = post(wanda, "deleted text", Visibility.PUBLIC);
        statuses.delete(status.id(), wanda.id());

        mockMvc.perform(get(path(walt, status)).accept(ACTIVITY_JSON)).andExpect(status().isNotFound());
    }

    @Test
    void aDeletedStatusHasNoPage() throws Exception {
        var status = post(wanda, "deleted text", Visibility.PUBLIC);
        statuses.delete(status.id(), wanda.id());

        mockMvc.perform(get(path(wanda, status)).accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("deleted text"))));
    }

    @Test
    void statusIsOnlyServedUnderItsAuthorAsAPageOrANote() throws Exception {
        var status = post(wanda, "text from wanda", Visibility.PUBLIC);

        for (var accept : new MediaType[]{MediaType.TEXT_HTML, ACTIVITY_JSON}) {
            mockMvc.perform(get(path(walt, status)).accept(accept)).andExpect(status().isNotFound());
            mockMvc.perform(get("/users/nobody/statuses/" + status.id()).accept(accept))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/users/WANDA/statuses/" + status.id()).accept(accept))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(accept));
        }
    }

    @Test
    void returnsNotFoundForUnknownAndMalformedStatusIds() throws Exception {
        for (var id : new String[]{UUID.randomUUID().toString(), "nonsense", "1-1-1-1-1"}) {
            mockMvc.perform(get("/users/wanda/statuses/" + id)).andExpect(status().isNotFound());
            mockMvc.perform(get("/users/wanda/statuses/" + id).accept(ACTIVITY_JSON))
                    .andExpect(status().isNotFound())
                    .andExpect(header().stringValues("Vary", hasItem("Accept")));
        }
    }

    @Test
    void noteLinksToAVisibleParentAndAddressesItsAuthor() throws Exception {
        var parent = post(walt, "text from walt", Visibility.UNLISTED);
        var reply = reply(wanda, "reply to walt", parent);

        mockMvc.perform(get(path(wanda, reply)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.inReplyTo").value(parent.uri().toString()))
                .andExpect(jsonPath("$.cc", hasItem(walt.uri().toString())));
    }

    @Test
    void noteDoesNotAddressItsOwnAuthor() throws Exception {
        var parent = post(wanda, "first", Visibility.PUBLIC);
        var reply = reply(wanda, "second", parent);

        mockMvc.perform(get(path(wanda, reply)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.inReplyTo").value(parent.uri().toString()))
                .andExpect(jsonPath("$.cc.length()").value(1))
                .andExpect(jsonPath("$.cc[0]").value(wanda.uri() + "/followers"));
    }

    @Test
    void noteLeavesOutAHiddenOrDeletedParent() throws Exception {
        var hidden = post(wanda, "hidden text", Visibility.PRIVATE);
        var deleted = post(walt, "text from walt", Visibility.PUBLIC);
        var toHidden = reply(wanda, "reply to myself", hidden);
        var toDeleted = reply(wanda, "reply to walt", deleted);
        statuses.delete(deleted.id(), walt.id());

        for (var reply : new Status[]{toHidden, toDeleted}) {
            mockMvc.perform(get(path(wanda, reply)).accept(ACTIVITY_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.inReplyTo").doesNotHaveJsonPath())
                    .andExpect(content().string(not(containsString(hidden.id().toString()))));
        }
    }

    @Test
    void noteIncludesContentWarningsAsPlainText() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "behind a warning", "Tom & Jerry", null, Visibility.PUBLIC, false, null));

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.summary").value("Tom & Jerry"))
                .andExpect(jsonPath("$.sensitive").value(true));
    }

    @Test
    void noteCanBeSensitiveWithoutAContentWarning() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "marked sensitive", null, null, Visibility.PUBLIC, true, null));

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.sensitive").value(true))
                .andExpect(jsonPath("$.summary").doesNotHaveJsonPath());
    }

    @Test
    void noteIncludesTheContentUnderItsLanguage() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "bonjour", null, "fr", Visibility.PUBLIC, false, null));

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.contentMap.fr").value(status.content()));
    }

    @Test
    void noteIncludesEachOfItsLanguages() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "hello", "careful", "en", Visibility.PUBLIC, false, null, List.of(), null, null, null, false,
                ContentType.PLAIN, null, List.of(new NewTranslation("fr", "bonjour", null))));

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.content").value("<p>hello</p>"))
                .andExpect(jsonPath("$.contentMap.en").value("<p>hello</p>"))
                .andExpect(jsonPath("$.contentMap.fr").value("<p>bonjour</p>"))
                .andExpect(jsonPath("$.summary").value("careful"))
                .andExpect(jsonPath("$.summaryMap.en").value("careful"))
                // The author didn't write it in French, but it mustn't be lost there.
                .andExpect(jsonPath("$.summaryMap.fr").value("careful"));
    }

    @Test
    void noteHasNoSummaryMapWithoutAContentWarning() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "bonjour", null, "fr", Visibility.PUBLIC, false, null));

        mockMvc.perform(get(path(wanda, status)).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.summaryMap").doesNotHaveJsonPath());
    }

    @Test
    void choosesBetweenTheStatusPageAndTheNote() throws Exception {
        var status = post(wanda, "public text", Visibility.PUBLIC);

        // The actor document, which declares the same types, is tried with every form of them.
        for (var accept : new String[]{"application/activity+json", "application/activity+json, */*;q=0.1"}) {
            mockMvc.perform(get(path(wanda, status)).header("Accept", accept))
                    .andExpect(status().isOk())
                    .andExpect(header().stringValues("Vary", hasItem("Accept")))
                    .andExpect(jsonPath("$.type").value("Note"));
        }
        for (var accept : new String[]{BROWSER_ACCEPT, "text/html", "*/*"}) {
            mockMvc.perform(get(path(wanda, status)).header("Accept", accept))
                    .andExpect(status().isOk())
                    .andExpect(header().stringValues("Vary", hasItem("Accept")))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
        }
    }

    @Test
    void allowsCrossOriginAndHeadRequestsForStatusUrls() throws Exception {
        var status = post(wanda, "public text", Visibility.PUBLIC);

        mockMvc.perform(options(path(wanda, status))
                        .header("Origin", "https://client.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        // A browser asks before sending this Accept header, because of its quotes and colons.
        mockMvc.perform(options(path(wanda, status))
                        .header("Origin", "https://client.example")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "accept"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "*"));
        for (var accept : new String[]{"application/activity+json", "*/*"}) {
            mockMvc.perform(get(path(wanda, status)).header("Accept", accept).header("Origin", "https://client.example"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        }
        mockMvc.perform(head(path(wanda, status)).accept(ACTIVITY_JSON)).andExpect(status().isOk());
    }

    // Rendering

    @Test
    void escapesStatusTextAndContentWarnings() throws Exception {
        var status = statuses.create(wanda.id(), new NewStatus(
                "<script>alert('text')</script>", "<script>alert('warning')</script>", null, Visibility.PUBLIC, false, null));

        mockMvc.perform(get(path(wanda, status)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;")));
    }

    @Test
    void keepsLinksInStatusText() throws Exception {
        var status = post(wanda, "See https://example.com/page", Visibility.PUBLIC);

        mockMvc.perform(get(path(wanda, status)))
                .andExpect(content().string(containsString("<a href=\"https://example.com/page\"")));
    }

    @Test
    void foldsContentWarningsAndSensitiveMedia() throws Exception {
        var warned = statuses.create(wanda.id(), new NewStatus(
                "behind a warning", "Spoilers", null, Visibility.PUBLIC, false, null));
        var sensitiveText = statuses.create(wanda.id(), new NewStatus(
                "marked sensitive", null, null, Visibility.PUBLIC, true, null));
        var sensitiveMedia = withImage("a sensitive picture", true);
        var plain = post(wanda, "nothing to hide", Visibility.PUBLIC);

        var warnedPage = page(get(path(wanda, warned)));
        assertThat(warnedPage.select(".post-main details:not([open]) > summary").text()).isEqualTo("Spoilers");
        assertThat(warnedPage.select(".post-main details .post-content").text()).isEqualTo("behind a warning");
        // Being marked sensitive only hides media, as on Mastodon, so a status without any shows as it is.
        var sensitiveTextPage = page(get(path(wanda, sensitiveText)));
        assertThat(sensitiveTextPage.select(".post-main details")).isEmpty();
        assertThat(sensitiveTextPage.select(".post-main .post-content").text()).isEqualTo("marked sensitive");
        var sensitiveMediaPage = page(get(path(wanda, sensitiveMedia)));
        assertThat(sensitiveMediaPage.select(".post-main details.post-media:not([open]) > summary").text())
                .isEqualTo("Sensitive media");
        assertThat(sensitiveMediaPage.select(".post-main details.post-media img")).hasSize(1);
        assertThat(sensitiveMediaPage.select(".post-main > div > .post-content").text())
                .isEqualTo("a sensitive picture");
        mockMvc.perform(get(path(wanda, plain)))
                .andExpect(content().string(not(containsString("<details"))));
    }

    @Test
    void followsTheLoggedInViewersReadingPreferences() throws Exception {
        var reader = account("reader");
        var warned = statuses.create(wanda.id(), new NewStatus(
                "behind a warning", "Spoilers", null, Visibility.PUBLIC, false, null));
        var sensitive = withImage("a sensitive picture", true);
        var unmarked = withImage("an ordinary picture", false);

        readingPreferences.set(reader.id(), new Reading(MediaDisplay.SHOW_ALL, true));
        assertThat(page(get(path(wanda, warned)).with(loggedIn(reader))).select(".post-main details[open] > summary")
                .text()).isEqualTo("Spoilers");
        var shown = page(get(path(wanda, sensitive)).with(loggedIn(reader)));
        assertThat(shown.select(".post-main details")).isEmpty();
        assertThat(shown.select(".post-main .post-attachments img")).hasSize(1);
        // Someone who isn't logged in still gets the defaults.
        assertThat(page(get(path(wanda, sensitive))).select(".post-main details.post-media")).hasSize(1);

        readingPreferences.set(reader.id(), new Reading(MediaDisplay.HIDE_ALL, false));
        assertThat(page(get(path(wanda, warned)).with(loggedIn(reader))).select(".post-main details[open]")).isEmpty();
        assertThat(page(get(path(wanda, unmarked)).with(loggedIn(reader)))
                .select(".post-main details.post-media > summary").text()).isEqualTo("Media");
        assertThat(page(get(path(wanda, unmarked))).select(".post-main details")).isEmpty();
    }

    @Test
    void marksTheLanguageOfAStatusAndDoesNotAssumeOneItLacks() throws Exception {
        var french = statuses.create(wanda.id(), new NewStatus(
                "bonjour", null, "fr", Visibility.PUBLIC, false, null));
        var unknown = post(wanda, "no language set", Visibility.PUBLIC);

        mockMvc.perform(get(path(wanda, french)))
                .andExpect(content().string(containsString("lang=\"fr\"")));
        mockMvc.perform(get(path(wanda, unknown)))
                .andExpect(content().string(containsString("lang=\"und\"")));
    }

    @Test
    void profileDoesNotCountPostsItCannotShow() throws Exception {
        post(wanda, "private text", Visibility.PRIVATE);

        mockMvc.perform(get("/users/wanda"))
                .andExpect(content().string(containsString("No posts to show.")))
                .andExpect(content().string(not(containsString("Posts:"))));
    }

    private void expectProfilePage(MockHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().stringValues("Vary", hasItem("Accept")))
                .andExpect(content().string(containsString("@wanda@elysium.example")));
    }

    private Document feed(String path) throws Exception {
        var body = mockMvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Jsoup.parse(body, "", Parser.xmlParser());
    }

    private Actor account(String username) {
        actors.createLocalIfAbsent(username, actor -> {
        });
        return actors.findLocalByUsername(username).orElseThrow();
    }

    private Status withImage(String text, boolean sensitive) throws Exception {
        var upload = attachments.upload(wanda.id(), new MediaUpload(
                new ByteArrayInputStream(TestImages.png(8, 8)), null, null, null));
        return statuses.create(wanda.id(), new NewStatus(
                text, null, null, Visibility.PUBLIC, sensitive, null, List.of(upload.id()), null, null, null, false));
    }

    private Document page(MockHttpServletRequestBuilder request) throws Exception {
        return Jsoup.parse(mockMvc.perform(request.accept(MediaType.TEXT_HTML)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private Status post(Actor author, String text, Visibility visibility) {
        return statuses.create(author.id(), new NewStatus(text, null, null, visibility, false, null));
    }

    private Status reply(Actor author, String text, Status parent) {
        return statuses.create(author.id(), new NewStatus(text, null, null, Visibility.PUBLIC, false, parent.id()));
    }

    /**
     * A login session, whose name is the account's ID, as a real login's is.
     */
    private static RequestPostProcessor loggedIn(Actor actor) {
        return user(actor.id().toString());
    }

    private static String path(Actor author, Status status) {
        return "/users/" + author.username() + "/statuses/" + status.id();
    }
}
