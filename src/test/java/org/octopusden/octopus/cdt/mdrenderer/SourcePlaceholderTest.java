package org.octopusden.octopus.cdt.mdrenderer;

import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SourcePlaceholderTest {
    private static Map<String, String> params(String... keyValues) {
        Map<String, String> params = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            params.put(keyValues[i], keyValues[i + 1]);
        }
        return params;
    }

    @Test
    public void gitShowsRepositoryFileAndDefaultBranch() {
        SourceProperties git = new SourceProperties(SourceType.GIT, "https://git.example.com", "u", "secret");
        String svg = SourcePlaceholder.render("Bitbucket", git,
                params("projectKey", "CDT-X", "mainRepository", "dialects", "pathToMarkdownFile", "a/README.md", "branch", " ", "svnCountry", " "));
        assertTrue(svg.contains("Bitbucket"));
        assertTrue(svg.contains("https://git.example.com"));
        assertTrue(svg.contains("CDT-X / dialects"));
        assertTrue(svg.contains("a/README.md"));
        assertTrue(svg.contains(">master<"));
        assertFalse(svg.contains("secret"));
    }

    @Test
    public void gitShowsRefSwitcherStateAndFilter() {
        SourceProperties git = new SourceProperties(SourceType.GIT, "https://git.example.com", "u", "p");
        String on = SourcePlaceholder.render("G", git, params("refSwitcher", "true", "refFilter", "refs/tags/v.*"));
        assertTrue(on.contains(">on<"));
        assertTrue(on.contains("refs/tags/v.*"));
        // the macro browser does not store a Ref Filter equal to the default
        assertTrue(SourcePlaceholder.render("G", git, params("refSwitcher", "true")).contains("refs/(heads|tags)/.*"));
        String off = SourcePlaceholder.render("G", git, params("refFilter", " "));
        assertTrue(off.contains(">off<"));
        assertFalse(off.contains("Ref filter"));
    }

    @Test
    public void svnShowsClientAndDefaultBranchPath() {
        SourceProperties svn = new SourceProperties(SourceType.SUBVERSION, "https://svn.example.com/repo", "u", "p");
        String svg = SourcePlaceholder.render("Svn", svn, params("svnCountry", "Italy", "projectKey", "OWI_ITA", "pathToMarkdownFile", "README.md"));
        assertTrue(svg.contains("Italy / OWI_ITA"));
        assertTrue(svg.contains("branches/int"));
    }

    @Test
    public void plainUrlHidesCredentialsAndQuery() {
        SourceProperties plain = new SourceProperties(SourceType.PLAIN_URL, null, null, null);
        String svg = SourcePlaceholder.render("Plain URL", plain, params("plainUrl", "https://user:pwd@host.example.com:8443/a/README.md?token=abc"));
        assertTrue(svg.contains("https://host.example.com:8443/a/README.md"));
        assertFalse(svg.contains("pwd"));
        assertFalse(svg.contains("token"));
    }

    @Test
    public void unknownSourceIsFlaggedAndNameIsEscaped() {
        String svg = SourcePlaceholder.render("<b>&", null, params());
        assertTrue(svg.contains("no longer available"));
        assertTrue(svg.contains("&lt;b&gt;&amp;"));
        assertFalse(svg.contains("<b>"));
    }

    @Test
    public void withoutCredentialsRejectsGarbage() {
        assertNull(SourcePlaceholder.withoutCredentials("not a url"));
        assertNull(SourcePlaceholder.withoutCredentials(" "));
        assertEquals("https://h/p", SourcePlaceholder.withoutCredentials("https://u:p@h/p?q=1"));
    }
}
