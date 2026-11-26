package org.octopusden.octopus.cdt.mdrenderer;

import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;

import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MarkdownRendererMacroTest {
    @Test
    public void escapesSourceNameOfMissingSource() {
        MarkdownRendererSettings noSources = new MarkdownRendererSettings(null) {
            @Override
            public Map<String, SourceProperties> getDeserializedSourcesMap() {
                return Collections.emptyMap();
            }
        };

        String html = new MarkdownRendererMacro(noSources)
                .execute(Collections.singletonMap("sourceName", "<script>alert(1)</script>"), null, null);

        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
    }
}
