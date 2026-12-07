package dev.biribiri.elysium.web;

import org.jsoup.Jsoup;

import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;

import static dev.biribiri.elysium.web.FeedXml.text;
import static dev.biribiri.elysium.web.FeedXml.xmlSafe;

/**
 * Writes an {@link AccountFeed} as an Atom feed, with attachments as enclosure links.
 */
final class AtomFeed {

    static final String MEDIA_TYPE = "application/atom+xml";

    private static final String ATOM = "http://www.w3.org/2005/Atom";

    /**
     * About as much as a reader's list shows of a title.
     */
    static final int TITLE_LENGTH = 80;

    private AtomFeed() {
    }

    /**
     * @return the document, in UTF-8
     */
    static byte[] write(AccountFeed feed) {
        var bytes = new ByteArrayOutputStream();
        try {
            var xml = FeedXml.OUTPUT.createXMLStreamWriter(bytes, "UTF-8");
            xml.writeStartDocument("UTF-8", "1.0");
            xml.setDefaultNamespace(ATOM);
            xml.writeStartElement("feed");
            xml.writeDefaultNamespace(ATOM);
            text(xml, "id", feed.link().toString());
            text(xml, "title", feed.title());
            if (!feed.description().isBlank()) {
                text(xml, "subtitle", feed.description());
            }
            // Atom requires a feed's update time even when it has no entries, and nothing else says when that was. The
            // newest entry isn't always the latest change, since an older post can be edited after it.
            text(xml, "updated", date(feed.entries().stream()
                    .map(AccountFeed.Entry::updatedAt)
                    .max(Comparator.naturalOrder())
                    .orElseGet(Instant::now)));
            link(xml, "alternate", "text/html", feed.link().toString());
            link(xml, "self", MEDIA_TYPE, feed.self().toString());
            xml.writeStartElement("author");
            text(xml, "name", feed.title());
            text(xml, "uri", feed.link().toString());
            xml.writeEndElement();
            text(xml, "generator", "Elysium");
            if (feed.image() != null) {
                text(xml, "icon", feed.image().toString());
            }
            for (var entry : feed.entries()) {
                entry(xml, entry);
            }
            xml.writeEndElement();
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Couldn't write a feed to memory", e);
        }
        return bytes.toByteArray();
    }

    private static void entry(XMLStreamWriter xml, AccountFeed.Entry entry) throws XMLStreamException {
        xml.writeStartElement("entry");
        text(xml, "id", entry.link().toString());
        // Atom requires a title. A post with a content warning has the warning, so that readers list it by the warning
        // rather than by what it hides. Others have the start of their text, which is what RSS readers list them by.
        text(xml, "title", entry.warning().isBlank() ? excerpt(entry.html()) : entry.warning());
        link(xml, "alternate", "text/html", entry.link().toString());
        text(xml, "published", date(entry.publishedAt()));
        text(xml, "updated", date(entry.updatedAt()));
        xml.writeStartElement("author");
        text(xml, "name", entry.author());
        xml.writeEndElement();
        xml.writeStartElement("content");
        xml.writeAttribute("type", "html");
        xml.writeCharacters(xmlSafe(entry.html()));
        xml.writeEndElement();
        for (var tag : entry.tags()) {
            xml.writeEmptyElement("category");
            xml.writeAttribute("term", xmlSafe(tag));
        }
        for (var media : entry.media()) {
            xml.writeEmptyElement("link");
            xml.writeAttribute("rel", "enclosure");
            xml.writeAttribute("href", media.url().toString());
            if (media.type() != null) {
                xml.writeAttribute("type", media.type());
            }
            if (media.size() != null) {
                xml.writeAttribute("length", media.size().toString());
            }
            if (media.description() != null && !media.description().isBlank()) {
                xml.writeAttribute("title", xmlSafe(media.description()));
            }
        }
        xml.writeEndElement();
    }

    /**
     * @return the start of the content's text, cut between words, or empty if it has none, such as an image alone
     */
    static String excerpt(String html) {
        var text = Jsoup.parse(html).text();
        if (text.codePointCount(0, text.length()) <= TITLE_LENGTH) {
            return text;
        }
        // Leaves room for the ellipsis, and cuts between code points so that an emoji isn't split.
        var end = text.offsetByCodePoints(0, TITLE_LENGTH - 1);
        var space = text.lastIndexOf(' ', end);
        // A long word, such as a link, is cut where it stands rather than leaving almost nothing.
        var cut = space >= 0 && text.codePointCount(0, space) > TITLE_LENGTH / 2 ? space : end;
        return text.substring(0, cut).strip() + "…";
    }

    private static void link(XMLStreamWriter xml, String rel, String type, String href) throws XMLStreamException {
        xml.writeEmptyElement("link");
        xml.writeAttribute("rel", rel);
        xml.writeAttribute("type", type);
        xml.writeAttribute("href", href);
    }

    private static String date(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }
}
