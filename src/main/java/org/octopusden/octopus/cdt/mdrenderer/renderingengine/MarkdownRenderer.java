package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import com.atlassian.confluence.util.HtmlUtil;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.ext.toc.TocExtension;
import com.vladsch.flexmark.html.AttributeProvider;
import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.html.IndependentAttributeProviderFactory;
import com.vladsch.flexmark.html.renderer.AttributablePart;
import com.vladsch.flexmark.html.renderer.LinkResolverContext;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.html.MutableAttributes;

import org.slf4j.MDC;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

public class MarkdownRenderer {
    private static final String TABLE_FIX_JS = "<script> AJS.$('.bitbucket-md-render-macro-table thead th').each(function(i, block) {\n" +
            "    block.classList.add(\"confluenceTh\");\n" +
            "});\n" +
            "\n" +
            "AJS.$('.bitbucket-md-render-macro-table tbody td').each(function(i, block) {\n" +
            "    block.classList.add(\"confluenceTd\");\n" +
            "});</script>";
    // files fetched ahead of the one being rendered, per directory view
    private static final int FETCH_AHEAD = 4;
    // one pool for all directory views: a busy server queues the fetches instead of growing a thread pool per view.
    // Daemon threads that exit when idle, so nothing is left behind when the plugin is reloaded.
    // 16: sized for ~500 users and ~100 directory pages, see "Load limits" in the README.
    private static final ExecutorService FETCH_POOL = newFetchPool(Math.max(1, Integer.getInteger("mdrenderer.fetchThreads", 16)));
    // one directory view in total, listing the directory included. Admins can change it with -Dmdrenderer.directoryTimeoutMs=...
    public static final long DIRECTORY_TIMEOUT_MS = Long.getLong("mdrenderer.directoryTimeoutMs", 30_000L);
    // shortcut: counted on the fetched markdown (inlined images included), not on the final html
    static final int MULTI_FILE_CHARS_LIMIT = 3_000_000;

    private static final AtomicInteger THREAD_NUMBER = new AtomicInteger();

    private static ExecutorService newFetchPool(int threads) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
            // a thread copies the context of the request that created it, but then serves other views: drop the logging
            // context (MDC) of that request and use the plugin's own class loader
            Thread thread = new Thread(() -> {
                MDC.clear();
                task.run();
            }, "mdrenderer-fetch-" + THREAD_NUMBER.incrementAndGet());
            thread.setContextClassLoader(MarkdownRenderer.class.getClassLoader());
            thread.setDaemon(true);
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static final String[] LINK_ATTRIBUTES = {"href", "src"};
    // the longest scheme looked for ("javascript:", "data:image/"): the rest of a value, an inlined image can be megabytes, is not read
    private static final int SCHEME_CHARS = 11;

    /**
     * Links that run script or show a page of the link's author when followed. Flexmark itself only drops a lowercase
     * "javascript:" written out in full, so JaVaScRiPt: and &amp;#58; get through: this runs on the final attribute value
     * whatever the markdown said, also with the raw HTML shown as text. A link then goes nowhere (#), an image is left out
     * (a src of # would load the page itself once more). Raw HTML that is not escaped is not looked at.
     */
    private static final class SafeLinks implements AttributeProvider {
        @Override
        public void setAttributes(Node node, AttributablePart part, MutableAttributes attributes) {
            for (String name : LINK_ATTRIBUTES) {
                if (attributes.contains(name) && !isSafe(name, attributes.getValue(name))) {
                    if ("src".equals(name)) {
                        attributes.remove(name);
                    } else {
                        attributes.replaceValue(name, "#");
                    }
                }
            }
        }

        // browsers ignore whitespace and control characters inside the scheme
        private static boolean isSafe(String attribute, String value) {
            StringBuilder start = new StringBuilder(SCHEME_CHARS);
            for (int i = 0; i < value.length() && start.length() < SCHEME_CHARS; i++) {
                if (value.charAt(i) > ' ') {
                    start.append(Character.toLowerCase(value.charAt(i)));
                }
            }
            String url = start.toString();
            if (url.startsWith("javascript:") || url.startsWith("vbscript:")) {
                return false;
            }
            // the images of a markdown file are inlined as data:image/..., any other data: page is the author's own
            return !url.startsWith("data:") || ("src".equals(attribute) && url.startsWith("data:image/"));
        }
    }

    // Every flexmark class the macro needs is loaded here, on a shallow stack. Deeply nested markdown that overflows the stack
    // while a class is being initialised leaves that class unusable until the plugin is reloaded (NoClassDefFoundError for
    // every later page that needs it), and a hostile file could be the first one rendered after a restart.
    private static final String WARM_UP = "# Title\n\n[TOC]\n\n*a* **b** `c` &amp; &copy; [l](https://example.com) ![i](data:image/png;base64,AAAA)\n\n"
            + "| a | b |\n|---|---|\n| 1 | 2 |\n\n- item\n\n> quote\n\n```java\ncode\n```\n\n<b>x</b>\n";

    static {
        try {
            new MarkdownRenderer(true).toHtml(WARM_UP);
            new MarkdownRenderer(false).toHtml(WARM_UP);
        } catch (LinkageError | VirtualMachineError ignored) {
            // best effort: an error that escaped here would make this class unusable for good, every macro would fail
            // until the plugin is reloaded, while the render that needs the failed class fails on its own anyway
        }
    }

    private final boolean escapeHtml;

    /** Raw HTML in the markdown is shown as text: the safe default, see {@link #MarkdownRenderer(boolean)}. */
    public MarkdownRenderer() {
        this(true);
    }

