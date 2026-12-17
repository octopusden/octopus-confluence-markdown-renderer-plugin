package org.octopusden.octopus.cdt.mdrenderer.git;

import com.atlassian.confluence.util.HtmlUtil;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.ImageRef;
import com.vladsch.flexmark.ast.LinkRef;
import com.vladsch.flexmark.ast.Reference;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.sequence.BasedSequence;
import com.vladsch.flexmark.util.sequence.Escaping;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.IMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.MarkdownRenderer;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.UrlText;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GitMarkdownFetcher implements IMarkdownFetcher {
    // http://..., data:..., //host/..., #anchor: nothing to load from the repository
    private static final Pattern PERCENT_RUN = Pattern.compile("(%[0-9A-Fa-f]{2})+");
    // punctuation a fragment keeps as it is in markdown, the rest is backslash-escaped
    private static final String FRAGMENT_SAFE = "._~:@!$*+,;=/?-%";
    private static final Pattern NOT_RELATIVE = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*:|//|#)");
    private static final Map<String, String> IMAGE_TYPES = new HashMap<>();
    static {
        IMAGE_TYPES.put("png", "image/png");
        IMAGE_TYPES.put("jpg", "image/jpeg");
        IMAGE_TYPES.put("jpeg", "image/jpeg");
        IMAGE_TYPES.put("gif", "image/gif");
        IMAGE_TYPES.put("svg", "image/svg+xml");
        IMAGE_TYPES.put("webp", "image/webp");
    }
    private static final Logger LOG = LoggerFactory.getLogger(GitMarkdownFetcher.class);
    private static final Gson GSON = new GsonBuilder().create();
    // shortcut: only the most recently modified refs of each kind are listed, add paging if repos need more
    private static final int REFS_LIMIT = 100;
    // shortcut: a directory listing stops after this many entries, the file limit in the macro is far below it
    private static final int LIST_PAGE_SIZE = 1000;
    private static final int LIST_PAGES_LIMIT = 5;
    // the Ref Filter is a regex typed by the page editor: matching it must not hold a request thread for long.
    // Admins can change the limit with -Dmdrenderer.refFilterTimeoutMs=...
    static final long REF_FILTER_TIMEOUT_MS = Long.getLong("mdrenderer.refFilterTimeoutMs", 5_000L);
    // listRefs answers are kept this long, so a page view does not ask the git server (and run the filter) every time.
    // A branch pushed in the meantime shows up within this time. Admins can change it with -Dmdrenderer.refsCacheMs=...
    static final long REFS_CACHE_MS = Long.getLong("mdrenderer.refsCacheMs", 60_000L);
    // shortcut: when full the cache is emptied, not trimmed; add LRU if many repos x filters are in use
    private static final int REFS_CACHE_MAX = 200;
    private static final Map<String, CachedRefs> REFS_CACHE = new ConcurrentHashMap<>();
    // closes the connection of a request that must be done by a deadline. One daemon thread for all views, gone when idle
    private static final ScheduledThreadPoolExecutor DEADLINE_TIMER = newDeadlineTimer();

    private static ScheduledThreadPoolExecutor newDeadlineTimer() {
        ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "mdrenderer-deadline");
            thread.setContextClassLoader(GitMarkdownFetcher.class.getClassLoader());
            thread.setDaemon(true);
            return thread;
        });
        timer.setKeepAliveTime(30, TimeUnit.SECONDS);
        timer.allowCoreThreadTimeOut(true);
        // nearly every request is done in time: its cut-off is dropped at once, not kept until it would have run
        timer.setRemoveOnCancelPolicy(true);
        return timer;
    }
    // images inlined into one markdown file, counted as they are put into the text: the same limit as for one file
    static final long IMAGES_BYTES_LIMIT = 10L * 1024 * 1024;
    private final String basicUrl;
    private final String basicAuth;
    private final String path;
    private final String revision;
    private static class Error {
        String message = "";
    }
    private static class ErrorResponse {
        @SuppressWarnings("MismatchedQueryAndUpdateOfCollection")
        List<GitMarkdownFetcher.Error> errors;
    }
    private static class TypeResponse {
        String type;
    }
    // Gson DTOs: the defaults stand for a member missing from the JSON, Gson overwrites them otherwise
    private static class Ref {
        String id = "";
        String displayId = "";
    }
    private static class RefPage {
        List<Ref> values = Collections.emptyList();
    }
    static class BrowseName {
        String name = "";
    }
    static class BrowseEntry {
        String type = "";
        BrowseName path = new BrowseName();
    }
    static class BrowseChildren {
        List<BrowseEntry> values = Collections.emptyList();
        boolean isLastPage;
        int nextPageStart;
    }
    static class BrowsePage {
        BrowseChildren children = new BrowseChildren();
    }
    /** The Ref Filter takes too long. */
    public static final class RefFilterException extends RuntimeException {
        private static final long serialVersionUID = 2870425937216540318L;

        private RefFilterException(String message) {
            super(message);
        }
    }

    /** Text that stops a regex running on it once the deadline has passed: the matcher reads it char by char. */
    private static final class TimeLimitedText implements CharSequence {
        private final CharSequence text;
        private final long deadlineNanos;
        private final long timeoutMs;

        private TimeLimitedText(CharSequence text, long deadlineNanos, long timeoutMs) {
            this.text = text;
            this.deadlineNanos = deadlineNanos;
            this.timeoutMs = timeoutMs;
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (System.nanoTime() - deadlineNanos > 0) {
                throw new RefFilterException("Ref Filter took longer than " + timeoutMs + " ms, make it simpler.");
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new TimeLimitedText(text.subSequence(start, end), deadlineNanos, timeoutMs);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    public static class GitMarkdownFetcherException extends Exception {
        private static final long serialVersionUID = -6023227236242014753L;
        private GitMarkdownFetcherException(String message) {
            super(message);
        }
    }

    /** A request that had to be done by a deadline was not. */
    public static final class TimeLimitException extends GitMarkdownFetcherException {
        private static final long serialVersionUID = 4417655128350209384L;
        private TimeLimitException(String doing) {
            super("Time limit reached while " + doing + ".");
        }

        private TimeLimitException(String doing, Throwable cause) {
            this(doing);
            initCause(cause);
        }
    }

    public GitMarkdownFetcher(SourceProperties sourceProperties, String projectKey, String repository, String path, String revision) throws NullPointerException, UnsupportedEncodingException {
        this.basicUrl = sourceProperties.getSourceUrl() + ((sourceProperties.getSourceUrl().endsWith("/")) ? "" : "/") +
                "rest/api/1.0/projects/" + URLEncoder.encode(projectKey, "UTF-8") +
                "/repos/" + URLEncoder.encode(repository, "UTF-8");

        this.basicAuth = UrlText.basicAuth(sourceProperties.getSourceUsername() + ":" + sourceProperties.getSourcePassword());
        this.path = path;
        this.revision = revision;
    }

    /**
     * Branches then tags, most recently modified first, whose full id (refs/heads/..., refs/tags/...) matches the filter.
     * @return ref id -> display name
     */
    public Map<String, String> listRefs(Pattern filter) throws Exception {
        String key = basicUrl + '\n' + basicAuth + '\n' + filter.flags() + '\n' + filter.pattern();
        long now = System.nanoTime();
        CachedRefs cached = REFS_CACHE.get(key);
        if (cached == null || now - cached.storedNanos > TimeUnit.MILLISECONDS.toNanos(REFS_CACHE_MS)) {
            if (REFS_CACHE.size() >= REFS_CACHE_MAX) {
                REFS_CACHE.clear();
            }
            try {
                cached = new CachedRefs(now, Collections.unmodifiableMap(listRefs(filter, REF_FILTER_TIMEOUT_MS)), null);
            } catch (RefFilterException e) {
                // kept too: a filter that hits the time limit would otherwise cost that time on every view
                cached = new CachedRefs(now, null, e);
            }
            REFS_CACHE.put(key, cached);
        }
        if (cached.failure != null) {
            throw cached.failure;
        }
        return cached.refs;
    }

    /** For tests: the cache outlives a test's server when the OS reuses its port. */
    public static void clearRefsCache() {
        REFS_CACHE.clear();
    }

    private static final class CachedRefs {
        final long storedNanos;
        final Map<String, String> refs;
        final RefFilterException failure;

        private CachedRefs(long storedNanos, Map<String, String> refs, RefFilterException failure) {
            this.storedNanos = storedNanos;
            this.refs = refs;
            this.failure = failure;
        }
    }

    /** @throws RefFilterException if matching the filter takes longer than timeoutMs in total */
    Map<String, String> listRefs(Pattern filter, long timeoutMs) throws Exception {
        List<Ref> all = new ArrayList<>();
        for (String kind : new String[]{"branches", "tags"}) {
            RefPage page = getJson(basicUrl + "/" + kind + "?orderBy=MODIFICATION&limit=" + REFS_LIMIT, RefPage.class);
            if (page != null && page.values != null) {
                all.addAll(page.values);
            }
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        Map<String, String> refs = new LinkedHashMap<>();
        for (Ref ref : all) {
            // an empty id is a ref without one (the DTO default)
            if (ref != null && ref.id != null && !ref.id.isEmpty() && matches(filter, ref.id, deadline, timeoutMs)) {
                refs.put(ref.id, ref.displayId == null || ref.displayId.isEmpty() ? ref.id : ref.displayId);
            }
        }
        return refs;
    }

    private static boolean matches(Pattern filter, String id, long deadline, long timeoutMs) {
        try {
            return filter.matcher(new TimeLimitedText(id, deadline, timeoutMs)).matches();
        } catch (StackOverflowError e) {
            // a pattern such as (a|b)* recurses once per character of a long ref name. That ref is left out, so that
            // one ref pushed by someone else cannot take the drop-down away from everybody
            LOG.warn("Ref Filter {} overflows the stack on a ref name of {} characters, the ref is not listed", filter.pattern(), id.length());
            return false;
        }
    }

    /**
     * True if the configured path is a directory.
     */
    public boolean isDirectory(long deadline) throws Exception {
        TypeResponse response = getJson(browseUrl() + "?at=" + URLEncoder.encode(revision, "UTF-8") + "&type=true", TypeResponse.class,
                deadline, "checking the path");
        return response != null && "DIRECTORY".equalsIgnoreCase(response.type);
    }

    /**
     * Markdown files directly in the configured directory (no subdirectories), README first, then by name.
     * @param deadline {@link System#nanoTime()} by which the listing must be done, see {@link TimeLimitException}
     * @return file names, not paths
     */
    public List<String> listMarkdownFiles(long deadline) throws Exception {
        List<BrowseEntry> entries = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < LIST_PAGES_LIMIT; i++) {
            BrowsePage page = getJson(browseUrl() + "?at=" + URLEncoder.encode(revision, "UTF-8")
                    + "&start=" + start + "&limit=" + LIST_PAGE_SIZE, BrowsePage.class, deadline, "listing the directory");
            if (page == null || page.children == null || page.children.values == null) {
                break;
            }
            entries.addAll(page.children.values);
            if (page.children.isLastPage || page.children.nextPageStart <= start) {
                break;
            }
            start = page.children.nextPageStart;
        }
        return markdownNames(entries);
    }

    /** Timeout for a request that must be done by the deadline: the usual one, or less when less time is left. */
    private static int timeLeftMs(long deadline, String doing) throws TimeLimitException {
        long leftMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (leftMs <= 0) {
            throw new TimeLimitException(doing);
        }
        return (int) Math.min(READ_TIMEOUT_MS, leftMs);
    }

    static List<String> markdownNames(List<BrowseEntry> entries) {
        List<String> names = new ArrayList<>();
        for (BrowseEntry entry : entries) {
            if (entry != null && "FILE".equals(entry.type) && entry.path != null && entry.path.name != null) {
                String lower = entry.path.name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
                    names.add(entry.path.name);
                }
            }
        }
        names.sort(Comparator.comparing((String name) -> !name.toLowerCase(Locale.ROOT).startsWith("readme."))
                .thenComparing(String.CASE_INSENSITIVE_ORDER));
        return names;
    }

    private String browseUrl() throws Exception {
        return basicUrl + "/browse" + new URI(null, null, path.startsWith("/") ? path : "/" + path, null).toASCIIString();
    }

    /** @param timeoutMs read timeout, the connect timeout is capped by it too */
    private HttpsURLConnection open(String url, int timeoutMs) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        connection.setRequestProperty("Authorization", basicAuth);
        connection.setConnectTimeout(Math.min(CONNECT_TIMEOUT_MS, timeoutMs));
        connection.setReadTimeout(timeoutMs);
        return connection;
    }

    /**
     * Connection with a 2xx answer. Any other answer becomes an exception carrying what the server said,
     * whatever the error body looks like (Bitbucket JSON, a proxy's html page, nothing).
     */
    private HttpsURLConnection request(String url, int timeoutMs) throws Exception {
        return checked(open(url, timeoutMs));
    }

    private static HttpsURLConnection checked(HttpsURLConnection connection) throws Exception {
        int responseCode = connection.getResponseCode();
        if (responseCode / 100 == 2) {
            return connection;
        }
        StringBuilder text = new StringBuilder("HTTP " + responseCode);
        InputStream errorStream = connection.getErrorStream();
        if (errorStream != null) {
            try (BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(errorStream, StandardCharsets.UTF_8))) {
                ErrorResponse errorResponse = GSON.fromJson(bufferedReader, ErrorResponse.class);
                if (errorResponse != null && errorResponse.errors != null) {
                    for (GitMarkdownFetcher.Error error : errorResponse.errors) {
                        text.append(": ").append(error.message);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // non-JSON error body, the status code is enough
            }
        }
        throw new GitMarkdownFetcherException(text.toString());
    }

    private <T> T getJson(String url, Class<T> type) throws Exception {
        return readJson(request(url, READ_TIMEOUT_MS), type);
    }

    /**
     * Gives up with a {@link TimeLimitException} when the answer is not in by the deadline. The timeouts only bound each
     * wait for data, so a server sending a byte at a time would outlast them: the connection is closed at the deadline.
     */
    private <T> T getJson(String url, Class<T> type, long deadline, String doing) throws Exception {
        int timeoutMs = timeLeftMs(deadline, doing);
        HttpsURLConnection connection = open(url, timeoutMs);
        CutOffSockets sockets = new CutOffSockets(connection.getSSLSocketFactory());
        connection.setSSLSocketFactory(sockets);
        // the connection is not kept for reuse: it would only wait in the cache, kept-alive connections are keyed by the factory
        connection.setRequestProperty("Connection", "close");
        AtomicBoolean cutOffDone = new AtomicBoolean();
        // at the deadline itself: timeoutMs is capped at the usual timeout, the deadline may be further away
        ScheduledFuture<?> cutOff = DEADLINE_TIMER.schedule(() -> {
            cutOffDone.set(true);
            sockets.cutOff();
        }, deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        try {
            return readJson(checked(connection), type);
        } catch (Exception e) {
            // the read timeout may fire just before the cut-off: past the deadline it is the time limit all the same
            if (cutOffDone.get() || deadline - System.nanoTime() <= 0) {
                // the page says only "time limit": what the request really ended with (a 401 just too late, say) goes to the log
                LOG.info("Time limit reached while {} at {}, the request ended with: {}", doing, url, String.valueOf(e));
                throw new TimeLimitException(doing, e);
            }
            throw e;
        } finally {
            cutOff.cancel(false);
        }
    }

    /**
     * TLS over a plain socket this factory keeps, so that a request can be cut off by closing that socket: a read waiting
     * on it fails at once. Closing the connection or the TLS socket instead may wait for that read (seen on JDK 17).
     * HttpsURLConnection takes the plain-socket route because the factory has no unconnected sockets (createSocket()).
     */
    static final class CutOffSockets extends SSLSocketFactory {
        private final SSLSocketFactory tls;
        private volatile Socket plain;
        private volatile boolean cutOff;

        CutOffSockets(SSLSocketFactory tls) {
            this.tls = tls;
        }

        void cutOff() {
            cutOff = true;
            closeQuietly(plain);
        }

        private static void closeQuietly(Socket socket) {
            try {
                if (socket != null) {
                    socket.close();
                }
            } catch (IOException ignored) {
                // closed anyway
            }
        }

        @Override
        public Socket createSocket(Socket socket, String host, int port, boolean autoClose) throws IOException {
            plain = socket;
            if (cutOff) {
                // the deadline passed while connecting
                closeQuietly(socket);
                throw new SocketException("Cut off at the deadline");
            }
            return tls.createSocket(socket, host, port, autoClose);
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return tls.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return tls.getSupportedCipherSuites();
        }

        // HttpsURLConnection falls back to these when layering fails: that connection could not be cut off, so there is none
        @Override
        public Socket createSocket(String host, int port) throws IOException {
            throw new SocketException("Not layered over a plain socket");
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            throw new SocketException("Not layered over a plain socket");
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            throw new SocketException("Not layered over a plain socket");
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            throw new SocketException("Not layered over a plain socket");
        }
    }

    private static <T> T readJson(HttpsURLConnection connection, Class<T> type) throws IOException {
        try (BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
            return GSON.fromJson(bufferedReader, type);
        }
    }

    private byte[] download(String urlPath) throws Exception {
        HttpsURLConnection connection = request(basicUrl + "/raw" + urlPath, READ_TIMEOUT_MS);
        try (InputStream inputStream = connection.getInputStream()) {
            return UrlText.readCapped(inputStream, connection.getContentLengthLong());
        }
    }

    public byte[] get(String path, String revision) throws Exception {
        if(!path.startsWith("/")) {
            path = "/" + path;
        }

        return download(new URI(null, null, path, null).toASCIIString()
                + "?at="
                + URLEncoder.encode(revision, "UTF-8"));
    }

    @Override
    public String fetch() {
        String markdown;
        try {
            String fileText = new String(get(path, revision), StandardCharsets.UTF_8);
            String imageBasicPath = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
            markdown = inlineImages(fileText, imageBasicPath, imagePath -> get(imagePath, revision));
        } catch (GitMarkdownFetcherException | UrlText.TooLargeException bfde) {
            markdown = HtmlUtil.htmlEncode(bfde.getMessage());
        } catch (MalformedURLException mue) {
            markdown = "**Invalid URL.**\n" + HtmlUtil.htmlEncode(String.valueOf(mue.getMessage()));
        } catch (ClassCastException cce) {
            markdown = "**Unsupported protocol. Use HTTPS.**";
        } catch (Exception e) {
            // the page shows what went wrong, the details go to the log
            LOG.warn("Cannot fetch {} at {}", path, revision, e);
            markdown = "**Exception**\n" + HtmlUtil.htmlEncode(e.toString());
        }

        return markdown;
    }

    interface ImageSource {
        byte[] get(String path) throws Exception;
    }

    /**
     * Replaces the relative path of every image with its base64 data. An image that cannot be loaded keeps its path.
     * The images are those the renderer will see: an image in a code block is text and stays as it is.
     * Each image is loaded once however often it is used, and once {@link #IMAGES_BYTES_LIMIT} bytes of images are in
     * the text the remaining ones keep their path, so the size of the result does not depend on the markdown.
     * @param imageBasicPath directory of the markdown file, relative image paths start there
     */
    static String inlineImages(String fileText, String imageBasicPath, ImageSource images) {
        if (!fileText.contains("![")) {
            // no image: the parse below costs about as much as rendering the file
            return fileText;
        }
        List<BasedSequence> urls = new ArrayList<>();
        // a definition is rewritten once, but the renderer puts its data into every image that uses it: each use counts against the limit
        Map<BasedSequence, Integer> uses = new IdentityHashMap<>();
        try {
            Document document = (Document) MarkdownRenderer.parse(fileText);
            // a reference image (![a][ref]) takes its path from the definition ([ref]: path), which is rewritten once however often it is used.
            // shortcut: a definition that a link uses too is left alone (the link would point to the data), rewrite each image use if that matters
            Map<Reference, Integer> imageReferences = new IdentityHashMap<>();
            Set<Reference> linkReferences = Collections.newSetFromMap(new IdentityHashMap<>());
            // iterative walk: deeply nested markdown does not recurse here
            for (Node node : document.getDescendants()) {
                if (node.getAncestorOfType(Image.class, ImageRef.class) != null) {
                    // an image in the alt text of another one: alt text is shown as text
                    continue;
                }
                if (node instanceof Image) {
                    urls.add(((Image) node).getUrl());
                } else if (node instanceof ImageRef) {
                    imageReferences.merge(((ImageRef) node).getReferenceNode(document), 1, Integer::sum);
                } else if (node instanceof LinkRef) {
                    linkReferences.add(((LinkRef) node).getReferenceNode(document));
                }
            }
            imageReferences.forEach((reference, count) -> {
                if (reference != null && !linkReferences.contains(reference)) {
                    urls.add(reference.getUrl());
                    uses.put(reference.getUrl(), count);
                }
            });
        } catch (StackOverflowError e) {
            // the renderer fails on this markdown as well and says why
            return fileText;
        }
        // the definitions may come before or after the images: the text is rewritten front to back
        urls.sort(Comparator.comparingInt(BasedSequence::getStartOffset));
        StringBuilder markdownBuilder = new StringBuilder();
        Map<String, byte[]> loaded = new HashMap<>(); // image path -> content, null if it cannot be loaded
        long inlinedBytes = 0;
        // image path -> size of an image dropped because its repeats did not fit: not kept in memory, loaded again only for a use that fits
        Map<String, Integer> tooOftenShown = new HashMap<>();
        // images inlined at least once: already within the budget, so kept for the next use whether or not that one fits
        Set<String> inlined = new HashSet<>();

        int cursor = 0;
        for (BasedSequence url : urls) {
            markdownBuilder.append(fileText, cursor, url.getStartOffset());
            String rawPath = url.toString();
            // the path the renderer would link to: backslash escapes and %XX undone, ?query and #fragment are not part of the file.
            // A backslash left after unescaping is a Windows separator; an encoded one (%5C) is part of the name
            String unescaped = Escaping.unescapeString(rawPath);
            String relativePath = percentDecode(unescaped.split("[?#]", 2)[0].replace('\\', '/'));
            String mimeType = NOT_RELATIVE.matcher(unescaped).find() ? null : IMAGE_TYPES.get(extension(relativePath));
            String replacement = rawPath;
            if (mimeType != null) {
                int times = uses.getOrDefault(url, 1);
                String imagePath = imageBasicPath + (relativePath.startsWith("/") ? relativePath : "/" + relativePath);
                Integer droppedSize = tooOftenShown.get(imagePath);
                boolean mayFit = droppedSize == null || inlinedBytes + (long) droppedSize * times <= IMAGES_BYTES_LIMIT;
                if (!loaded.containsKey(imagePath) && mayFit) {
                    byte[] image = null;
                    // a cancelled directory view interrupts its worker: no more requests then
                    if (inlinedBytes < IMAGES_BYTES_LIMIT && !Thread.currentThread().isInterrupted()) {
                        try {
                            image = images.get(imagePath);
                            if (image != null && inlinedBytes + image.length > IMAGES_BYTES_LIMIT) {
                                // does not fit even once: nothing more is loaded, and the image is not kept in memory
                                inlinedBytes = IMAGES_BYTES_LIMIT;
                                image = null;
                            }
                        } catch (Exception e) {
                            // keeps the path: the rest of the page is still worth showing
                            LOG.debug("Image {} not inlined", relativePath, e);
                        }
                    }
                    loaded.put(imagePath, image);
                }
                byte[] image = loaded.get(imagePath);
                if (image != null && inlinedBytes + (long) image.length * times > IMAGES_BYTES_LIMIT) {
                    if (!inlined.contains(imagePath)) {
                        // fits once but not as often as it is shown here: another use of the file may still fit
                        tooOftenShown.put(imagePath, image.length);
                        loaded.remove(imagePath);
                    }
                } else if (image != null) {
                    inlined.add(imagePath);
                    inlinedBytes += (long) image.length * times;
                    // the fragment stays: it can pick a view of an SVG
                    int hash = unescaped.indexOf('#');
                    replacement = "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(image)
                            + (hash < 0 ? "" : markdownFragment(unescaped.substring(hash)));
                }
            }
            markdownBuilder.append(replacement);
            cursor = url.getEndOffset();
        }
        return markdownBuilder.append(fileText.substring(cursor)).toString();
    }

    /**
     * The fragment written back into a markdown destination so that the renderer reads it unchanged: ASCII punctuation
     * that could end or change the destination is backslash-escaped, a space or control character is percent-encoded as the renderer does.
     */
    private static String markdownFragment(String fragment) {
        StringBuilder written = new StringBuilder("#");
        for (char c : fragment.substring(1).toCharArray()) {
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                written.append(URLEncoder.encode(String.valueOf(c), StandardCharsets.UTF_8).replace("+", "%20"));
                continue;
            }
            written.append(FRAGMENT_SAFE.indexOf(c) < 0 && c < 128 && !Character.isLetterOrDigit(c) ? "\\" : "").append(c);
        }
        return written.toString();
    }

    /** Each run of %XX as UTF-8 bytes; a "%" that starts no such sequence is part of the name. */
    private static String percentDecode(String path) {
        return PERCENT_RUN.matcher(path).replaceAll(run -> Matcher.quoteReplacement(URLDecoder.decode(run.group(), StandardCharsets.UTF_8)));
    }

    private static String extension(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
