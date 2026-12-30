package dev.biribiri.elysium.backup;

import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestImages;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.backup.internal.BackupFiles;
import dev.biribiri.elysium.content.BookmarkService;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.LikeService;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.MediaUpload;
import dev.biribiri.elysium.content.NewStatus;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.graph.FollowService;
import dev.biribiri.elysium.graph.MuteService;
import dev.biribiri.elysium.jobs.PermanentJobFailure;
import dev.biribiri.elysium.media.MediaFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.StreamSupport;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The job is off here, so that tests make backups themselves. The media directory is its own, since the cleanup in another
 * test class's context would remove archives that its database doesn't have.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example",
        "elysium.media.directory=build/test-media-backups",
        "elysium.jobs.worker-enabled=false"})
@AutoConfigureMockMvc
class BackupsIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String API = "/api/v1/pleroma/backups";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private ActorService actors;
    @Autowired
    private StatusService statuses;
    @Autowired
    private BoostService boosts;
    @Autowired
    private LikeService likes;
    @Autowired
    private BookmarkService bookmarks;
    @Autowired
    private MediaAttachments attachments;
    @Autowired
    private MediaFiles media;
    @Autowired
    private FollowService follows;
    @Autowired
    private MuteService mutes;
    @Autowired
    private Backups backups;
    @Autowired
    private BackupFiles files;

    @BeforeEach
    void setUp() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @Test
    void theArchiveHasEverythingAndLinksToItsOwnFiles() throws Exception {
        var alice = signUp();
        var id = alice.actor().id();
        var bob = account();
        var token = TestOAuth.userToken(mockMvc, alice.actor().username(), PASSWORD, "write:accounts");
        mockMvc.perform(multipart("/api/v1/accounts/update_credentials")
                        .file(new MockMultipartFile("avatar", "a.png", "image/png", TestImages.png(20, 20)))
                        .with(request -> {
                            request.setMethod("PATCH");
                            return request;
                        })
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        var picture = upload(id);
        var posts = List.of(
                write(id, "public", Visibility.PUBLIC, false, picture),
                write(id, "private", Visibility.PRIVATE, false),
                write(id, "direct", Visibility.DIRECT, false),
                write(id, "local", Visibility.PUBLIC, true));
        var bobs = write(bob.id(), "bob's", Visibility.PUBLIC, false);
        boosts.reblog(bobs.id(), id, Visibility.PUBLIC);
        likes.favourite(bobs.id(), id);
        bookmarks.bookmark(posts.getFirst().id(), id);
        follows.follow(alice.actor(), bob);
        // Its boost stays in the archive, though it's hidden from timelines.
        mutes.mute(id, bob.id(), true, Optional.empty());

        var archive = unzip(makeBackup(alice.actor()));

        var actor = json(archive, "actor.json");
        assertThat(actor.path("id").asString()).isEqualTo(alice.actor().uri().toString());
        for (var link : List.of(actor.path("outbox"), actor.path("likes"), actor.path("bookmarks"),
                actor.path("icon").path("url"))) {
            assertThat(archive).containsKey(link.asString());
        }
        assertThat(new String(archive.get("actor.json"), StandardCharsets.UTF_8)).doesNotContain("PRIVATE KEY");

        var outbox = json(archive, "outbox.json");
        assertThat(outbox.path("totalItems").asInt()).isEqualTo(5);
        var items = items(outbox);
        assertThat(items.stream().filter(item -> item.path("type").asString().equals("Create"))
                .map(item -> item.path("object").path("id").asString()))
                .containsExactlyInAnyOrderElementsOf(posts.stream().map(post -> post.uri().toString()).toList());
        assertThat(items.stream().filter(item -> item.path("type").asString().equals("Announce"))
                .map(item -> item.path("object").asString()))
                .containsExactly(bobs.uri().toString());
        var attached = items.stream().flatMap(item -> items(item.path("object").path("attachment")).stream()).toList();
        assertThat(attached).singleElement().satisfies(document -> assertThat(archive.get(document.path("url").asString()))
                .isNotEmpty());

        assertThat(items(json(archive, "likes.json")).stream().map(JsonNode::asString)).containsExactly(bobs.uri().toString());
        assertThat(items(json(archive, "bookmarks.json")).stream().map(JsonNode::asString))
                .containsExactly(posts.getFirst().uri().toString());
        for (var list : List.of("following_accounts.csv", "muted_accounts.csv")) {
            assertThat(new String(archive.get(list), StandardCharsets.UTF_8)).contains(bob.username());
        }
        assertThat(archive).containsKey("blocked_accounts.csv");
        assertThat(backups.list(id).getFirst().processedNumber()).isEqualTo(5);
    }

    @Test
    void readsMoreThanOnePage() throws Exception {
        var alice = signUp().actor();
        for (var i = 0; i < 101; i++) {
            var post = write(alice.id(), "post " + i, Visibility.PUBLIC, false);
            likes.favourite(post.id(), alice.id());
            bookmarks.bookmark(post.id(), alice.id());
        }

        var archive = unzip(makeBackup(alice));

        for (var name : List.of("outbox.json", "likes.json", "bookmarks.json")) {
            assertThat(items(json(archive, name))).as(name).hasSize(101).doesNotHaveDuplicates();
        }
    }

    @Test
    void aMissingMediaFileIsLeftOut() throws Exception {
        var alice = signUp().actor();
        var picture = upload(alice.id());
        var post = write(alice.id(), "a picture", Visibility.PUBLIC, false, picture);
        var attached = attachments.findByStatuses(List.of(post.id())).getOrDefault(post.id(), List.of()).getFirst();
        media.delete(Objects.requireNonNull(attached.fileName()));

        var archive = unzip(makeBackup(alice));

        assertThat(items(json(archive, "outbox.json"))).hasSize(1);
        assertThat(archive.keySet()).noneMatch(name -> name.startsWith("media_attachments/"));
    }

    @Test
    void anAccountCanMakeOneBackupAWeekAndANewOneReplacesTheLast() throws Exception {
        var alice = signUp().actor();
        backups.start(alice.id());
        assertThatThrownBy(() -> backups.start(alice.id())).isInstanceOf(BackupNotAllowedException.class)
                .hasMessageContaining("still being made");
        var first = run(alice);
        assertThatThrownBy(() -> backups.start(alice.id())).isInstanceOf(BackupNotAllowedException.class)
                .hasMessageContaining("next backup after");

        age(first, Duration.ofDays(7));
        backups.start(alice.id());
        assertThat(files.of(first)).as("until the new one is complete").exists();
        var second = run(alice);

        assertThat(files.of(first)).doesNotExist();
        assertThat(files.of(second)).exists();
        assertThat(backups.list(alice.id())).extracting(Backup::id).containsExactly(second);
    }

    @Test
    void aFailedBackupIsRetriedForAnHourAndDoesNotCount() throws Exception {
        var alice = signUp().actor();
        backups.start(alice.id());
        var id = backups.list(alice.id()).getFirst().id();
        // A folder where the archive goes, which can't be written to.
        var blocker = files.temporary(id);
        Files.createDirectories(blocker.resolve("inside"));
        try {
            assertThatThrownBy(() -> backups.run(new BackupJob(id, Instant.now()))).isNotInstanceOf(PermanentJobFailure.class);
            assertThat(state(alice)).isEqualTo(BackupState.RUNNING);
            assertThatThrownBy(() -> backups.run(new BackupJob(id, Instant.now().minus(Duration.ofHours(2)))))
                    .isInstanceOf(PermanentJobFailure.class);
            assertThat(state(alice)).isEqualTo(BackupState.FAILED);
        } finally {
            Files.delete(blocker.resolve("inside"));
            Files.delete(blocker);
        }

        assertThat(backups.nextAllowedAt(alice.id())).isEmpty();
        makeBackup(alice);
        assertThat(backups.list(alice.id())).hasSize(1);
        assertThat(state(alice)).isEqualTo(BackupState.COMPLETE);
    }

    @Test
    void anExpiredBackupIsRemovedButStillCounts() throws Exception {
        var alice = signUp().actor();
        makeBackup(alice);
        var id = backups.list(alice.id()).getFirst().id();
        backups.cleanUp();
        assertThat(files.of(id)).exists();

        jdbc.sql("UPDATE account_backup SET finished_at = now() - INTERVAL '8 days' WHERE id = :id").param("id", id).update();
        backups.cleanUp();
        assertThat(files.of(id)).doesNotExist();
        assertThat(backups.list(alice.id())).isEmpty();
        assertThat(backups.nextAllowedAt(alice.id())).isPresent();

        age(id, Duration.ofDays(8));
        backups.cleanUp();
        assertThat(jdbc.sql("SELECT count(*) FROM account_backup WHERE id = :id").param("id", id).query(Long.class).single())
                .isZero();
    }

    @Test
    void theCleanupRemovesFilesWithNoBackupAndFailsBackupsWithNoJob() throws Exception {
        var alice = signUp().actor();
        backups.start(alice.id());
        var id = backups.list(alice.id()).getFirst().id();
        var stray = UUID.randomUUID();
        Files.createFile(files.temporary(stray));
        age(id, Duration.ofDays(1));

        backups.cleanUp();
        assertThat(files.temporary(stray)).doesNotExist();
        assertThat(state(alice)).as("while its job is queued").isEqualTo(BackupState.PENDING);

        jdbc.sql("DELETE FROM scheduled_tasks WHERE task_name = 'account-backup'").update();
        backups.cleanUp();
        assertThat(state(alice)).isEqualTo(BackupState.FAILED);
    }

    @Test
    void theCleanupFailsABackupThatLostItsArchiveSoAnotherCanBeMade() throws Exception {
        var alice = signUp().actor();
        makeBackup(alice);
        files.delete(backups.list(alice.id()).getFirst().id());

        backups.cleanUp();

        assertThat(state(alice)).isEqualTo(BackupState.FAILED);
        makeBackup(alice);
        assertThat(state(alice)).isEqualTo(BackupState.COMPLETE);
    }

    @Test
    @DirtiesContext
    void aBackupIsLeftForAfterARestartWhileTheServerIsStopping() throws Exception {
        var alice = signUp().actor();
        backups.start(alice.id());
        backups.stop();

        var id = run(alice);

        assertThat(state(alice)).isEqualTo(BackupState.PENDING);
        assertThat(files.of(id)).doesNotExist();
    }

    @Test
    void aSuspendedAccountsBackupWaitsAndADeletedOnesIsRemoved() throws Exception {
        var alice = signUp().actor();
        backups.start(alice.id());
        actors.suspend(alice.id());
        var id = run(alice);
        assertThat(state(alice)).isEqualTo(BackupState.PENDING);

        actors.unsuspend(alice.id());
        run(alice);
        assertThat(files.of(id)).exists();

        actors.markDeleted(alice.id());
        backups.removeFor(alice.id());
        assertThat(files.of(id)).doesNotExist();
        assertThat(backups.list(alice.id())).isEmpty();
        // A job that's still queued finds nothing to do.
        backups.run(new BackupJob(id, Instant.now()));
        assertThat(files.of(id)).doesNotExist();
    }

    @Test
    void pleromasApiStartsAndListsBackups() throws Exception {
        var alice = signUp();
        var token = "Bearer " + TestOAuth.userToken(mockMvc, alice.actor().username(), PASSWORD, "read");

        mockMvc.perform(get(API).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(post(API).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].state").value("pending"))
                .andExpect(jsonPath("$[0].processed").value(false))
                .andExpect(jsonPath("$[0].url").isEmpty());
        var id = run(alice.actor());
        mockMvc.perform(get(API).header("Authorization", token))
                .andExpect(jsonPath("$[0].id").value(id.toString()))
                .andExpect(jsonPath("$[0].state").value("complete"))
                .andExpect(jsonPath("$[0].processed").value(true))
                .andExpect(jsonPath("$[0].processed_number").value(0))
                .andExpect(jsonPath("$[0].content_type").value("application/zip"))
                .andExpect(jsonPath("$[0].file_size").value(Files.size(files.of(id))))
                .andExpect(jsonPath("$[0].inserted_at").value(endsWith("Z")))
                .andExpect(jsonPath("$[0].url").value("https://elysium.example/settings/backups/" + id));
        mockMvc.perform(post(API).header("Authorization", token)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("next backup after")));

        mockMvc.perform(get(API)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(API).header("Authorization", "Bearer "
                        + TestOAuth.userToken(mockMvc, alice.actor().username(), PASSWORD, "read:statuses")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(API).header("Authorization", "Bearer " + TestOAuth.appToken(mockMvc, "read")))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void onlyTheOwnerCanDownloadABackup() throws Exception {
        var alice = signUp();
        var bob = signUp();
        makeBackup(alice.actor());
        var id = backups.list(alice.actor().id()).getFirst().id();
        var path = "/settings/backups/" + id;

        mockMvc.perform(get(path).session(alice.session())).andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andExpect(header().string("Content-Disposition", containsString("archive-" + alice.actor().username())))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().bytes(Files.readAllBytes(files.of(id))));
        mockMvc.perform(get(path).session(bob.session())).andExpect(status().isNotFound());
        mockMvc.perform(get("/media/backups/" + id + ".zip")).andExpect(status().is4xxClientError());
        mockMvc.perform(get("/media/" + id + ".zip")).andExpect(status().isNotFound());

        // Logging in goes on to the download, for a link opened from an app.
        var asked = mockMvc.perform(get(path)).andExpect(redirectedUrl("/login")).andReturn().getResponse();
        mockMvc.perform(post("/login").with(csrf()).cookie(asked.getCookies())
                        .param("username", alice.actor().username()).param("password", PASSWORD))
                .andExpect(redirectedUrl("http://localhost" + path));
    }

    @Test
    void theSettingsPageStartsAndShowsBackups() throws Exception {
        mockMvc.perform(get(Backups.PATH)).andExpect(redirectedUrl("/login"));
        var alice = signUp();
        mockMvc.perform(get("/settings").session(alice.session()))
                .andExpect(content().string(containsString("href=\"" + Backups.PATH + "\"")));
        mockMvc.perform(post(Backups.PATH).session(alice.session())).andExpect(status().isForbidden());
        mockMvc.perform(get(Backups.PATH).session(alice.session()))
                .andExpect(content().string(containsString("Make a backup")));

        mockMvc.perform(post(Backups.PATH).session(alice.session()).with(csrf()))
                .andExpect(redirectedUrl(Backups.PATH + "?started"));
        mockMvc.perform(get(Backups.PATH).session(alice.session()))
                .andExpect(content().string(containsString("waiting to start")))
                .andExpect(content().string(not(containsString("Make a backup"))));
        var id = run(alice.actor());
        mockMvc.perform(get(Backups.PATH).session(alice.session()))
                .andExpect(content().string(containsString("href=\"" + Backups.PATH + "/" + id + "\"")))
                .andExpect(content().string(containsString("next backup after")));
        mockMvc.perform(post(Backups.PATH).session(alice.session()).with(csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("No backup was started")));
    }

    /**
     * @return the archive
     */
    private byte[] makeBackup(Actor account) throws IOException {
        backups.start(account.id());
        return Files.readAllBytes(files.of(run(account)));
    }

    /**
     * Runs the job of the account's newest backup.
     */
    private UUID run(Actor account) {
        var id = backups.list(account.id()).getFirst().id();
        backups.run(new BackupJob(id, Instant.now()));
        return id;
    }

    private BackupState state(Actor account) {
        return backups.list(account.id()).getFirst().state();
    }

    private void age(UUID id, Duration age) {
        jdbc.sql("UPDATE account_backup SET created_at = now() - CAST(:age AS interval) WHERE id = :id")
                .param("age", age.toString()).param("id", id).update();
    }

    private static Map<String, byte[]> unzip(byte[] archive) throws IOException {
        var found = new TreeMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                found.put(entry.getName(), zip.readAllBytes());
            }
        }
        return found;
    }

    private JsonNode json(Map<String, byte[]> archive, String name) {
        return json.readTree(archive.get(name));
    }

    private static List<JsonNode> items(JsonNode node) {
        return StreamSupport.stream((node.isObject() ? node.path("orderedItems") : node).spliterator(), false).toList();
    }

    private UUID upload(UUID accountId) throws IOException {
        return attachments.upload(accountId, new MediaUpload(
                new ByteArrayInputStream(TestImages.png(30, 20)), null, "A picture", null)).id();
    }

    private Status write(UUID authorId, String text, Visibility visibility, boolean localOnly, UUID... mediaIds) {
        return statuses.create(authorId, new NewStatus(
                text, null, null, visibility, false, null, List.of(mediaIds), null, null, null, localOnly));
    }

    private Actor account() {
        return actors.createLocalIfAbsent(newUsername(), actor -> {
        }).orElseThrow();
    }

    private Session signUp() throws Exception {
        var username = newUsername();
        mockMvc.perform(post("/signup").with(csrf())
                        .param("invite", TestAccounts.invite(jdbc))
                        .param("username", username)
                        .param("password", PASSWORD)
                        .param("confirmPassword", PASSWORD))
                .andExpect(status().is3xxRedirection());
        return new Session(actors.findLocalByUsername(username).orElseThrow(), TestOAuth.logIn(mockMvc, username, PASSWORD));
    }

    private static String newUsername() {
        return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private record Session(Actor actor, MockHttpSession session) {
    }
}
