package org.octopusden.octopus.cdt.mdrenderer.adminspace;

import com.atlassian.confluence.spaces.actions.SpaceAdminAction;
import com.atlassian.confluence.util.HtmlUtil;
import com.atlassian.xwork.SimpleXsrfTokenGenerator;
import com.atlassian.xwork.XsrfTokenGenerator;
import com.google.gson.Gson;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;
import lombok.AccessLevel;
import lombok.Getter;
import org.apache.commons.lang3.StringUtils;
import org.apache.struts2.ServletActionContext;

import javax.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Map;

// getters only: a setter would let a request parameter overwrite any field (the offered source types, the screen's messages, ...)
@Getter
public class AdminSpaceActions extends SpaceAdminAction {
    // the actions of this plugin are not covered by Confluence's own token check, so the token is checked here
    private static final XsrfTokenGenerator XSRF = new SimpleXsrfTokenGenerator();
    private String errMessage;
    private String confirm;
    private String inputName;
    private String inputPwd;
    private final String plainUrlSourceName = SourceType.PLAIN_URL.getDisplayName();
    private Map<String, SourceProperties> savedSources;
    private final SourceType[] configurableSourcesTypes = {SourceType.GIT, SourceType.SUBVERSION};
    private String testSave;
    // no getter either: through it a nested request parameter could reach the settings' own setters
    @Getter(AccessLevel.NONE)
    private final MarkdownRendererSettings markdownRendererSettings;
    private boolean allowPlainUrl;
    // the source being edited (its row on the screen turns into the form), what the name field shows, and the other fields
    private String editedSrcName;
    private String editedFormName;
    private SourceProperties editedSrcProperties;
    // a refused "add" leaves the add form open with what was typed (plain values: the password is never among them)
    private boolean addFormOpen;
    private String addFormName;
    private String addFormType;
    private String addFormUrl;
    private String addFormUser;
    private boolean addFormRawHtml;


    @Inject
    public AdminSpaceActions(MarkdownRendererSettings markdownRendererSettings) {
        this.markdownRendererSettings = markdownRendererSettings;
    }

    /** Value of the atl_token field every form of the screen must send back. */
    public String getAtlToken() {
        return XSRF.getToken(ServletActionContext.getRequest(), true);
    }

    /**
     * Whether the user administers the whole Confluence, not just this space. Only these users change, approve or deactivate sources and the Plain URL
     * setting; a space administrator can only see them and add new ones. A method, not a property: no request parameter can set it.
     */
    public boolean isConfluenceAdmin() {
        return getPermissionManager().isConfluenceAdministrator(getAuthenticatedUser());
    }

    /**
     * A Confluence administrator manages the sources from the screen of any space, also one they do not administer: their right may come from any
     * group, and only the group confluence-administrators passes every space permission check by itself.
     */
    @Override
    public boolean isPermitted() {
        return getSpace() != null && isConfluenceAdmin() || super.isPermitted();
    }

    /**
     * What the approver was shown, sent back with "Approve": a stale page must not approve another source that took the name meanwhile
     * (deleted by someone else, then added again by a space admin). Everything the row shows, the password is not: it would land in the page.
     * A JSON array, not joined text: a separator inside a field (a "|" in the URL or the user) must not make two sources look alike.
     */
    public String fingerprint(SourceProperties source) {
        return new Gson().toJson(Arrays.asList(source.getSourceType(), source.getSourceUrl(), source.getSourceUsername(), source.isAllowRawHtml()));
    }

    /** Sources waiting for approval, for the notice a Confluence administrator sees. */
    public long getPendingCount() {
        return savedSources == null ? 0 : savedSources.values().stream().filter(source -> !source.isApproved()).count();
    }

    /** For the screen template: source names, urls and messages come from users and must not reach the html as they are. */
    public String html(String value) {
        return value == null ? "" : HtmlUtil.htmlEncode(value);
    }

