package org.octopusden.octopus.cdt.mdrenderer.git;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RefSwitcherTest {
    private static Map<String, String> refs() {
        Map<String, String> refs = new LinkedHashMap<>();
        refs.put("refs/heads/master", "master");
        refs.put("refs/heads/release/5.3", "release/5.3");
        refs.put("refs/tags/v5.3.2", "v5.3.2");
        return refs;
    }

    @Test
    public void selectsDefaultBranchByShortName() {
        String html = RefSwitcher.render(refs(), "master", null);
        assertTrue(html.contains("<option value=\"refs/heads/master\" selected>master</option>"));
        assertTrue(html.contains("<optgroup label=\"Branches\">"));
        assertTrue(html.contains("<optgroup label=\"Tags\"><option value=\"refs/tags/v5.3.2\">v5.3.2</option></optgroup>"));
        assertFalse(html.contains("value=\"\""));
        assertFalse(html.contains("aui-message"));
    }

    @Test
    public void selectsRequestedTagById() {
        String html = RefSwitcher.render(refs(), "refs/tags/v5.3.2", null);
        assertTrue(html.contains("<option value=\"refs/tags/v5.3.2\" selected>"));
        assertTrue(html.contains("<option value=\"refs/heads/master\">"));
    }

    @Test
    public void keepsUnlistedDefaultAsEmptyOption() {
        String html = RefSwitcher.render(refs(), "a1b2c3d", null);
        assertTrue(html.contains("<option value=\"\" selected>a1b2c3d</option>"));
    }

    @Test
    public void omitsEmptyGroupsAndEscapesText() {
        Map<String, String> refs = new LinkedHashMap<>();
        refs.put("refs/heads/<x>", "<x>");
        String html = RefSwitcher.render(refs, "<x>", "Ref [<script>] is not available");
        assertFalse(html.contains("label=\"Tags\""));
        assertFalse(html.contains("<x>"));
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("aui-message-warning"));
    }
}
