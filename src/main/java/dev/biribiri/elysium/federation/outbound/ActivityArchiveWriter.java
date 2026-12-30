package dev.biribiri.elysium.federation.outbound;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.NumberPage;
import dev.biribiri.elysium.backup.ActivityArchive;
import dev.biribiri.elysium.backup.BackupZip;
import dev.biribiri.elysium.content.BookmarkService;
import dev.biribiri.elysium.content.LikeService;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.federation.vocab.ActivityStreams;
import dev.biribiri.elysium.federation.vocab.Note;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * Writes an account's archive with the files and names that Mastodon's has, so that tools that read those can read it.
 * URLs of the account's own media become paths in the archive, which work without this server.
 *
 * <p>It's written a page at a time, since an account can have more posts than fit in memory.
 */
@Service
class ActivityArchiveWriter implements ActivityArchive {

    private static final int PAGE_SIZE = 100;

    private static final String OUTBOX = "outbox.json";
    private static final String LIKES = "likes.json";
    private static final String BOOKMARKS = "bookmarks.json";
    private static final String MEDIA_FOLDER = "media_attachments/";

    /**
     * The actor document's images, and what Mastodon calls the files.
     */
    private static final Map<String, String> IMAGES =
            Map.of("icon", "avatar", "image", "header", "backgroundUrl", "background");

    private final Persons persons;
    private final OutboxItems outbox;
    private final StatusService statuses;
    private final LikeService likes;
    private final BookmarkService bookmarks;
    private final JsonMapper json;

    ActivityArchiveWriter(Persons persons, OutboxItems outbox, StatusService statuses, LikeService likes,
                          BookmarkService bookmarks, JsonMapper json) {
        this.persons = persons;
        this.outbox = outbox;
        this.statuses = statuses;
        this.likes = likes;
        this.bookmarks = bookmarks;
        this.json = json;
    }

    @Override
    public void write(Actor account, BackupZip zip, IntConsumer progress) throws IOException {
        writeActor(account, zip);
        var media = new TreeSet<String>();
        zip.add(OUTBOX, out -> {
            try (var generator = json.createGenerator(out)) {
                writePosts(account, zip, generator, media, progress);
            }
        });
        zip.add(LIKES, out -> {
            try (var generator = json.createGenerator(out)) {
                writeLikes(account, generator);
            }
        });
        zip.add(BOOKMARKS, out -> {
            try (var generator = json.createGenerator(out)) {
                writeBookmarks(account, generator);
            }
        });
        for (var file : media) {
            zip.addMedia(MEDIA_FOLDER + file, file);
        }
    }

    private void writeActor(Actor account, BackupZip zip) throws IOException {
        ObjectNode actor = json.valueToTree(persons.of(account));
        actor.put("outbox", OUTBOX);
        actor.put("likes", LIKES);
        actor.put("bookmarks", BOOKMARKS);
        for (var image : IMAGES.entrySet()) {
            if (actor.get(image.getKey()) instanceof ObjectNode node) {
                var file = zip.mediaFileAt(node.path("url").asString(""));
                if (file != null) {
                    var name = image.getValue() + file.substring(file.lastIndexOf('.'));
                    node.put("url", name);
                    zip.addMedia(name, file);
                }
            }
        }
        zip.add("actor.json", out -> json.writeValue(out, actor));
    }

    /**
     * @param media where to add the names of the files that the posts have attached
     */
    private void writePosts(
            Actor account, BackupZip zip, JsonGenerator out, Set<String> media, IntConsumer progress) {
        startCollection(out, OUTBOX, Note.CONTEXT);
        var written = 0;
        @Nullable UUID cursor = null;
        List<Status> page;
        do {
            page = statuses.findAllBy(account.id(), new IdPage(PAGE_SIZE, cursor, null, null));
            // Boosts of what the account can't see any more are left out, as they are when it reads its own profile.
            var boosted = statuses.findVisible(OutboxItems.boostedBy(page), account.id());
            for (var item : outbox.of(account, page, boosted)) {
                ObjectNode activity = json.valueToTree(item);
                useArchivedMedia(activity, zip, media);
                out.writePOJO(activity);
                written++;
            }
            progress.accept(written);
            cursor = page.isEmpty() ? null : page.getLast().id();
        } while (page.size() == PAGE_SIZE);
        out.writeEndArray();
        // Last, since boosts that are left out aren't counted.
        out.writeNumberProperty("totalItems", written);
        out.writeEndObject();
    }

    private static void useArchivedMedia(ObjectNode activity, BackupZip zip, Set<String> media) {
        for (var attachment : activity.path("object").path("attachment")) {
            var file = zip.mediaFileAt(attachment.path("url").asString(""));
            if (file != null && attachment instanceof ObjectNode node) {
                node.put("url", MEDIA_FOLDER + file);
                media.add(file);
            }
        }
    }

    private void writeLikes(Actor account, JsonGenerator out) {
        startCollection(out, LIKES, ActivityStreams.CONTEXT);
        @Nullable UUID cursor = null;
        List<UUID> read;
        do {
            var page = likes.favourites(account.id(), new IdPage(PAGE_SIZE, cursor, null, null));
            writeUris(page.statuses(), out);
            read = page.likeIds();
            cursor = read.isEmpty() ? null : read.getLast();
        } while (read.size() == PAGE_SIZE);
        endCollection(out);
    }

    private void writeBookmarks(Actor account, JsonGenerator out) {
        startCollection(out, BOOKMARKS, ActivityStreams.CONTEXT);
        @Nullable Long cursor = null;
        List<Long> read;
        do {
            var page = bookmarks.page(account.id(), Optional.empty(), new NumberPage(PAGE_SIZE, cursor, null, null))
                    .orElseThrow();
            writeUris(page.statuses(), out);
            read = page.bookmarkIds();
            cursor = read.isEmpty() ? null : read.getLast();
        } while (read.size() == PAGE_SIZE);
        endCollection(out);
    }

    private static void writeUris(List<Status> found, JsonGenerator out) {
        found.forEach(status -> out.writeString(status.uri().toString()));
    }

    private static void startCollection(JsonGenerator out, String id, Object context) {
        out.writeStartObject();
        out.writePOJOProperty("@context", context);
        out.writeStringProperty("id", id);
        out.writeStringProperty("type", "OrderedCollection");
        out.writeArrayPropertyStart("orderedItems");
    }

    private static void endCollection(JsonGenerator out) {
        out.writeEndArray();
        out.writeEndObject();
    }
}
