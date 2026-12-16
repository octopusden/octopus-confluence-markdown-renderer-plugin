package org.octopusden.octopus.cdt.mdrenderer.git;

import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.MarkdownRenderer;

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

    @Test
    public void inlinesReferenceImagesThroughTheirDefinition() {
        String markdown = "![a][logo] and ![b][Logo] and [a link][other]\n\n[logo]: img/logo.png \"t\"\n[other]: other.png\n";

        String result = GitMarkdownFetcher.inlineImages(markdown, "docs", source);

        assertEquals("![a][logo] and ![b][Logo] and [a link][other]\n\n[logo]: data:image/png;base64,eA== \"t\"\n[other]: other.png\n", result);
        assertEquals("loaded once for both images, the link's definition is left alone", "[docs/img/logo.png]", requested.toString());
    }

    @Test
    public void inlinesADefinitionThatComesBeforeItsImage() {
        String result = GitMarkdownFetcher.inlineImages("[logo]: logo.png\n\n![a][logo] ![b](b.png)\n", "", source);

        assertEquals("[logo]: data:image/png;base64,eA==\n\n![a][logo] ![b](data:image/png;base64,eA==)\n", result);
        assertEquals("[/logo.png, /b.png]", requested.toString());
    }

    @Test
    public void requestsThePathTheRendererWouldLinkTo() {
        String result = GitMarkdownFetcher.inlineImages("![a](my%20file.png) ![b](img\\_1.png) ![c](<pics/c.png>)", "", source);

        assertEquals("![a](data:image/png;base64,eA==) ![b](data:image/png;base64,eA==) ![c](<data:image/png;base64,eA==>)", result);
        assertEquals("[/my file.png, /img_1.png, /pics/c.png]", requested.toString());
    }

    @Test
    public void dropsTheQueryAndKeepsTheFragment() {
        String result = GitMarkdownFetcher.inlineImages("![a](a.png?raw=true) ![b](b.png#top) ![c](#only-anchor)", "", source);

        assertEquals("![a](data:image/png;base64,eA==) ![b](data:image/png;base64,eA==#top) ![c](#only-anchor)", result);
        assertEquals("[/a.png, /b.png]", requested.toString());
    }

    @Test
    public void decodesPercentEscapesAsUtf8AndKeepsAnEncodedBackslash() {
        String result = GitMarkdownFetcher.inlineImages("![a](caf%C3%A9.png) ![b](a%5Cb.png) ![c](win\\dir.png) ![d](100%.png) ![e](100%25%20off%.png)", "", source);

        assertFalse(result, result.contains(".png)"));
        assertEquals("[/caf\u00e9.png, /a\\b.png, /win/dir.png, /100%.png, /100% off%.png]", requested.toString());
    }

    @Test
    public void keepsTheFragmentOfAnInlinedImage() {
        String result = GitMarkdownFetcher.inlineImages("![x](map.svg#detail)", "", source);

        assertEquals("![x](data:image/svg+xml;base64,eA==#detail)", result);
        assertEquals("[/map.svg]", requested.toString());
        // the fragment as the renderer reads it, written back so that the renderer reads the same again
        assertEquals("![x](data:image/svg+xml;base64,eA==#detail) ![y](data:image/svg+xml;base64,eA==#detail) ![z](data:image/svg+xml;base64,eA==#a\\)b)",
                GitMarkdownFetcher.inlineImages("![x](map&#46;svg#detail) ![y](map.svg&num;detail) ![z](map.svg#a\\)b)", "", source));
        assertEquals("![v](<data:image/svg+xml;base64,eA==#svgView\\(viewBox\\(0,0,200,200\\)\\)>) ![p](data:image/svg+xml;base64,eA==#a%20b)",
                GitMarkdownFetcher.inlineImages("![v](<map.svg#svgView(viewBox(0,0,200,200))>) ![p](map.svg#a%20b)", "", source));
    }

    @Test
    public void leavesADefinitionThatALinkUsesToo() {
        String markdown = "![x][r] [open][r]\n\n[r]: a.png\n";

        assertEquals("the link must not point to the image data", markdown, GitMarkdownFetcher.inlineImages(markdown, "", source));
        assertTrue(requested.isEmpty());
    }

    @Test
    public void countsEveryUseOfAReferenceImageAgainstTheLimit() {
        byte[] big = new byte[(int) (GitMarkdownFetcher.IMAGES_BYTES_LIMIT / 3) + 1];
        GitMarkdownFetcher.ImageSource bigImages = path -> big;
        String used3Times = "![a][r] ![b][r] ![c][r]\n\n[r]: big.png\n";
        String used2Times = "![a][r] ![b][r]\n\n[r]: big.png\n";

        assertEquals("the renderer would repeat it 3 times: over the limit", used3Times, GitMarkdownFetcher.inlineImages(used3Times, "", bigImages));
        assertTrue("2 times fit", GitMarkdownFetcher.inlineImages(used2Times, "", bigImages).contains("[r]: data:image/png;base64,"));
    }

    @Test
    public void aReferenceTooBigForItsRepeatsLeavesRoomForSmallerImages() {
        byte[] big = new byte[(int) (GitMarkdownFetcher.IMAGES_BYTES_LIMIT / 3) + 1];
        GitMarkdownFetcher.ImageSource images = path -> path.endsWith("big.png") ? big : new byte[1];

        String result = GitMarkdownFetcher.inlineImages("[r]: big.png\n\n![a][r] ![b][r] ![c][r] ![small](s.png)\n", "", images);

        assertTrue(result, result.startsWith("[r]: big.png\n"));
        assertTrue(result.contains("![small](data:image/png;base64,AA==)"));
    }

    @Test
    public void theRendererShowsTheFragmentItWouldHaveShownForThePath() {
        String markdown = "![v](<map.svg#svgView(viewBox(0,0,200,200))>) ![s](map.svg#a&#32;b) ![p](map.svg#a%20b) ![q](map.svg#a\\)b)";

        String html = new MarkdownRenderer().fetchAndRender(() -> GitMarkdownFetcher.inlineImages(markdown, "", source));

        assertTrue(html, html.contains("src=\"data:image/svg+xml;base64,eA==#svgView(viewBox(0,0,200,200))\""));
        assertTrue(html.contains("src=\"data:image/svg+xml;base64,eA==#a%20b\" alt=\"s\""));
        assertTrue(html.contains("src=\"data:image/svg+xml;base64,eA==#a%20b\" alt=\"p\""));
        assertTrue(html.contains("src=\"data:image/svg+xml;base64,eA==#a)b\""));
    }

    @Test
    public void anotherUseOfTheSameFileThatFitsIsInlined() {
        byte[] big = new byte[(int) (GitMarkdownFetcher.IMAGES_BYTES_LIMIT / 3) + 1];
        List<String> asked = new ArrayList<>();
        GitMarkdownFetcher.ImageSource images = path -> {
            asked.add(path);
            return big;
        };

        String result = GitMarkdownFetcher.inlineImages("[r]: chart.png\n\n![a][r] ![b][r] ![c][r] ![single](chart.png)\n", "", images);

        assertTrue("the reference's repeats do not fit", result.startsWith("[r]: chart.png\n"));
        assertTrue("one more use fits", result.contains("![single](data:image/png;base64,"));
        assertEquals("loaded again for the use that fits", 2, asked.size());
    }

    @Test
    public void keepsNoImageWhoseRepeatsDoNotFitAndDoesNotLoadItAgainForAUseThatCannotFit() {
        byte[] big = new byte[(int) (GitMarkdownFetcher.IMAGES_BYTES_LIMIT / 3) + 1];
        List<String> asked = new ArrayList<>();
        GitMarkdownFetcher.ImageSource images = path -> {
            asked.add(path);
            return big;
        };
        StringBuilder markdown = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            markdown.append("![a][r").append(i).append("] ![b][r").append(i).append("] ![c][r").append(i).append("]\n\n");
        }
        for (int i = 0; i < 50; i++) {
            markdown.append("[r").append(i).append("]: f").append(i).append(".png\n");
        }
        markdown.append("[s]: f0.png\n\n![x][s] ![y][s] ![z][s]\n");

        String result = GitMarkdownFetcher.inlineImages(markdown.toString(), "", images);

        assertFalse(result.contains("data:"));
        assertEquals("each file once; f0 is not asked again for a use it cannot fit", 50, asked.size());
    }

    @Test
    public void anInlinedImageIsNotLoadedAgainAfterAUseThatDoesNotFit() {
        byte[] image = new byte[(int) (GitMarkdownFetcher.IMAGES_BYTES_LIMIT * 3 / 10)];
        List<String> asked = new ArrayList<>();
        GitMarkdownFetcher.ImageSource images = path -> {
            asked.add(path);
            return image;
        };
        String markdown = "[a]: p.png\n\n![](p.png)\n\n[b]: p.png\n\n![](p.png)\n\n![][a] ![][a] ![][a] ![][a] ![][b] ![][b] ![][b] ![][b]\n";

        String result = GitMarkdownFetcher.inlineImages(markdown, "", images);

        assertTrue(result, result.startsWith("[a]: p.png\n\n![](data:image/png;base64,"));
        assertTrue("the second single use fits too", result.contains("[b]: p.png\n\n![](data:image/png;base64,"));
        assertEquals("dropped once before it was inlined, then kept", 2, asked.size());
    }
}
