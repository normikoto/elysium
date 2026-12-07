package dev.biribiri.elysium.web;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.util.regex.Pattern;

/**
 * What the RSS and Atom writers share in writing XML that any post's text can go into.
 */
final class FeedXml {

    static final XMLOutputFactory OUTPUT = XMLOutputFactory.newFactory();

    /**
     * XML 1.0 can't hold these even escaped, and the writer passes them through, so a post containing one would make the
     * whole feed unreadable.
     */
    private static final Pattern NOT_XML =
            Pattern.compile("[^\\x09\\x0A\\x0D\\x20-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]");

    private FeedXml() {
    }

    static void text(XMLStreamWriter xml, String name, String value) throws XMLStreamException {
        xml.writeStartElement(name);
        xml.writeCharacters(xmlSafe(value));
        xml.writeEndElement();
    }

    static String xmlSafe(String text) {
        return NOT_XML.matcher(text).replaceAll("");
    }
}