    @Override
    public String doDefault() {
        HttpServletRequest request = ServletActionContext.getRequest();
        if (request != null && request.getParameter("rqAction") != null && "POST".equalsIgnoreCase(request.getMethod())) {
            // a change reads the whole list and writes it back: two at once (two admins, two nodes) would lose one of them
            if (!markdownRendererSettings.whileChangingSources(() -> handle(request))) {
                handle(null); // the list as it is, nothing changed
                errMessage = "Another change of the sources is still in progress, please retry later.";
            }
        } else {
            handle(request);
        }
        return INPUT;
    }

    private void handle(HttpServletRequest request) {
        savedSources = markdownRendererSettings.getAllSourcesMap();
        allowPlainUrl = markdownRendererSettings.getAllowPlainUrlParm();

        if (request != null && request.getParameter("rqAction") != null) {
            String rqAction = request.getParameter("rqAction");
            // never null: the list is a TreeMap, which throws on a null key
            String pickedKey = StringUtils.defaultString(request.getParameter("pickedKey"));
            // changes only on POST: a GET link (e.g. an image on another site) must not delete sources
            boolean isPost = "POST".equalsIgnoreCase(request.getMethod());
            if (isPost && !XSRF.validateToken(request, request.getParameter(XSRF.getXsrfTokenName()))) {
                errMessage = "Security token is missing or expired, please reload the page and retry.";
            } else if (!"add".equals(rqAction) && !isConfluenceAdmin()) {
                // checked here and not only by hiding the buttons: the request can be sent without them
                errMessage = "Only a Confluence administrator can edit, delete, approve or deactivate sources and change the Plain URL setting.";
            } else if ("edit".equals(rqAction)) {
                // only fills the form: the source stays until the admin saves. Plain URL is technical: its row has no form
                SourceProperties picked = savedSources.get(pickedKey);
                if (picked != null && picked.getSourceType() != SourceType.PLAIN_URL) {
                    editedSrcName = pickedKey;
                    editedFormName = pickedKey;
                    editedSrcProperties = picked;
                }
            } else if (!isPost) {
                errMessage = "Changes must be sent with POST, please retry.";
            } else if ("delete".equals(rqAction)) {
                if (!StringUtils.isBlank(pickedKey)) {
                    savedSources.remove(pickedKey);
                    markdownRendererSettings.serializeAndSetMap(savedSources);
                }
            } else if ("approve".equals(rqAction)) {
                SourceProperties pending = savedSources.get(pickedKey);
                if (pending != null && !pending.isApproved()) {
                    if (fingerprint(pending).equals(request.getParameter("shown"))) {
                        pending.setApproved(true);
                        markdownRendererSettings.serializeAndSetMap(savedSources);
                    } else {
                        errMessage = "The source changed since the page was loaded, please check it and approve again.";
                    }
                }
            } else if ("deactivate".equals(rqAction) || "activate".equals(rqAction)) {
                SourceProperties source = savedSources.get(pickedKey);
                // a source waiting for approval is not usable anyway: it is approved, not activated
                if (source != null && source.isApproved() && source.getSourceType() != SourceType.PLAIN_URL) {
                    source.setEnabled("activate".equals(rqAction));
                    markdownRendererSettings.serializeAndSetMap(savedSources);
                }
            } else if ("add".equals(rqAction)) {
                addSource(request);
                if (errMessage != null) {
                    keepEditing(request);
                }
            } else if ("savePlainUrlChoice".equals(rqAction)) {
                allowPlainUrl = Boolean.parseBoolean(request.getParameter("isChecked"));
                markdownRendererSettings.setAllowPlainUrlParm(allowPlainUrl);
                savedSources = markdownRendererSettings.getAllSourcesMap(); // Refresh sources list to include Plain Url
            } else {
                errMessage = "Technical error rqAction[" + rqAction + "], please retry.";
            }
        }
    }

    /**
     * The source an "edit" form replaces when saved, null for a new one. Only a Confluence administrator edits: from a space administrator
     * the name would overwrite a source. Never the technical Plain URL, which has no form; nor a source deleted meanwhile.
     */
    private String replacedName(HttpServletRequest request) {
        String name = isConfluenceAdmin() ? request.getParameter("replacedName") : null;
        SourceProperties replaced = StringUtils.isBlank(name) ? null : savedSources.get(name);
        return replaced != null && replaced.getSourceType() != SourceType.PLAIN_URL ? name : null;
    }

