package org.octopusden.octopus.cdt.mdrenderer.sourcedefinition;

import com.google.gson.Gson;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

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

    @Test
    public void rawHtmlIsOffUnlessTheAdministratorTurnedItOn() {
        assertFalse(new SourceProperties(SourceType.GIT, "https://x", "u", "p").isAllowRawHtml());
        // a source saved before the setting existed
        assertFalse(new SourceProperties("{\"sourceType\":\"GIT\",\"sourceUrl\":\"https://x\"}").isAllowRawHtml());
        // anything that is not a plain true/false must not break the list or switch it on
        assertFalse(new SourceProperties("{\"sourceType\":\"GIT\",\"allowRawHtml\":{\"a\":1}}").isAllowRawHtml());
        assertFalse(new SourceProperties("{\"sourceType\":\"GIT\",\"allowRawHtml\":null}").isAllowRawHtml());
        assertFalse(new SourceProperties("{\"sourceType\":\"GIT\",\"allowRawHtml\":\"yes\"}").isAllowRawHtml());
    }

    @Test
    public void rawHtmlSettingSurvivesTheRoundTripThroughJson() {
        String json = new Gson().toJson(new SourceProperties(SourceType.GIT, "https://x", "u", "p", true));

        assertTrue(new SourceProperties(json).isAllowRawHtml());
    }
}
