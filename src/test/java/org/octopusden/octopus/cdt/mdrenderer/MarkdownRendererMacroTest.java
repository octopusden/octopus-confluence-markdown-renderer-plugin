package org.octopusden.octopus.cdt.mdrenderer;

import com.atlassian.confluence.content.render.xhtml.ConversionContext;
import com.atlassian.confluence.content.render.xhtml.ConversionContextOutputType;
import com.atlassian.core.filters.ServletContextThreadLocal;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.TestHttpsServer.Reply;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.git.GitMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.MarkdownRenderer;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;

import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MarkdownRendererMacroTest {
    @Test
    public void escapesSourceNameOfMissingSource() {
        MarkdownRendererSettings noSources = new MarkdownRendererSettings(null, null) {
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

    private static final String API = "/rest/api/1.0/projects/PRJ/repos/repo";
    private static final String TWO_BRANCHES = "{\"values\":[{\"id\":\"refs/heads/master\",\"displayId\":\"master\"},"
            + "{\"id\":\"refs/heads/feature\",\"displayId\":\"feature\"}]}";
    private TestHttpsServer server;
    private boolean allowRawHtml;
    private long directoryTimeoutMs = MarkdownRenderer.DIRECTORY_TIMEOUT_MS;

    @Before
    public void startServer() throws Exception {
        server = TestHttpsServer.start();
        GitMarkdownFetcher.clearRefsCache();
    }

    @After
    public void stopServer() throws Exception {
        ServletContextThreadLocal.setRequest(null);
        server.close();
    }

    /** A Bitbucket with two branches that serves the given markdown for a file, and the given answer for the rest. */
    private void bitbucket(String markdown) {
        bitbucket(request -> null, markdown);
    }

    private void bitbucket(Function<String, Reply> special, String markdown) {
        server.respondWith(request -> {
            Reply reply = special.apply(request);
            if (reply != null) {
                return reply;
            }
            if (request.startsWith(API + "/branches")) {
                return Reply.ok(TWO_BRANCHES);
            }
            if (request.startsWith(API + "/tags")) {
                return Reply.ok("{\"values\":[]}");
            }
            if (request.contains("type=true")) {
                return Reply.ok("{\"type\":\"FILE\"}");
            }
            return Reply.ok(markdown);
        });
    }

    private String render(Map<String, String> extra, String requestedRef) {
        MarkdownRendererSettings settings = new MarkdownRendererSettings(null, null) {
            @Override
            public Map<String, SourceProperties> getDeserializedSourcesMap() {
                return Collections.singletonMap("git", new SourceProperties(SourceType.GIT, server.url(), "user", "pwd", allowRawHtml));
            }
        };
        ConversionContext context = (ConversionContext) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ConversionContext.class},
                (proxy, method, args) -> "getOutputType".equals(method.getName()) ? ConversionContextOutputType.DISPLAY.value() : null);
        HttpServletRequest request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> "getParameter".equals(method.getName()) && "mdref".equals(args[0]) ? requestedRef : null);
        ServletContextThreadLocal.setRequest(request);

        Map<String, String> parameters = new HashMap<>();
        parameters.put("sourceName", "git");
        parameters.put("projectKey", "PRJ");
        parameters.put("mainRepository", "repo");
        parameters.put("pathToMarkdownFile", "README.md");
        parameters.put("refSwitcher", "true");
        parameters.putAll(extra);
        MarkdownRendererMacro macro = new MarkdownRendererMacro(settings);
        macro.directoryTimeoutMs = directoryTimeoutMs;
        return macro.execute(parameters, null, context);
    }

    private boolean askedFor(String ref) {
        return server.requests().stream().anyMatch(request -> request.startsWith(API + "/raw/README.md?at=" + ref));
    }

    @Test
    public void rendersTheRefPickedInTheDropDown() {
        bitbucket("# Picked");

        String html = render(Collections.<String, String>emptyMap(), "refs/heads/feature");

        assertTrue(html, html.contains("Picked</h1>"));
        assertTrue(askedFor("refs%2Fheads%2Ffeature"));
        assertFalse(askedFor("master"));
    }

    @Test
    public void ignoresARefThatIsNotInTheDropDown() {
        bitbucket("# Default");

        String html = render(Collections.<String, String>emptyMap(), "refs/heads/nope<script>");

        assertTrue(html, html.contains("is not available, showing [master]"));
        assertFalse("the ref is shown as text", html.contains("nope<script>"));
        assertTrue(html.contains("nope&lt;script&gt;"));
        assertTrue(askedFor("master"));
        assertTrue("never asked the server for it", server.requests().stream().noneMatch(request -> request.contains("nope")));
    }

    @Test
    public void ignoresTheRequestedRefWhenTheListCannotBeLoaded() {
        // a failure to list must not turn into permission to open any ref
        bitbucket(request -> request.startsWith(API + "/branches") ? new Reply(500, "") : null, "# Default");

        String html = render(Collections.<String, String>emptyMap(), "refs/heads/feature");

        assertTrue(html, html.contains("Could not load branches and tags"));
        assertTrue(html.contains("Default</h1>"));
        assertTrue(askedFor("master"));
        assertFalse(askedFor("refs%2Fheads%2Ffeature"));
    }

    @Test
    public void ignoresTheRequestedRefWhenTheFilterIsInvalid() {
        bitbucket("# Default");

        String html = render(Collections.singletonMap("refFilter", "refs/heads/(unclosed"), "refs/heads/feature");

        assertTrue(html, html.contains("Invalid ref filter"));
        assertTrue(askedFor("master"));
    }

    @Test
    public void showsRawHtmlAsTextUnlessTheSourceAllowsIt() {
        bitbucket("<b>bold</b> <script>alert(1)</script>");

        String byDefault = render(Collections.<String, String>emptyMap(), null);
        allowRawHtml = true;
        String allowed = render(Collections.<String, String>emptyMap(), null);

        assertTrue(byDefault, byDefault.contains("&lt;b&gt;bold&lt;/b&gt;"));
        assertFalse(byDefault.contains("<script>alert"));
        assertTrue(allowed, allowed.contains("<b>bold</b>"));
        assertTrue(allowed.contains("<script>alert(1)</script>"));
    }

    @Test
    public void aMacroParameterCannotTurnTheEscapingOff() {
        // the parameters are the page editor's: an old macro that still has escapeHtml=false, or one written by an attacker, changes nothing
        bitbucket("<b>bold</b> <script>alert(1)</script>");

        String html = render(Collections.singletonMap("escapeHtml", "false"), null);

        assertTrue(html, html.contains("&lt;b&gt;bold&lt;/b&gt;"));
        assertFalse(html.contains("<script>alert"));
    }

    @Test
    public void rendersAtMost50FilesOfADirectory() {
        StringBuilder listing = new StringBuilder("{\"children\":{\"isLastPage\":true,\"values\":[");
        for (int i = 0; i < 60; i++) {
            listing.append(i == 0 ? "" : ",").append("{\"type\":\"FILE\",\"path\":{\"name\":\"f").append(i < 10 ? "0" : "").append(i).append(".md\"}}");
        }
        listing.append("]}}");
        bitbucket(request -> {
            if (request.startsWith(API + "/browse/docs?") && request.contains("type=true")) {
                return Reply.ok("{\"type\":\"DIRECTORY\"}");
            }
            if (request.startsWith(API + "/browse/docs?")) {
                return Reply.ok(listing.toString());
            }
            return request.startsWith(API + "/raw/docs/") ? Reply.ok("# Body") : null;
        }, "");

        String html = render(Collections.singletonMap("pathToMarkdownFile", "docs"), null);

        assertTrue(html, html.contains(">docs/f00.md<"));
        assertTrue(html.contains(">docs/f49.md<"));
        assertFalse(html.contains(">docs/f50.md<"));
        assertTrue(html.contains("Showing the first 50 of 60 markdown files."));
        assertEquals(50, server.requests().stream().filter(request -> request.startsWith(API + "/raw/docs/")).count());
    }

    @Test
    public void oneRefThatOverflowsTheFilterDoesNotTakeTheSwitcherAway() throws Exception {
        StringBuilder longName = new StringBuilder("refs/heads/");
        for (int i = 0; i < 50_000; i++) {
            longName.append('a');
        }
        bitbucket(request -> request.startsWith(API + "/branches")
                ? Reply.ok("{\"values\":[{\"id\":\"" + longName + "\",\"displayId\":\"long\"},{\"id\":\"refs/heads/feature\",\"displayId\":\"feature\"}]}")
                : null, "# Picked");

        String html = SmallStack.call(() -> render(Collections.singletonMap("refFilter", "(?:.|x)*"), "refs/heads/feature"));

        assertFalse(html, html.contains("Could not load"));
        assertTrue(html.contains(">feature</option>"));
        assertFalse("the long ref is not offered", html.contains(">long</option>"));
        assertTrue(html.contains("Picked</h1>"));
        assertTrue(askedFor("refs%2Fheads%2Ffeature"));
    }

    /** An answer that takes over 10 s: one byte every 100 ms. */
    private static Reply slowAnswer(String json) {
        StringBuilder padded = new StringBuilder(json.substring(0, json.length() - 1));
        for (int i = 0; i < 100; i++) {
            padded.append(' ');
        }
        return Reply.trickle(padded.append('}').toString(), 100);
    }

    private boolean askedForAnyFile() {
        return server.requests().stream().anyMatch(request -> request.startsWith(API + "/raw/"));
    }

    @Test
    public void aDirectoryCheckOutOfTimeDoesNotFetchTheFileInstead() {
        bitbucket(request -> request.contains("type=true") ? slowAnswer("{\"type\":\"FILE\"}") : null, "# Body");
        directoryTimeoutMs = 500;

        String html = render(Collections.<String, String>emptyMap(), null);

        assertTrue(html, html.contains("Time limit reached while checking the path."));
        assertFalse("the same server is not asked again for the file", askedForAnyFile());
        assertFalse(html.contains("Body</h1>"));
        assertTrue("the ref switcher stays", html.contains(">feature</option>"));
    }

    @Test
    public void aListingOutOfTimeKeepsTheRefSwitcher() {
        bitbucket(request -> {
            if (request.startsWith(API + "/browse/docs?") && request.contains("type=true")) {
                return Reply.ok("{\"type\":\"DIRECTORY\"}");
            }
            return request.startsWith(API + "/browse/docs?") ? slowAnswer("{\"children\":{\"values\":[],\"isLastPage\":true}}") : null;
        }, "# Body");
        directoryTimeoutMs = 500;

        String html = render(Collections.singletonMap("pathToMarkdownFile", "docs"), null);

        assertTrue(html, html.contains("Time limit reached while listing the directory."));
        assertFalse(askedForAnyFile());
        assertTrue("the ref switcher stays to pick another ref", html.contains(">feature</option>"));
    }
}
