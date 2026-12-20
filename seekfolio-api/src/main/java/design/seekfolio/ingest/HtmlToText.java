package design.seekfolio.ingest;

import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;

/**
 * HTML to plain text lines: a port of {@code toText} in live.js, kept identical so the
 * frontend's behaviour does not change.
 *
 * <p>The output is inert text. It is never markup and is never executed; nothing here runs
 * a script or loads a resource. Script and style <em>text</em> is deliberately kept, because
 * the browser's {@code body.textContent} keeps it and the frontend shows it. jsoup's own
 * {@code text()} drops it, which is why the traversal below collects data nodes itself.
 */
public final class HtmlToText {

    private static final Pattern BLOCK_END = Pattern.compile("<(/p|/li|br\\s*/?|/h\\d|/div|/ul|/ol)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LI_OPEN = Pattern.compile("<li[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern NBSP = Pattern.compile("\u00A0");
    private static final Pattern SPACES = Pattern.compile("[ \\t]+");
    private static final Pattern BULLET_BREAK = Pattern.compile("\u2022" + JsRegex.WHITESPACE + "*\\n");
    private static final Pattern BLANK_RUN = Pattern.compile("\\n" + JsRegex.WHITESPACE + "*\\n" + JsRegex.WHITESPACE + "*\\n+");

    private HtmlToText() {
    }

    /** {@code toText}: line breaks and bullets, then the DOM text, then whitespace clean-up. */
    public static String convert(String html) {
        String marked = BLOCK_END.matcher(html == null ? "" : html).replaceAll("$0\n");
        marked = LI_OPEN.matcher(marked).replaceAll("$0\u2022 ");
        String text = textContent(marked);
        text = NBSP.matcher(text).replaceAll(" ");
        text = SPACES.matcher(text).replaceAll(" ");
        text = BULLET_BREAK.matcher(text).replaceAll("\u2022 ");
        text = BLANK_RUN.matcher(text).replaceAll("\n\n");
        return JsRegex.trim(text);
    }

    /**
     * {@code new DOMParser().parseFromString(html, "text/html").body.textContent}: the text of
     * every node under {@code <body>} in document order, script and style text included. One
     * parse, so entity-escaped HTML comes out as HTML source.
     */
    public static String textContent(String html) {
        // The HTML parsing algorithm normalises newlines before tokenising.
        String input = html == null ? "" : html.replace("\r\n", "\n").replace('\r', '\n');
        Document doc = Jsoup.parse(input);
        StringBuilder out = new StringBuilder();
        NodeTraversor.traverse((node, depth) -> {
            if (node instanceof TextNode text) {
                out.append(text.getWholeText());
            } else if (node instanceof DataNode data) {
                out.append(data.getWholeData());
            }
        }, doc.body());
        return out.toString();
    }
}
