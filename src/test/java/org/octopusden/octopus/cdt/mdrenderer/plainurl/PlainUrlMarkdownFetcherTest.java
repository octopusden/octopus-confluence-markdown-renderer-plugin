package org.octopusden.octopus.cdt.mdrenderer.plainurl;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlainUrlMarkdownFetcherTest {
    @Test
    public void refusesFileUrlsInsteadOfReadingLocalFiles() throws Exception {
        File secret = File.createTempFile("secret", ".md");
        secret.deleteOnExit();
        Files.write(secret.toPath(), "top-secret-content".getBytes(StandardCharsets.UTF_8));

        String markdown = new PlainUrlMarkdownFetcher(secret.toURI().toString()).fetch();

        assertFalse(markdown.contains("top-secret-content"));
        assertTrue(markdown.contains("http"));
    }

    @Test
    public void escapesHtmlInErrorText() {
        String markdown = new PlainUrlMarkdownFetcher("<script>alert(1)</script>").fetch();

        assertFalse(markdown.contains("<script>"));
    }
}
