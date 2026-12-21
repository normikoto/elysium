package dev.biribiri.elysium.translation.internal;

import dev.biribiri.elysium.text.RemoteHtml;
import dev.biribiri.elysium.text.Shortcodes;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * Marks what a provider has to leave as it is, and makes what comes back safe to show.
 */
public final class TranslatableHtml {

    /**
     * Links whose text is itself an address, a mention, or a hashtag. A link with words for its text, as Markdown allows,
     * is translated like the rest.
     */
    private static final Pattern FIXED_LINK_TEXT = Pattern.compile("(?i)\\s*(?:https?://|[@#]).*", Pattern.DOTALL);

    private TranslatableHtml() {
    }

    /**
     * @param html HTML that's already safe to show
     */
    public static String prepare(String html) {
        var document = parse(html);
        document.body().select("a, code, pre").forEach(element -> {
            if (!element.nameIs("a") || element.hasClass("mention") || element.hasClass("hashtag")
                    || FIXED_LINK_TEXT.matcher(element.wholeText()).matches()) {
                element.attr("translate", "no");
            }
        });
        var texts = new ArrayList<TextNode>();
        document.body().traverse((node, depth) -> {
            if (node instanceof TextNode text) {
                texts.add(text);
            }
        });
        texts.forEach(TranslatableHtml::protectEmoji);
        return document.body().html();
    }

    public static String prepareText(String text) {
        return prepare(Entities.escape(text).replace("\n", "<br>"));
    }

    /**
     * Always sanitizes, since LibreTranslate unescapes its output, which turns text that only looks like a tag into one.
     */
    public static String restore(String translated) {
        var document = parse(translated);
        document.body().select("span[translate=no]").forEach(Element::unwrap);
        return RemoteHtml.sanitize(document.body().html());
    }

    public static String restoreText(String translated) {
        return RemoteHtml.plainText(restore(translated));
    }

    /**
     * Clients draw emoji by finding their shortcodes, so a translated one would show as text.
     */
    private static void protectEmoji(TextNode text) {
        var value = text.getWholeText();
        var matches = Shortcodes.find(value);
        if (matches.isEmpty()) {
            return;
        }
        var replaced = new ArrayList<Node>();
        var position = 0;
        for (var match : matches) {
            if (match.start() > position) {
                replaced.add(new TextNode(value.substring(position, match.start())));
            }
            replaced.add(new Element("span").attr("translate", "no").text(value.substring(match.start(), match.end())));
            position = match.end();
        }
        if (position < value.length()) {
            replaced.add(new TextNode(value.substring(position)));
        }
        replaced.forEach(text::before);
        text.remove();
    }

    private static Document parse(String html) {
        var document = Jsoup.parseBodyFragment(html);
        document.outputSettings().prettyPrint(false);
        return document;
    }
}
