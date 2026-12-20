package design.seekfolio.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Mirrors {@code toText} in live.js: the output is inert plain text, never markup. */
class HtmlToTextTest {

    @Test
    void keepsScriptTextAsInertTextLikeTheBrowserDom() {
        // DOM textContent includes <script> text; the frontend shows it, so parity requires it.
        assertThat(HtmlToText.convert("<p>Design the flow.</p><script>alert(\"xss\")</script><p>Apply</p>"))
                .isEqualTo("Design the flow.\nalert(\"xss\")Apply");
    }

    @Test
    void keepsStyleTextToo() {
        assertThat(HtmlToText.convert("<p>A</p><style>p{color:red}</style><p>B</p>"))
                .isEqualTo("A\np{color:red}B");
    }

    @Test
    void dropsTagsAndAttributesButDecodesEntities() {
        assertThat(HtmlToText.convert("<p class=\"x\" onclick=\"y()\">Tom &amp; Jerry &lt;3</p>"))
                .isEqualTo("Tom & Jerry <3");
    }

    @Test
    void convertsListItemsToBulletLines() {
        assertThat(HtmlToText.convert("<ul><li>One</li><li class=\"k\">Two</li></ul>"))
                .isEqualTo("• One\n• Two");
    }

    @Test
    void joinsABulletToTheLineBreakThatImmediatelyFollowsIt() {
        assertThat(HtmlToText.convert("<ul><li><br>Text</li></ul>")).isEqualTo("• Text");
    }

    @Test
    void breaksLinesAfterBlockEndsAndBr() {
        assertThat(HtmlToText.convert("<div>a</div><h2>b</h2>c<br>d<br />e<BR/>f"))
                .isEqualTo("a\nb\nc\nd\ne\nf");
    }

    @Test
    void collapsesRepeatedBlankLines() {
        assertThat(HtmlToText.convert("<p>a</p><p></p><p></p><p></p><p>b</p>")).isEqualTo("a\n\nb");
    }

    @Test
    void collapsesRunsOfSpacesAndTabs() {
        assertThat(HtmlToText.convert("<p>a \t  b</p>")).isEqualTo("a b");
    }

    @Test
    void turnsNonBreakingSpacesIntoSpaces() {
        assertThat(HtmlToText.convert("<p>a&nbsp;&nbsp;b c</p>")).isEqualTo("a b c");
    }

    @Test
    void trimsLikeJsIncludingNonBreakingAndBomWhitespace() {
        assertThat(HtmlToText.convert("\uFEFF\u00A0<p>x</p>\n\n")).isEqualTo("x");
    }

    @Test
    void normalisesCarriageReturnsLikeTheBrowserParser() {
        assertThat(HtmlToText.convert("<p>a\r\nb\rc</p>")).isEqualTo("a\nb\nc");
    }

    @Test
    void nullAndEmptyBecomeEmptyString() {
        assertThat(HtmlToText.convert(null)).isEmpty();
        assertThat(HtmlToText.convert("")).isEmpty();
    }

    @Test
    void textContentDecodesOnceAndKeepsMarkupSourceAsText() {
        // Greenhouse ships its HTML entity-escaped; one parse turns it into real HTML source.
        assertThat(HtmlToText.textContent("&lt;p&gt;Hi &amp;amp; bye&lt;/p&gt;")).isEqualTo("<p>Hi &amp; bye</p>");
    }
}
