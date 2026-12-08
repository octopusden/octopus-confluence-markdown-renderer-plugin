package org.octopusden.octopus.cdt.mdrenderer.git;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class InlineImagesTest {
    private final List<String> requested = new ArrayList<>();
    private final GitMarkdownFetcher.ImageSource source = path -> {
        requested.add(path);
        return "x".getBytes(StandardCharsets.UTF_8);
    };

    @Test
    public void inlinesEveryImageOfOneLine() {
        String result = GitMarkdownFetcher.inlineImages("![a](one.png) text ![b](pics/two.png)", "docs", source);

        assertEquals("![a](data:image/png;base64,eA==) text ![b](data:image/png;base64,eA==)", result);
        assertEquals("[docs/one.png, docs/pics/two.png]", requested.toString());
    }

    @Test
    public void inlinesAPathWithParentheses() {
        String result = GitMarkdownFetcher.inlineImages("![plot](chart(1).png \"t\") ![b](b.png)", "", source);

        assertEquals("![plot](data:image/png;base64,eA== \"t\") ![b](data:image/png;base64,eA==)", result);
        assertEquals("[/chart(1).png, /b.png]", requested.toString());
    }

    @Test
    public void skipsAnImageInTheAltTextOfAnother() {
        String result = GitMarkdownFetcher.inlineImages("![x ![in](in.png) y](out.png)", "", source);

        assertEquals("![x ![in](in.png) y](data:image/png;base64,eA==)", result);
        assertEquals("[/out.png]", requested.toString());
    }

    @Test
    public void leavesImagesInCodeAsText() {
        String markdown = "```\n![a](one.png)\n```\n\n    ![b](two.png)\n\n`![c](three.png)`";

        assertEquals(markdown, GitMarkdownFetcher.inlineImages(markdown, "", source));
        assertTrue(requested.isEmpty());
    }

    @Test
    public void requestsNothingOnceTheThreadIsInterrupted() {
        Thread.currentThread().interrupt();
        try {
            String result = GitMarkdownFetcher.inlineImages("![a](one.png)", "", source);

            assertEquals("![a](one.png)", result);
            assertTrue(requested.isEmpty());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void inlinesOtherImageTypesAndKeepsTitle() {
        String result = GitMarkdownFetcher.inlineImages("![a](p.JPG \"title\") ![b](v.svg) ![c](x.pdf)", "", source);

        assertTrue(result.contains("![a](data:image/jpeg;base64,eA== \"title\")"));
        assertTrue(result.contains("![b](data:image/svg+xml;base64,eA==)"));
        assertTrue("not an image type", result.contains("![c](x.pdf)"));
    }

    @Test
    public void doesNotRequestAbsoluteAddresses() {
        String markdown = "![a](https://host/x.png) ![b](//host/y.png) ![c](data:image/png;base64,AAAA)";

        assertEquals(markdown, GitMarkdownFetcher.inlineImages(markdown, "docs", source));
        assertTrue(requested.isEmpty());
    }

    @Test
    public void keepsPathWhenImageCannotBeLoaded() {
        String result = GitMarkdownFetcher.inlineImages("![a](gone.png)", "docs", path -> {
            throw new Exception("HTTP 404");
        });

        assertEquals("![a](gone.png)", result);
        assertFalse(result.contains("data:"));
    }

    private static final int MB = 1024 * 1024;

    @Test
    public void loadsAnImageUsedSeveralTimesOnce() {
        String result = GitMarkdownFetcher.inlineImages("![a](one.png) ![b](one.png) ![c](./one.png)", "docs", source);

        assertEquals("[docs/one.png, docs/./one.png]", requested.toString());
        assertEquals("every use is inlined, the other spelling is another path", 3, result.split("data:image/png;base64,eA==", -1).length - 1);
    }

    @Test
    public void stopsInliningAtTheByteLimitAndLoadsNothingMore() {
        // 4 MB each: two fit under the 10 MB limit, the third does not and nothing is loaded after it
        GitMarkdownFetcher.ImageSource big = path -> {
            requested.add(path);
            return new byte[4 * MB];
        };

        String result = GitMarkdownFetcher.inlineImages("![a](a.png) ![b](b.png) ![c](c.png) ![d](d.png)", "", big);

        assertTrue(result.contains("![a](data:image/png;base64,"));
        assertTrue(result.contains("![b](data:image/png;base64,"));
        assertTrue("does not fit", result.endsWith("![c](c.png) ![d](d.png)"));
        assertEquals("[/a.png, /b.png, /c.png]", requested.toString());
    }

    @Test
    public void aRepeatedImageCannotGrowTheResultPastTheLimit() {
        GitMarkdownFetcher.ImageSource big = path -> {
            requested.add(path);
            return new byte[4 * MB];
        };
        StringBuilder markdown = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            markdown.append("![a](a.png)");
        }

        String result = GitMarkdownFetcher.inlineImages(markdown.toString(), "", big);

        assertEquals("loaded once", 1, requested.size());
        assertTrue("two copies fit, the rest keep the path", result.length() < 12 * MB);
        assertTrue(result.endsWith("![a](a.png)"));
    }

    @Test
    public void doesNotLoadAnImageAgainAfterItFailed() {
        List<String> calls = new ArrayList<>();

        GitMarkdownFetcher.inlineImages("![a](gone.png) ![b](gone.png)", "", path -> {
            calls.add(path);
            throw new Exception("HTTP 404");
        });

        assertEquals(1, calls.size());
    }
}
