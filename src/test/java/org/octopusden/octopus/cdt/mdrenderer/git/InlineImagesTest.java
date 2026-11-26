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
}
