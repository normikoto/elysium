package dev.biribiri.elysium.web;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * Writes an {@link AccountFeed} as a JSON Feed 1.1.
 */
final class JsonFeed {

    static final String MEDIA_TYPE = "application/feed+json";

    private static final String VERSION = "https://jsonfeed.org/version/1.1";

    /**
     * JSON Feed requires an attachment's type, and this is what a type nobody recorded is.
     */
    private static final String UNKNOWN_TYPE = "application/octet-stream";

    /**
     * Not Spring's mapper, so that its settings, such as how it names fields, can't change the format's field names.
     */
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private JsonFeed() {
    }

    /**
     * @return the document, in UTF-8
     */
    static byte[] write(AccountFeed feed) {
        var document = JSON.createObjectNode();
        document.put("version", VERSION);
        document.put("title", feed.title());
        document.put("home_page_url", feed.link().toString());
        document.put("feed_url", feed.self().toString());
        if (!feed.description().isBlank()) {
            document.put("description", feed.description());
        }
        var author = document.putArray("authors").addObject();
        author.put("name", feed.title());
        author.put("url", feed.link().toString());
        if (feed.image() != null) {
            document.put("icon", feed.image().toString());
            author.put("avatar", feed.image().toString());
        }
        var items = document.putArray("items");
        for (var entry : feed.entries()) {
            item(items.addObject(), entry);
        }
        return JSON.writeValueAsBytes(document);
    }

    private static void item(ObjectNode item, AccountFeed.Entry entry) {
        item.put("id", entry.link().toString());
        item.put("url", entry.link().toString());
        // Readers list an item by its title, or else by the start of its content. Only a post with a content warning has
        // one, so that the list shows the warning rather than what it hides, as in RSS.
        if (!entry.warning().isBlank()) {
            item.put("title", entry.warning());
        }
        item.put("content_html", entry.html());
        item.put("date_published", date(entry.publishedAt()));
        item.put("date_modified", date(entry.updatedAt()));
        item.putArray("authors").addObject().put("name", entry.author());
        if (!entry.tags().isEmpty()) {
            var tags = item.putArray("tags");
            entry.tags().forEach(tags::add);
        }
        if (!entry.media().isEmpty()) {
            var attachments = item.putArray("attachments");
            for (var media : entry.media()) {
                var attachment = attachments.addObject();
                attachment.put("url", media.url().toString());
                attachment.put("mime_type", media.type() == null ? UNKNOWN_TYPE : media.type());
                if (media.size() != null) {
                    attachment.put("size_in_bytes", media.size().longValue());
                }
                if (media.description() != null && !media.description().isBlank()) {
                    attachment.put("title", media.description());
                }
            }
        }
    }

    private static String date(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }
}
