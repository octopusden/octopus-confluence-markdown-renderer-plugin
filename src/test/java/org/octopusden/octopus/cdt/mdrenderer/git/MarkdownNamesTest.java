package org.octopusden.octopus.cdt.mdrenderer.git;

import com.google.gson.Gson;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class MarkdownNamesTest {
    // shape of GET .../browse/{dir}?at=... in Bitbucket Server
    private static final String PAGE = "{\"children\":{\"size\":6,\"isLastPage\":true,\"values\":["
            + "{\"path\":{\"name\":\"sub\"},\"type\":\"DIRECTORY\"},"
            + "{\"path\":{\"name\":\"b.md\"},\"type\":\"FILE\"},"
            + "{\"path\":{\"name\":\"notes.txt\"},\"type\":\"FILE\"},"
            + "{\"path\":{\"name\":\"README.MD\"},\"type\":\"FILE\"},"
            + "{\"path\":{\"name\":\"A.markdown\"},\"type\":\"FILE\"},"
            + "{\"path\":{\"name\":\"docs.md\"},\"type\":\"DIRECTORY\"}]}}";

    @Test
    public void keepsOnlyMarkdownFilesReadmeFirst() {
        GitMarkdownFetcher.BrowsePage page = new Gson().fromJson(PAGE, GitMarkdownFetcher.BrowsePage.class);
        assertEquals(Arrays.asList("README.MD", "A.markdown", "b.md"), GitMarkdownFetcher.markdownNames(page.children.values));
    }
}