    /**
     * @param escapeHtml true shows raw HTML in the markdown as text. false renders it as is, so anyone who can change
     *                   the markdown (e.g. push to a branch) can run script in the page viewer's session.
     */
    public MarkdownRenderer(boolean escapeHtml) {
        this.escapeHtml = escapeHtml;
    }

    public String fetchAndRender(IMarkdownFetcher iMarkdownFetcher) {
        return toHtml(iMarkdownFetcher.fetch()) + TABLE_FIX_JS;
    }

    /**
     * Renders every file on its own, as if each had its own macro, one after another under a header with its path.
     * Stops once the fetched markdown exceeds {@link #MULTI_FILE_CHARS_LIMIT} (the first file is always shown) or
     * the deadline has passed. No file is fetched once it has passed; a file already fetched when its turn comes is still shown.
     * @param fetchers    file path -> fetcher, in display order
     * @param fileHeaders false drops the path header and the line under it, the files then follow each other with a gap
     * @param deadline    {@link System#nanoTime()} by which the view must be done, see {@link #DIRECTORY_TIMEOUT_MS}
     */
    public String fetchAndRender(Map<String, IMarkdownFetcher> fetchers, boolean fileHeaders, long deadline) {
        // only a few files are fetched ahead of the one being rendered: stopping at the size limit then
        // stops the downloads too, and the results waiting in memory stay few
        Deque<Future<String>> pending = new ArrayDeque<>();
        try {
            List<String> paths = new ArrayList<>(fetchers.keySet());
            List<IMarkdownFetcher> sources = new ArrayList<>(fetchers.values());
            int submitted = 0;

            StringBuilder html = new StringBuilder();
            long total = 0;
            int shown = 0;
            boolean interrupted = false;
            boolean timedOut = false;
            for (int i = 0; i < paths.size(); i++) {
                while (submitted < paths.size() && submitted < i + FETCH_AHEAD && System.nanoTime() - deadline < 0) {
                    pending.add(FETCH_POOL.submit(sources.get(submitted++)::fetch));
                }
                if (pending.isEmpty()) {
                    timedOut = true;
                    break;
                }
                String markdown;
                try {
                    markdown = pending.peek().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (ExecutionException e) {
                    markdown = "Exception[" + HtmlUtil.htmlEncode(String.valueOf(e.getCause())) + "] during fetching.";
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    interrupted = true;
                    break;
                } catch (TimeoutException e) {
                    timedOut = true;
                    break;
                }
                pending.poll();
                total += markdown.length();
                if (shown > 0 && total > MULTI_FILE_CHARS_LIMIT) {
                    break;
                }
                html.append("<div class=\"mdrenderer-file\" style=\"margin:0 0 24px\">");
                if (fileHeaders) {
                    html.append("<div style=\"font-weight:600;padding:4px 0;margin-bottom:12px;border-bottom:1px solid var(--ds-border,#dfe1e6)\">")
                            .append(HtmlUtil.htmlEncode(paths.get(i))).append("</div>");
                }
                html.append(toHtml(markdown)).append("</div>");
                shown++;
            }
            if (shown < paths.size()) {
                html.append("<div class=\"aui-message aui-message-warning\"><p>")
                        .append(interrupted ? "Interrupted" : timedOut ? "Time limit reached" : "Size limit reached").append(": showing ").append(shown)
                        .append(" of ").append(paths.size()).append(" files.</p></div>");
            }
            return html.append(TABLE_FIX_JS).toString();
        } finally {
            // the pool is shared: only this view's own fetches are stopped
            pending.forEach(fetch -> fetch.cancel(true));
        }
    }

    private static MutableDataSet options(boolean escapeHtml) {
        return new MutableDataSet()
                .set(HtmlRenderer.INDENT_SIZE, 2)
                .set(HtmlRenderer.PERCENT_ENCODE_URLS, true)
                .set(HtmlRenderer.ESCAPE_HTML, escapeHtml)
                .set(TablesExtension.COLUMN_SPANS, false)
                .set(TablesExtension.APPEND_MISSING_COLUMNS, true)
                .set(TablesExtension.DISCARD_EXTRA_COLUMNS, true)
                .set(TablesExtension.HEADER_SEPARATOR_COLUMN_MATCH, true)
                .set(TablesExtension.CLASS_NAME, "confluenceTable bitbucket-md-render-macro-table")
                .set(Parser.EXTENSIONS, Arrays.asList(
                        TablesExtension.create(),
                        TocExtension.create(),
                        CodeBlockExtension.create()));
    }

    /** The document as the renderer parses it, with offsets into the given text. */
    public static Node parse(String markdown) {
        return Parser.builder(options(true)).build().parse(markdown);
    }

    private String toHtml(String markdown) {
        try {
            MutableDataSet options = options(escapeHtml);
            Parser parser = Parser.builder(options).build();
            HtmlRenderer.Builder builder = HtmlRenderer.builder(options).attributeProviderFactory(new IndependentAttributeProviderFactory() {
                @Override
                public AttributeProvider apply(LinkResolverContext context) {
                    return new SafeLinks();
                }
            });
            HtmlRenderer renderer = builder.build();
            return renderer.render(parser.parse(markdown));
        } catch (StackOverflowError e) {
            // deeply nested markdown (">>>>..." thousands of times) recurses once per level
            return "The markdown is nested too deeply to be rendered.";
        } catch (Exception e) {
            return "Exception[" + HtmlUtil.htmlEncode(String.valueOf(e.getMessage())) + "] during markdown rendering.";
        }
    }
}
