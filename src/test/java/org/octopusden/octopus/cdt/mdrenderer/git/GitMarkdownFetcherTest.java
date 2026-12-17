package org.octopusden.octopus.cdt.mdrenderer.git;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.SmallStack;
import org.octopusden.octopus.cdt.mdrenderer.TestHttpsServer;
import org.octopusden.octopus.cdt.mdrenderer.TestHttpsServer.Reply;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;

import javax.net.ssl.HttpsURLConnection;
import java.net.Socket;
import java.net.SocketException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class GitMarkdownFetcherTest {
    private static final String API = "/rest/api/1.0/projects/PRJ/repos/repo";
    private TestHttpsServer server;

    @Before
    public void startServer() throws Exception {
        server = TestHttpsServer.start();
        GitMarkdownFetcher.clearRefsCache();
    }

    @After
    public void stopServer() throws Exception {
        server.close();
    }

    private GitMarkdownFetcher fetcher(String path) throws Exception {
        return new GitMarkdownFetcher(new SourceProperties(SourceType.GIT, server.url(), "user", "pwd"), "PRJ", "repo", path, "master");
    }

    private static long inAMinute() {
        return System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    @Test
    public void listsBranchesBeforeTagsAndAppliesTheFilter() throws Exception {
        server.respondWith(request -> request.startsWith(API + "/branches")
                ? Reply.ok("{\"values\":[{\"id\":\"refs/heads/master\",\"displayId\":\"master\"},{\"id\":\"refs/heads/dev\",\"displayId\":\"dev\"}]}")
                : Reply.ok("{\"values\":[{\"id\":\"refs/tags/v1\",\"displayId\":\"v1\"}]}"));

        Map<String, String> all = fetcher("README.md").listRefs(Pattern.compile("refs/(heads|tags)/.*"));
        Map<String, String> branches = fetcher("README.md").listRefs(Pattern.compile("refs/heads/.*"));

        assertEquals("[refs/heads/master, refs/heads/dev, refs/tags/v1]", all.keySet().toString());
        assertEquals("v1", all.get("refs/tags/v1"));
        assertEquals("[refs/heads/master, refs/heads/dev]", branches.keySet().toString());
        assertEquals("Basic dXNlcjpwd2Q=", server.lastAuthorization());
    }

    @Test
    public void asksTheServerOnlyOncePerMinuteForTheSameRepositoryAndFilter() throws Exception {
        server.respondWith(request -> request.startsWith(API + "/branches")
                ? Reply.ok("{\"values\":[{\"id\":\"refs/heads/master\",\"displayId\":\"master\"}]}")
                : Reply.ok("{}"));

        fetcher("README.md").listRefs(Pattern.compile(".*"));
        fetcher("README.md").listRefs(Pattern.compile(".*"));
        assertEquals("branches and tags once", 2, server.requests().size());

        fetcher("README.md").listRefs(Pattern.compile("refs/heads/.*"));
        assertEquals("another filter is another answer", 4, server.requests().size());
    }

    @Test
    public void listsNothingForEmptyOrNullAnswers() throws Exception {
        // no body at all, "values": null, null entries, an entry without id: none of it may fail the page
        server.respondWith(request -> request.startsWith(API + "/branches")
                ? new Reply(200, "")
                : Reply.ok("{\"values\":null}"));
        assertTrue(fetcher("README.md").listRefs(Pattern.compile(".*")).isEmpty());
        GitMarkdownFetcher.clearRefsCache();

        server.respondWith(request -> request.startsWith(API + "/branches")
                ? Reply.ok("{\"values\":[null,{\"displayId\":\"x\"},{\"id\":\"refs/heads/a\"}]}")
                : Reply.ok("{}"));
        Map<String, String> refs = fetcher("README.md").listRefs(Pattern.compile(".*"));

        assertEquals("{refs/heads/a=refs/heads/a}", refs.toString());
    }

    @Test
    public void stopsAFilterThatTakesTooLong() throws Exception {
        String id = "refs/heads/" + repeat('a', 52) + "!";
        server.respondWith(request -> request.startsWith(API + "/branches")
                ? Reply.ok("{\"values\":[{\"id\":\"" + id + "\",\"displayId\":\"x\"}]}")
                : Reply.ok("{}"));
        GitMarkdownFetcher fetcher = fetcher("README.md");

        long start = System.nanoTime();
        GitMarkdownFetcher.RefFilterException e = assertThrows(GitMarkdownFetcher.RefFilterException.class,
                () -> fetcher.listRefs(Pattern.compile("(.*a){12}"), 200));

        assertTrue(e.getMessage(), e.getMessage().contains("200 ms"));
        assertTrue("gives up in time", (System.nanoTime() - start) / 1_000_000 < 5_000);
    }

    @Test
    public void aFastFilterIsNotAffectedByTheLimit() throws Exception {
        server.respondWith(request -> Reply.ok("{\"values\":[{\"id\":\"refs/heads/a\",\"displayId\":\"a\"}]}"));

        assertEquals("[refs/heads/a]", fetcher("README.md").listRefs(Pattern.compile("refs/heads/.*"), 200).keySet().toString());
    }

    @Test
    public void reportsWhatTheServerSaid() throws Exception {
        server.respondWith(request -> new Reply(401, "{\"errors\":[{\"message\":\"bad credentials\"},{\"message\":\"again\"}]}"));
        Exception json = assertThrows(Exception.class, () -> fetcher("README.md").isDirectory(inAMinute()));
        assertEquals("HTTP 401: bad credentials: again", json.getMessage());

        server.respondWith(request -> new Reply(502, "<html>Bad Gateway</html>"));
        Exception html = assertThrows(Exception.class, () -> fetcher("README.md").isDirectory(inAMinute()));
        assertEquals("HTTP 502", html.getMessage());
    }

    @Test
    public void tellsADirectoryFromAFile() throws Exception {
        server.respondWith(request -> Reply.ok(request.startsWith(API + "/browse/docs?") ? "{\"type\":\"DIRECTORY\"}" : "{\"type\":\"FILE\"}"));

        assertTrue(fetcher("docs").isDirectory(inAMinute()));
        assertFalse(fetcher("docs/a.md").isDirectory(inAMinute()));
        assertTrue(server.requests().contains(API + "/browse/docs?at=master&type=true"));
    }

    @Test
    public void followsThePagesOfADirectoryListing() throws Exception {
        server.respondWith(request -> request.contains("start=0")
                ? Reply.ok("{\"children\":{\"values\":[{\"path\":{\"name\":\"b.md\"},\"type\":\"FILE\"},{\"path\":{\"name\":\"x.txt\"},\"type\":\"FILE\"}],"
                        + "\"isLastPage\":false,\"nextPageStart\":2}}")
                : Reply.ok("{\"children\":{\"values\":[{\"path\":{\"name\":\"README.md\"},\"type\":\"FILE\"},{\"path\":{\"name\":\"sub\"},\"type\":\"DIRECTORY\"}],"
                        + "\"isLastPage\":true}}"));

        List<String> names = fetcher("docs").listMarkdownFiles(inAMinute());

        assertEquals("[README.md, b.md]", names.toString());
        assertEquals(2, server.requests().size());
        assertTrue(server.requests().get(1).contains("start=2"));
    }

    @Test
    public void stopsWhenTheServerDoesNotAdvance() throws Exception {
        // a page that says "more" but points at the start again would loop until the page limit
        server.respondWith(request -> Reply.ok("{\"children\":{\"values\":[{\"path\":{\"name\":\"a.md\"},\"type\":\"FILE\"}],"
                + "\"isLastPage\":false,\"nextPageStart\":0}}"));

        assertEquals("[a.md]", fetcher("docs").listMarkdownFiles(inAMinute()).toString());
        assertEquals(1, server.requests().size());
    }

    @Test
    public void doesNotCheckThePathOnceTheDeadlineHasPassed() throws Exception {
        server.respondWith(request -> Reply.ok("{\"type\":\"DIRECTORY\"}"));

        Exception e = assertThrows(Exception.class, () -> fetcher("docs").isDirectory(System.nanoTime() - 1));

        assertEquals("Time limit reached while checking the path.", e.getMessage());
        assertTrue(server.requests().isEmpty());
    }

    // each byte comes well within the read timeout, the whole answer would take 10 s
    private static Reply slowAnswer(String json) {
        return Reply.trickle(json.substring(0, json.length() - 1) + repeat(' ', 100) + "}", 100);
    }

    /** Answers every request slowly; returns when the last request reached the server, 0 while none has. */
    private AtomicLong slowServer(String json) {
        AtomicLong received = new AtomicLong();
        server.respondWith(request -> {
            received.set(System.nanoTime());
            return slowAnswer(json);
        });
        return received;
    }

    /** The request was sent in time, so it was the slow answer that ran into the deadline, not a slow connection. */
    private static void assertReceivedBefore(AtomicLong received, long deadline) {
        assertTrue("the request reached the server before the deadline", received.get() != 0 && received.get() - deadline < 0);
    }

    private static long millisSince(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    @Test
    public void givesUpOnASlowPathCheckAtTheDeadline() throws Exception {
        AtomicLong received = slowServer("{\"type\":\"DIRECTORY\"}");
        long started = System.nanoTime();
        long deadline = started + TimeUnit.MILLISECONDS.toNanos(500);

        Exception e = assertThrows(GitMarkdownFetcher.TimeLimitException.class, () -> fetcher("docs").isDirectory(deadline));

        assertEquals("Time limit reached while checking the path.", e.getMessage());
        assertReceivedBefore(received, deadline);
        assertTrue("took " + millisSince(started) + " ms", millisSince(started) < 3_000);
    }

    @Test
    public void givesUpOnASlowListingAtTheDeadline() throws Exception {
        AtomicLong received = slowServer("{\"children\":{\"values\":[],\"isLastPage\":true}}");
        long started = System.nanoTime();
        long deadline = started + TimeUnit.MILLISECONDS.toNanos(500);

        Exception e = assertThrows(GitMarkdownFetcher.TimeLimitException.class, () -> fetcher("docs").listMarkdownFiles(deadline));

        assertEquals("Time limit reached while listing the directory.", e.getMessage());
        assertReceivedBefore(received, deadline);
        assertNotNull("what the request ended with is kept", e.getCause());
        assertTrue("took " + millisSince(started) + " ms", millisSince(started) < 3_000);
    }

    @Test
    public void opensNoConnectionThatCouldNotBeCutOff() throws Exception {
        GitMarkdownFetcher.CutOffSockets sockets = new GitMarkdownFetcher.CutOffSockets(HttpsURLConnection.getDefaultSSLSocketFactory());
        sockets.cutOff();
        Socket plain = new Socket();

        // the deadline passed while connecting: no TLS over the plain socket, and no direct connection instead
        assertThrows(SocketException.class, () -> sockets.createSocket(plain, "localhost", 443, true));
        assertTrue(plain.isClosed());
        assertThrows(SocketException.class, () -> sockets.createSocket("localhost", 443));
    }

    @Test
    public void doesNotListOnceTheDeadlineHasPassed() throws Exception {
        server.respondWith(request -> Reply.ok("{\"children\":{\"values\":[],\"isLastPage\":true}}"));

        Exception e = assertThrows(Exception.class, () -> fetcher("docs").listMarkdownFiles(System.nanoTime() - 1));

        assertEquals("Time limit reached while listing the directory.", e.getMessage());
        assertTrue(server.requests().isEmpty());
    }

    @Test
    public void listsNothingForAnEmptyOrNullListing() throws Exception {
        server.respondWith(request -> new Reply(200, ""));
        assertTrue(fetcher("docs").listMarkdownFiles(inAMinute()).isEmpty());

        server.respondWith(request -> Reply.ok("{\"children\":{\"values\":[null,{\"type\":\"FILE\"}]}}"));
        assertTrue(fetcher("docs").listMarkdownFiles(inAMinute()).isEmpty());
    }

    @Test
    public void inlinesRelativeImagesFromTheRepository() throws Exception {
        server.respondWith(request -> Reply.ok(request.startsWith(API + "/raw/docs/README.md") ? "# T\n![p](pic.png)" : "x"));

        String markdown = fetcher("docs/README.md").fetch();

        assertEquals("# T\n![p](data:image/png;base64,eA==)", markdown);
        assertTrue(server.requests().contains(API + "/raw/docs/pic.png?at=master"));
    }

    @Test
    public void refusesASourceThatIsNotHttps() throws Exception {
        GitMarkdownFetcher plain = new GitMarkdownFetcher(new SourceProperties(SourceType.GIT, "http://127.0.0.1:1", "u", "p"),
                "PRJ", "repo", "README.md", "master");

        assertEquals("**Unsupported protocol. Use HTTPS.**", plain.fetch());
    }

    @Test
    public void leavesOutARefThatOverflowsTheFilterAndListsTheRest() throws Exception {
        // (.|x)* recurses once per character: on a name this long it overflows the stack
        String longId = "refs/heads/" + repeat('a', 50_000);
        server.respondWith(request -> request.startsWith(API + "/branches")
                ? Reply.ok("{\"values\":[{\"id\":\"" + longId + "\",\"displayId\":\"long\"},{\"id\":\"refs/heads/short\",\"displayId\":\"short\"}]}")
                : Reply.ok("{}"));
        GitMarkdownFetcher fetcher = fetcher("README.md");

        Map<String, String> refs = SmallStack.call(() -> fetcher.listRefs(Pattern.compile("(?:.|x)*"), 60_000));

        assertEquals("{refs/heads/short=short}", refs.toString());
    }
}
