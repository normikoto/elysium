package dev.biribiri.elysium.translation.internal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TranslatableHtmlTests {

    @Test
    void protectsWhatIsntWords() {
        assertThat(TranslatableHtml.prepare("""
                <p>Hi :blobcat:! <a href="https://a.example/@bob" class="u-url mention">@<span>bob</span></a> \
                <a href="https://a.example/tags/cats">#cats</a> \
                <a href="https://a.example/x"><span class="invisible">https://</span>a.example/x</a> \
                <a href="https://a.example/y">my page</a> <code>int x</code></p>"""))
                .isEqualTo("""
                        <p>Hi <span translate="no">:blobcat:</span>! \
                        <a href="https://a.example/@bob" class="u-url mention" translate="no">@<span>bob</span></a> \
                        <a href="https://a.example/tags/cats" translate="no">#cats</a> \
                        <a href="https://a.example/x" translate="no"><span class="invisible">https://</span>a.example/x</a> \
                        <a href="https://a.example/y">my page</a> <code translate="no">int x</code></p>""");
    }

    @Test
    void takesTheMarksOutAgain() {
        var html = "<p>Hi :blobcat: and :blob_dog:</p><pre><code>a\n  b</code></pre>";

        assertThat(TranslatableHtml.restore(TranslatableHtml.prepare(html))).isEqualTo(html);
    }

    @Test
    void removesTagsThatTheProviderUnescaped() {
        assertThat(TranslatableHtml.restore("<p>Hi <script>alert(1)</script><img src=x onerror=alert(1)>there</p>"))
                .isEqualTo("<p>Hi there</p>");
    }

    @Test
    void keepsPlainTextPlain() {
        var text = "Fish & <b>chips</b> :blobcat:\nnext";

        assertThat(TranslatableHtml.prepareText(text))
                .isEqualTo("Fish &amp; &lt;b&gt;chips&lt;/b&gt; <span translate=\"no\">:blobcat:</span><br>next");
        assertThat(TranslatableHtml.restoreText(TranslatableHtml.prepareText(text))).isEqualTo(text);
    }
}
