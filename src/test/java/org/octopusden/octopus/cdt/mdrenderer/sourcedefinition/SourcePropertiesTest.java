package org.octopusden.octopus.cdt.mdrenderer.sourcedefinition;

import com.google.gson.Gson;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SourcePropertiesTest {
    @Test
    public void readsWhatGsonWrote() {
        String json = new Gson().toJson(new SourceProperties(SourceType.GIT, "https://git.example.com", "user", "pwd"));

        SourceProperties read = new SourceProperties(json);

        assertEquals(SourceType.GIT, read.getSourceType());
        assertEquals("https://git.example.com", read.getSourceUrl());
        assertEquals("user", read.getSourceUsername());
        assertEquals("pwd", read.getSourcePassword());
    }

    @Test
    public void missingTypeIsDeprecatedInsteadOfBreakingTheList() {
        assertEquals(SourceType.DEPRECATED, new SourceProperties("{\"sourceUrl\":\"https://x\"}").getSourceType());
    }

    @Test
    public void missingFieldsAreNullAndUnknownTypeIsDeprecated() {
        SourceProperties read = new SourceProperties("{\"sourceType\":\"GONE\"}");

        assertEquals(SourceType.DEPRECATED, read.getSourceType());
        assertNull(read.getSourceUrl());
        assertNull(read.getSourceUsername());
        assertNull(read.getSourcePassword());
    }
}
