package org.octopusden.octopus.cdt.mdrenderer;

import org.octopusden.octopus.cdt.mdrenderer.git.RefSwitcher;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;

import java.net.URI;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Card shown in the page editor instead of the macro's generic placeholder: tells where the markdown is taken from,
 * so the macro settings do not have to be opened.
 */
public final class SourcePlaceholder {
    private static final int WIDTH = 560;
    private static final int HEADER_HEIGHT = 48;
    private static final int ROW_HEIGHT = 22;
    private static final int MAX_CHARS = 72;
    private static final List<String> PARAMETERS = Arrays.asList("sourceName", "projectKey", "mainRepository",
            "pathToMarkdownFile", "branch", "svnCountry", "svnBranchPath", "plainUrl", "refSwitcher", "refFilter");

    private SourcePlaceholder() {
    }

    /** @param source null when no source with the selected name exists (anymore) */
    public static String render(String sourceName, SourceProperties source, Map<String, String> parameters) {
        List<String[]> rows = new ArrayList<>();
        String badge = null;
        String error = null;

        if (isBlank(sourceName)) {
            error = "Source is not selected";
        } else if (source == null) {
            error = "Source is no longer available, pick another one";
        } else {
            badge = source.getSourceType().getDisplayName();
            addRow(rows, "Server", withoutCredentials(source.getSourceUrl()));
            switch (source.getSourceType()) {
                case GIT:
                    addRow(rows, "Repository", join(" / ", parameters.get("projectKey"), parameters.get("mainRepository")));
                    addRow(rows, "File", parameters.get("pathToMarkdownFile"));
                    addRow(rows, "Branch", orDefault(parameters.get("branch"), "master"));
                    boolean refSwitcher = Boolean.parseBoolean(parameters.get("refSwitcher"));
                    addRow(rows, "Ref switcher", refSwitcher ? "on" : "off");
                    if (refSwitcher) {
                        addRow(rows, "Ref filter", orDefault(parameters.get("refFilter"), RefSwitcher.DEFAULT_FILTER));
                    }
                    break;
                case SUBVERSION:
                    addRow(rows, "Client", join(" / ", parameters.get("svnCountry"), parameters.get("projectKey")));
                    addRow(rows, "Branch path", orDefault(parameters.get("svnBranchPath"), "branches/int"));
                    addRow(rows, "File", parameters.get("pathToMarkdownFile"));
                    break;
                case PLAIN_URL:
                    // credentials and query are cut out: the placeholder is readable by everyone who can edit the page
                    rows.clear();
                    addRow(rows, "URL", withoutCredentials(parameters.get("plainUrl")));
                    break;
                default:
                    break;
            }
        }
        return svg(sourceName, badge, error, rows);
    }

    /**
     * Address of the REST resource drawing the card for these macro parameters. The URL ends up in page HTML and
     * browser history, so credentials are cut out of the plain URL here, not only when drawing.
     */
    static String url(Map<String, String> parameters) {
        StringBuilder url = new StringBuilder("/rest/mdrenderer_rest/1.0/mdrenderer/placeholder");
        char separator = '?';
        for (String name : PARAMETERS) {
            String value = "plainUrl".equals(name) ? withoutCredentials(parameters.get(name)) : parameters.get(name);
            if (!isBlank(value)) {
                try {
                    url.append(separator).append(name).append('=').append(URLEncoder.encode(value.trim(), "UTF-8"));
                } catch (UnsupportedEncodingException e) {
                    throw new IllegalStateException(e);
                }
                separator = '&';
            }
        }
        return url.toString();
    }

    private static String svg(String sourceName, String badge, String error, List<String[]> rows) {
        int height = HEADER_HEIGHT + rows.size() * ROW_HEIGHT + (error != null ? 0 : 8);
        StringBuilder sb = new StringBuilder();
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(WIDTH).append("\" height=\"").append(height)
                .append("\" font-family=\"-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Arial,sans-serif\">")
                .append("<rect x=\"0.5\" y=\"0.5\" width=\"").append(WIDTH - 1).append("\" height=\"").append(height - 1)
                .append("\" rx=\"4\" fill=\"#f4f5f7\" stroke=\"#dfe1e6\"/>");

        int x = 20;
        if (badge != null) {
            int badgeWidth = 16 + badge.length() * 8;
            sb.append("<rect x=\"20\" y=\"14\" width=\"").append(badgeWidth).append("\" height=\"20\" rx=\"3\" fill=\"#deebff\"/>")
                    .append("<text x=\"").append(20 + badgeWidth / 2).append("\" y=\"28\" font-size=\"11\" font-weight=\"700\" fill=\"#0747a6\" text-anchor=\"middle\">")
                    .append(escape(badge.toUpperCase())).append("</text>");
            x += badgeWidth + 10;
        }
        sb.append("<text x=\"").append(x).append("\" y=\"29\" font-size=\"15\" font-weight=\"600\" fill=\"#172b4d\">")
                .append(escape(truncate(isBlank(sourceName) ? "Markdown Renderer" : sourceName))).append("</text>");
        if (error != null) {
            sb.append("<text x=\"").append(WIDTH - 16).append("\" y=\"29\" font-size=\"12\" fill=\"#de350b\" text-anchor=\"end\">")
                    .append(escape(error)).append("</text>");
        }

        int y = HEADER_HEIGHT + 8;
        for (String[] row : rows) {
            sb.append("<text x=\"20\" y=\"").append(y).append("\" font-size=\"12\" fill=\"#6b778c\">").append(escape(row[0])).append("</text>")
                    .append("<text x=\"110\" y=\"").append(y).append("\" font-size=\"13\" fill=\"#172b4d\">").append(escape(truncate(row[1]))).append("</text>");
            y += ROW_HEIGHT;
        }
        return sb.append("</svg>").toString();
    }

    private static void addRow(List<String[]> rows, String label, String value) {
        if (!isBlank(value)) {
            rows.add(new String[]{label, value.trim()});
        }
    }

    // hidden macro parameters are saved as " ", so blank parts are skipped
    private static String join(String separator, String... parts) {
        List<String> filled = new ArrayList<>();
        for (String part : parts) {
            if (!isBlank(part)) {
                filled.add(part.trim());
            }
        }
        return String.join(separator, filled);
    }

    private static String orDefault(String value, String defaultValue) {
        return isBlank(value) ? defaultValue : value.trim();
    }

    static String withoutCredentials(String url) {
        if (isBlank(url)) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            if (uri.getHost() == null) {
                return null;
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                    + (uri.getRawPath() == null ? "" : uri.getRawPath());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String truncate(String value) {
        return value.length() > MAX_CHARS ? value.substring(0, MAX_CHARS - 1) + "…" : value;
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
