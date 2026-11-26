package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import com.atlassian.confluence.util.HtmlUtil;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.ext.toc.TocExtension;
import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.data.MutableDataSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class MarkdownRenderer {
    private static final String TABLE_FIX_JS = "<script> AJS.$('.bitbucket-md-render-macro-table thead th').each(function(i, block) {\n" +
            "    block.classList.add(\"confluenceTh\");\n" +
            "});\n" +
            "\n" +
            "AJS.$('.bitbucket-md-render-macro-table tbody td').each(function(i, block) {\n" +
            "    block.classList.add(\"confluenceTd\");\n" +
            "});</script>";
    private static final int FETCH_THREADS = 4;
    // shortcut: counted on the fetched markdown (inlined images included), not on the final html
    static final int MULTI_FILE_CHARS_LIMIT = 3_000_000;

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
     * Stops once the fetched markdown exceeds {@link #MULTI_FILE_CHARS_LIMIT}; the first file is always shown.
     * @param fetchers    file path -> fetcher, in display order
     * @param fileHeaders false drops the path header and the line under it, the files then follow each other with a gap
     */
    public String fetchAndRender(Map<String, IMarkdownFetcher> fetchers, boolean fileHeaders) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Math.min(FETCH_THREADS, fetchers.size())));
        try {
            List<String> paths = new ArrayList<>(fetchers.keySet());
            List<IMarkdownFetcher> sources = new ArrayList<>(fetchers.values());
            // only a few files are fetched ahead of the one being rendered: stopping at the size limit then
            // stops the downloads too, and the results waiting in memory stay few
            Deque<Future<String>> pending = new ArrayDeque<>();
            int submitted = 0;

            StringBuilder html = new StringBuilder();
            long total = 0;
            int shown = 0;
            for (int i = 0; i < paths.size(); i++) {
                while (submitted < paths.size() && submitted < i + FETCH_THREADS) {
                    pending.add(pool.submit(sources.get(submitted++)::fetch));
                }
                String markdown;
                try {
                    markdown = pending.poll().get();
                } catch (ExecutionException e) {
                    markdown = "Exception[" + HtmlUtil.htmlEncode(String.valueOf(e.getCause())) + "] during fetching.";
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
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
                html.append("<div class=\"aui-message aui-message-warning\"><p>Size limit reached: showing ").append(shown)
                        .append(" of ").append(paths.size()).append(" files.</p></div>");
            }
            return html.append(TABLE_FIX_JS).toString();
        } finally {
            pool.shutdownNow();
        }
    }

    private String toHtml(String markdown) {
        try {
            MutableDataSet options = new MutableDataSet()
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
            Parser parser = Parser.builder(options).build();
            HtmlRenderer.Builder builder = HtmlRenderer.builder(options);
            HtmlRenderer renderer = builder.build();
            return renderer.render(parser.parse(markdown));
        } catch (Exception e) {
            return "Exception[" + HtmlUtil.htmlEncode(String.valueOf(e.getMessage())) + "] during markdown rendering.";
        }
    }
}
