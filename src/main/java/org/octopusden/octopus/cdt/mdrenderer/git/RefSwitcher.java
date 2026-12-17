package org.octopusden.octopus.cdt.mdrenderer.git;

import com.atlassian.confluence.util.HtmlUtil;

import java.util.Map;

/**
 * Renders the branch/tag drop-down shown above the markdown. Picking a ref reloads the page with ?mdref=&lt;ref id&gt;.
 */
public final class RefSwitcher {
    public static final String REQUEST_PARM = "mdref";
    // same as the refFilter default in atlassian-plugin.xml: the macro browser does not store a value equal to the default
    public static final String DEFAULT_FILTER = "refs/(heads|tags)/.*";
    private static final String BRANCH_PREFIX = "refs/heads/";
    private static final String TAG_PREFIX = "refs/tags/";
    // window.URL: inside an inline handler a bare URL resolves to document.URL, a string
    private static final String ON_CHANGE_JS = "var u=new window.URL(location.href);" +
            "if(this.value){u.searchParams.set('" + REQUEST_PARM + "',this.value)}else{u.searchParams.delete('" + REQUEST_PARM + "')}" +
            "location.href=u.href";

    private RefSwitcher() {
    }

    /**
     * @param refs     ref id -> display name, as returned by {@link GitMarkdownFetcher#listRefs}
     * @param revision ref currently rendered: a ref id, a short branch/tag name or a commit hash
     * @param warning  optional message shown under the drop-down
     */
    public static String render(Map<String, String> refs, String revision, String warning) {
        String selectedId = refs.containsKey(revision) ? revision
                : refs.containsKey(BRANCH_PREFIX + revision) ? BRANCH_PREFIX + revision
                : refs.containsKey(TAG_PREFIX + revision) ? TAG_PREFIX + revision
                : null;

        StringBuilder html = new StringBuilder("<form class=\"aui mdrenderer-ref-switcher\" onsubmit=\"return false\" style=\"")
                .append("display:flex;align-items:center;gap:8px;margin:0 0 12px;padding:6px 10px;border-radius:3px;")
                .append("background:var(--ds-background-neutral,#f4f5f7);border:1px solid var(--ds-border,#dfe1e6)\">")
                .append("<label style=\"margin:0\">Branch / tag</label>")
                .append("<select class=\"select\" style=\"max-width:400px\" onchange=\"").append(ON_CHANGE_JS).append("\">");
        if (selectedId == null) {
            // the default ref is filtered out or is a commit hash: keep it visible, picking it drops ?mdref
            html.append("<option value=\"\" selected>").append(HtmlUtil.htmlEncode(revision)).append("</option>");
        }
        appendGroup(html, "Branches", BRANCH_PREFIX, refs, selectedId);
        appendGroup(html, "Tags", TAG_PREFIX, refs, selectedId);
        html.append("</select></form>");

        if (warning != null) {
            html.append("<div class=\"aui-message aui-message-warning\"><p>").append(HtmlUtil.htmlEncode(warning)).append("</p></div>");
        }
        return html.toString();
    }

    private static void appendGroup(StringBuilder html, String label, String prefix, Map<String, String> refs, String selectedId) {
        StringBuilder options = new StringBuilder();
        refs.forEach((id, displayId) -> {
            if (id.startsWith(prefix)) {
                options.append("<option value=\"").append(HtmlUtil.htmlEncode(id)).append('"')
                        .append(id.equals(selectedId) ? " selected" : "")
                        .append('>').append(HtmlUtil.htmlEncode(displayId)).append("</option>");
            }
        });
        if (options.length() > 0) {
            html.append("<optgroup label=\"").append(label).append("\">").append(options).append("</optgroup>");
        }
    }
}