    /** A refused save leaves the form open (the edited row, or the add form) with what was typed, instead of throwing it away. */
    private void keepEditing(HttpServletRequest request) {
        String replacedName = replacedName(request);
        boolean editing = replacedName != null;
        SourceType type = SourceType.getFromDisplayName(request.getParameter("newSourceType"));
        if (type == null) {
            type = editing ? savedSources.get(replacedName).getSourceType() : configurableSourcesTypes[0];
        }
        String name = StringUtils.defaultString(request.getParameter("newSourceName"));
        // the password is never sent back to the browser, so the field stays empty
        SourceProperties typed = new SourceProperties(type, request.getParameter("newSourceUrl"), request.getParameter("newSourceUser"), null,
                request.getParameter("newSourceAllowRawHtml") != null);
        if (editing) {
            editedSrcName = replacedName;
            editedFormName = name;
            editedSrcProperties = typed;
        } else {
            addFormOpen = true;
            addFormName = name;
            addFormType = type.getDisplayName();
            addFormUrl = typed.getSourceUrl();
            addFormUser = typed.getSourceUsername();
            addFormRawHtml = typed.isAllowRawHtml();
        }
    }

    private void addSource(HttpServletRequest request) {
        String newSourceName = request.getParameter("newSourceName");
        String newSourceType = request.getParameter("newSourceType");
        String newSourceUrl = request.getParameter("newSourceUrl");
        String newSourceUser = request.getParameter("newSourceUser");
        // a checkbox: sent when ticked, absent otherwise
        boolean allowRawHtml = request.getParameter("newSourceAllowRawHtml") != null;
        // set when the form was filled by "edit": saving replaces that source, under the same or a new name
        boolean confluenceAdmin = isConfluenceAdmin();
        String replacedName = replacedName(request);

        SourceType type = SourceType.getFromDisplayName(newSourceType);
        if (StringUtils.isBlank(newSourceName) || StringUtils.isBlank(newSourceUrl) || StringUtils.isBlank(newSourceUser)) {
            errMessage = "Cannot save new repository, please fill all fields and retry.";
        } else if (type == null || !Arrays.asList(configurableSourcesTypes).contains(type)) {
            // a record without a valid type would make the whole sources list unreadable
            errMessage = "Unknown source type, please retry.";
        } else if (plainUrlSourceName.equals(newSourceName)) {
            errMessage = "Technical name already used for Plain URL Source Type, please pick a different name.";
        } else if (savedSources.containsKey(newSourceName) && !newSourceName.equals(replacedName)) {
            errMessage = "Source with that name already exists, please pick a different name.";
        } else {
            SourceProperties replaced = replacedName == null ? null : savedSources.get(replacedName);
            String newSourcePwd = request.getParameter("newSourcePwd");
            if (StringUtils.isBlank(newSourcePwd) && replaced != null) {
                // the saved password is never sent to the browser, so an empty field keeps it, but only for the same url:
                // otherwise it could be sent to any server
                if (!newSourceUrl.equals(replaced.getSourceUrl())) {
                    errMessage = "Enter the password again when changing the URL.";
                    return;
                }
                newSourcePwd = replaced.getSourcePassword();
            }
            if (StringUtils.isBlank(newSourcePwd)) {
                errMessage = "Cannot save new repository, please fill all fields and retry.";
                return;
            }
            if (replaced != null) {
                savedSources.remove(replacedName);
            }
            // a new source of a space administrator waits for approval; an edited one keeps the state it had
            boolean approved = confluenceAdmin && (replaced == null || replaced.isApproved());
            savedSources.put(newSourceName, new SourceProperties(type, newSourceUrl, newSourceUser, newSourcePwd, allowRawHtml, approved,
                    replaced == null || replaced.isEnabled()));
            markdownRendererSettings.serializeAndSetMap(savedSources);
        }
    }

}
