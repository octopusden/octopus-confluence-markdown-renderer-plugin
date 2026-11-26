package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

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

    @Test
    public void rendersEachFileUnderItsPathInOrder() {
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("docs/a.md", () -> "# Alpha");
        files.put("docs/b.md", () -> "```\nunclosed fence");
        files.put("docs/c.md", () -> "# Gamma");

        String html = new MarkdownRenderer().fetchAndRender(files, true);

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

        String html = new MarkdownRenderer().fetchAndRender(files, false);

        assertFalse(html.contains("docs/a.md"));
        assertTrue(html.contains(">Alpha</h1>"));
    }

    @Test
    public void stopsAtSizeLimitButAlwaysShowsFirstFile() {
        Map<String, IMarkdownFetcher> files = new LinkedHashMap<>();
        files.put("big.md", () -> repeat(MarkdownRenderer.MULTI_FILE_CHARS_LIMIT + 1));
        files.put("next.md", () -> "# Next");

        String html = new MarkdownRenderer().fetchAndRender(files, true);

        assertTrue(html.contains(">big.md<"));
        assertFalse(html.contains(">next.md<"));
        assertTrue(html.contains("showing 1 of 2 files"));
    }
}
