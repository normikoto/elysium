package dev.biribiri.elysium.web;

import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static dev.biribiri.elysium.web.FeedXml.text;
import static dev.biribiri.elysium.web.FeedXml.xmlSafe;

/**
 * Writes an {@link AccountFeed} as RSS 2.0, with Media RSS for attachments, as Mastodon's account feeds are.
 */
final class RssFeed {

    static final String MEDIA_TYPE = "application/rss+xml";

    private static final String ATOM = "http://www.w3.org/2005/Atom";
    private static final String MEDIA = "http://search.yahoo.com/mrss/";
    private static final String DUBLIN_CORE = "http://purl.org/dc/elements/1.1/";

    private static final DateTimeFormatter DATE = DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC);

    private RssFeed() {
    }

    /**
     * @return the document, in UTF-8
     */
    static byte[] write(AccountFeed feed) {
        var bytes = new ByteArrayOutputStream();
        try {
            var xml = FeedXml.OUTPUT.createXMLStreamWriter(bytes, "UTF-8");
            xml.writeStartDocument("UTF-8", "1.0");
            xml.writeStartElement("rss");
            xml.writeAttribute("version", "2.0");
            xml.writeNamespace("atom", ATOM);
            xml.writeNamespace("media", MEDIA);
            xml.writeNamespace("dc", DUBLIN_CORE);
            xml.writeStartElement("channel");
            text(xml, "title", feed.title());
            text(xml, "link", feed.link().toString());
            text(xml, "description", feed.description());
            // Feed validators expect a feed to say where it's served.
            xml.writeEmptyElement("atom", "link", ATOM);
            xml.writeAttribute("href", feed.self().toString());
            xml.writeAttribute("rel", "self");
            xml.writeAttribute("type", MEDIA_TYPE);
            text(xml, "generator", "Elysium");
            if (!feed.entries().isEmpty()) {
                text(xml, "lastBuildDate", date(feed.entries().getFirst().publishedAt()));
            }
            if (feed.image() != null) {
                // RSS requires an image's title and link to be the channel's.
                xml.writeStartElement("image");
                text(xml, "url", feed.image().toString());
                text(xml, "title", feed.title());
                text(xml, "link", feed.link().toString());
                xml.writeEndElement();
            }
            for (var entry : feed.entries()) {
                item(xml, entry);
            }
            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Couldn't write a feed to memory", e);
        }
        return bytes.toByteArray();
    }

    private static void item(XMLStreamWriter xml, AccountFeed.Entry entry) throws XMLStreamException {
        xml.writeStartElement("item");
        // Readers list an entry by its title, or else by the start of its description. Only a post with a content warning
        // has a title, so that the list shows the warning rather than what it hides. Without one, the post's text is what
        // the list should show, as Mastodon's feeds do.
        if (!entry.warning().isBlank()) {
            text(xml, "title", entry.warning());
        }
        text(xml, "link", entry.link().toString());
        xml.writeStartElement("guid");
        xml.writeAttribute("isPermaLink", "true");
        xml.writeCharacters(entry.link().toString());
        xml.writeEndElement();
        text(xml, "pubDate", date(entry.publishedAt()));
        // RSS's own author has to be an email address, so readers show this one instead.
        xml.writeStartElement("dc", "creator", DUBLIN_CORE);
        xml.writeCharacters(xmlSafe(entry.author()));
        xml.writeEndElement();
        text(xml, "description", entry.html());
        for (var tag : entry.tags()) {
            text(xml, "category", tag);
        }
        for (var media : entry.media()) {
            xml.writeStartElement("media", "content", MEDIA);
            xml.writeAttribute("url", media.url().toString());
            if (media.type() != null) {
                xml.writeAttribute("type", media.type());
            }
            if (media.size() != null) {
                xml.writeAttribute("fileSize", media.size().toString());
            }
            if (media.description() != null && !media.description().isBlank()) {
                xml.writeStartElement("media", "description", MEDIA);
                xml.writeAttribute("type", "plain");
                xml.writeCharacters(xmlSafe(media.description()));
                xml.writeEndElement();
            }
            xml.writeEndElement();
        }
        xml.writeEndElement();
    }

    private static String date(Instant instant) {
        return DATE.format(instant);
    }
}
