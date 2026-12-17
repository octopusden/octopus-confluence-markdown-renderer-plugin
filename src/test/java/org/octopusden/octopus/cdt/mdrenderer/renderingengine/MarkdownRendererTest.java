package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.SmallStack;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MarkdownRendererTest {
    private static String repeat(int chars) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chars; i++) {
            sb.append('x');
        }
        return sb.toString();
    }

    private static long inAMinute() {
        return System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
    }

    @Test
    public void rendersEachFileUnderItsPathInOrder() {
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("docs/a.md", () -> "# Alpha");
        files.put("docs/b.md", () -> "```\nunclosed fence");
        files.put("docs/c.md", () -> "# Gamma");

        String html = new MarkdownRenderer().fetchAndRender(files, true, inAMinute());

        int a = html.indexOf(">docs/a.md<"), b = html.indexOf(">docs/b.md<"), c = html.indexOf(">docs/c.md<");
        assertTrue(a >= 0 && a < b && b < c);
        assertTrue("an unclosed fence must not swallow the next file", html.contains(">Gamma</h1>"));
        assertEquals("table script appended once", html.indexOf("<script>"), html.lastIndexOf("<script>"));
        assertFalse(html.contains("Size limit"));
    }

    @Test
    public void escapesCodeInBlockquote() {
        String html = new MarkdownRenderer().fetchAndRender(() -> "> ```\n> <b>x</b>\n> ```");

        assertTrue(html.contains("&lt;b&gt;x&lt;/b&gt;"));
        assertFalse(html.contains("<b>x</b>"));
    }

    @Test
    public void dropsPathHeadersOnRequest() {
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("docs/a.md", () -> "# Alpha");

        String html = new MarkdownRenderer().fetchAndRender(files, false, inAMinute());

        assertFalse(html.contains("docs/a.md"));
        assertTrue(html.contains(">Alpha</h1>"));
    }

    @Test
    public void stopsAtSizeLimitButAlwaysShowsFirstFile() {
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("big.md", () -> repeat(MarkdownRenderer.MULTI_FILE_CHARS_LIMIT + 1));
        files.put("next.md", () -> "# Next");

        String html = new MarkdownRenderer().fetchAndRender(files, true, inAMinute());

        assertTrue(html.contains(">big.md<"));
        assertFalse(html.contains(">next.md<"));
        assertTrue(html.contains("showing 1 of 2 files"));
    }

    private static final String RAW_HTML = "<script>alert(1)</script>\n\n<img src=x onerror=alert(2)> and <b>bold</b>";

    @Test
    public void showsRawHtmlAsTextByDefault() {
        String html = new MarkdownRenderer().fetchAndRender(() -> RAW_HTML);
        String directory = new MarkdownRenderer().fetchAndRender(Collections.singletonMap("a.md", () -> RAW_HTML), true, inAMinute());

        for (String result : new String[]{html, directory}) {
            assertTrue(result, result.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
            assertTrue(result.contains("&lt;img src=x onerror=alert(2)&gt;"));
            assertFalse(result.contains("<script>alert"));
            assertFalse(result.contains("<img"));
        }
    }

    @Test
    public void rendersRawHtmlAsIsWhenAskedTo() {
        String html = new MarkdownRenderer(false).fetchAndRender(() -> RAW_HTML);

        assertTrue(html.contains("<script>alert(1)</script>"));
        assertTrue(html.contains("<b>bold</b>"));
    }

    @Test
    public void doesNotEncodeTheErrorTextOfAFetcherTwice() {
        // fetchers hand their messages over already html-encoded
        String html = new MarkdownRenderer().fetchAndRender(() -> "**Exception**\n&lt;b&gt;x&lt;/b&gt; &amp; y");

        assertTrue(html, html.contains("&lt;b&gt;x&lt;/b&gt; &amp; y"));
        assertFalse(html.contains("&amp;lt;"));
        assertFalse(html.contains("&amp;amp;"));
    }

    @Test
    public void doesNotStartFetchesPastTheSizeLimit() {
        AtomicInteger started = new AtomicInteger();
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("big.md", () -> {
            started.incrementAndGet();
            return repeat(MarkdownRenderer.MULTI_FILE_CHARS_LIMIT + 1);
        });
        for (int i = 0; i < 30; i++) {
            files.put("f" + i + ".md", () -> {
                started.incrementAndGet();
                return "# F";
            });
        }

        String html = new MarkdownRenderer().fetchAndRender(files, true, inAMinute());

        assertTrue(html.contains("showing 1 of 31 files"));
        assertTrue("started " + started.get() + " of 31", started.get() <= 8);
    }

    @Test
    public void neutralisesLinksThatRunScript() {
        // flexmark alone drops only a lowercase "javascript:" written out in full
        String markdown = "[a](JaVaScRiPt:alert(1)) [b](javascript&#58;alert(2)) [c](&#x6A;avascript:alert(3)) [d](vbscript:x) "
                + "[e](data:text/html;base64,AAAA) ![f](data:text/html;base64,AAAA) <JAVASCRIPT:alert(4)> [g]\n\n[g]: JaVaScRiPt:alert(5)";

        for (boolean escape : new boolean[]{true, false}) {
            String html = new MarkdownRenderer(escape).fetchAndRender(() -> markdown);

            // the text of a link may still say javascript:, what matters is where the link goes
            String lower = html.toLowerCase();
            for (String attribute : new String[]{"href", "src"}) {
                assertFalse(html, lower.contains(attribute + "=\"javascript"));
                assertFalse(html, lower.contains(attribute + "=\"vbscript"));
                assertFalse(html, lower.contains(attribute + "=\"data:"));
            }
            assertTrue(html, html.contains("<a href=\"#\">JAVASCRIPT:alert(4)</a>"));
            assertTrue(html, html.contains("<a href=\"#\">a</a>"));
            assertTrue(html, html.contains("<a href=\"#\">b</a>"));
            assertTrue(html, html.contains("<a href=\"#\">c</a>"));
            assertTrue(html, html.contains("<a href=\"#\">g</a>"));
            assertFalse("an image goes nowhere instead of loading the page again", html.contains("src=\"#\""));
            assertTrue(html, html.contains("<img alt=\"f\" />"));
        }
    }

    @Test
    public void keepsOrdinaryLinksAndInlinedImages() {
        String html = new MarkdownRenderer().fetchAndRender(
                () -> "[a](https://example.com/x?y=1) [b](docs/a.md) [c](#top) [d](mailto:me@example.com) ![i](data:image/png;base64,AAAA)");

        assertTrue(html, html.contains("href=\"https://example.com/x?y=1\""));
        assertTrue(html.contains("href=\"docs/a.md\""));
        assertTrue(html.contains("href=\"#top\""));
        assertTrue(html.contains("href=\"mailto:me@example.com\""));
        assertTrue(html.contains("src=\"data:image/png;base64,AAAA\""));
    }

    @Test
    public void saysSoWhenInterruptedInsteadOfBlamingTheSizeLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("slow.md", () -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "# Slow";
        });
        Thread.currentThread().interrupt();
        String html;
        try {
            html = new MarkdownRenderer().fetchAndRender(files, true, inAMinute());
        } finally {
            assertTrue("the interrupt is passed on", Thread.interrupted());
            release.countDown();
        }

        assertTrue(html, html.contains("Interrupted: showing 0 of 1 files."));
        assertFalse(html.contains("Size limit"));
    }

    @Test
    public void stopsWaitingForFilesAtTheTimeLimitAndCancelsTheFetches() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("a.md", () -> "# Alpha");
        files.put("slow.md", () -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                cancelled.countDown();
            }
            return "# Slow";
        });
        files.put("c.md", () -> "# Gamma");

        String html = new MarkdownRenderer().fetchAndRender(files, true, System.nanoTime() + TimeUnit.SECONDS.toNanos(1));
        release.countDown();

        assertTrue(html, html.contains("Time limit reached: showing 1 of 3 files."));
        assertTrue(html.contains("Alpha"));
        assertFalse(html.contains("Gamma"));
        assertTrue("the slow fetch is interrupted", cancelled.await(5, TimeUnit.SECONDS));
    }

    @Test
    public void fetchesNothingOnceTheDeadlineHasPassed() {
        AtomicInteger fetched = new AtomicInteger();
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("a.md", () -> "# A" + fetched.incrementAndGet());
        files.put("b.md", () -> "# B" + fetched.incrementAndGet());

        // the directory check and the listing used up the time limit
        String html = new MarkdownRenderer().fetchAndRender(files, true, System.nanoTime() - 1);

        assertTrue(html, html.contains("Time limit reached: showing 0 of 2 files."));
        assertEquals(0, fetched.get());
    }

    @Test
    public void saysSoWhenTheMarkdownIsNestedTooDeeply() throws Exception {
        StringBuilder markdown = new StringBuilder();
        for (int i = 0; i < 10_000; i++) {
            markdown.append('>');
        }
        markdown.append(" x");

        String html = SmallStack.call(() -> new MarkdownRenderer().fetchAndRender(() -> markdown.toString()));

        assertTrue(html, html.startsWith("The markdown is nested too deeply to be rendered."));
    }

    @Test
    public void doesNotReadTheWholeValueOfALink() {
        // an inlined image is megabytes of base64: only the start decides
        StringBuilder image = new StringBuilder("![i](data:image/png;base64,");
        for (int i = 0; i < 5_000_000; i++) {
            image.append('A');
        }
        image.append(')');

        String html = new MarkdownRenderer().fetchAndRender(() -> image.toString());

        assertTrue(html.contains("src=\"data:image/png;base64,AAAA"));
    }
}
