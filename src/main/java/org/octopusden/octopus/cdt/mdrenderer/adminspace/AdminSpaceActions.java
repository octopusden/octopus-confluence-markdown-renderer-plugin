package org.octopusden.octopus.cdt.mdrenderer.adminspace;

import com.atlassian.confluence.spaces.actions.SpaceAdminAction;
import com.atlassian.confluence.util.HtmlUtil;
import com.atlassian.xwork.SimpleXsrfTokenGenerator;
import com.atlassian.xwork.XsrfTokenGenerator;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.apache.struts2.ServletActionContext;

import javax.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Map;

@Getter
@Setter
public class AdminSpaceActions extends SpaceAdminAction {
    // the actions of this plugin are not covered by Confluence's own token check, so the token is checked here
    private static final XsrfTokenGenerator XSRF = new SimpleXsrfTokenGenerator();
    private String errMessage;
    private String confirm;
    private String inputName;
    private String inputPwd;
    private String plainUrlSourceName = SourceType.PLAIN_URL.getDisplayName();
    private Map<String, SourceProperties> savedSources;
    private SourceType[] configurableSourcesTypes = {SourceType.GIT, SourceType.SUBVERSION};
    private String testSave;
    private MarkdownRendererSettings markdownRendererSettings;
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

    /** For the screen template: source names, urls and messages come from users and must not reach the html as they are. */
    public String html(String value) {
        return value == null ? "" : HtmlUtil.htmlEncode(value);
    }

    @Override
    public String doDefault() {
        savedSources = markdownRendererSettings.getDeserializedSourcesMap();
        allowPlainUrl = markdownRendererSettings.getAllowPlainUrlParm();
        HttpServletRequest request = ServletActionContext.getRequest();

        if (request != null && request.getParameter("rqAction") != null) {
            String rqAction = request.getParameter("rqAction");
            // changes only on POST: a GET link (e.g. an image on another site) must not delete sources
            boolean isPost = "POST".equalsIgnoreCase(request.getMethod());
            if (isPost && !XSRF.validateToken(request, request.getParameter(XSRF.getXsrfTokenName()))) {
                errMessage = "Security token is missing or expired, please reload the page and retry.";
            } else if ("edit".equals(rqAction)) {
                // only fills the form: the source stays until the admin saves
                String pickedKey = request.getParameter("pickedKey");
                if (!StringUtils.isBlank(pickedKey) && savedSources.containsKey(pickedKey)) {
                    editedSrcName = pickedKey;
                    editedFormName = pickedKey;
                    editedSrcProperties = savedSources.get(pickedKey);
                }
            } else if (!isPost) {
                errMessage = "Changes must be sent with POST, please retry.";
            } else if ("delete".equals(rqAction)) {
                String pickedKey = request.getParameter("pickedKey");
                if (!StringUtils.isBlank(pickedKey)) {
                    savedSources.remove(pickedKey);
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
                savedSources = markdownRendererSettings.getDeserializedSourcesMap(); // Refresh sources list to include Plain Url
            } else {
                errMessage = "Technical error rqAction[" + rqAction + "], please retry.";
            }
        }
        return INPUT;
    }

    /** A refused save leaves the form open (the edited row, or the add form) with what was typed, instead of throwing it away. */
    private void keepEditing(HttpServletRequest request) {
        String replacedName = request.getParameter("replacedName");
        boolean editing = !StringUtils.isBlank(replacedName) && savedSources.containsKey(replacedName);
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
        String replacedName = request.getParameter("replacedName");

        SourceType type = SourceType.getFromDisplayName(newSourceType);
        if (StringUtils.isBlank(newSourceName) || StringUtils.isBlank(newSourceUrl) || StringUtils.isBlank(newSourceUser)) {
            errMessage = "Cannot save new repository, please fill all fields and retry.";
        } else if (type == null || !Arrays.asList(configurableSourcesTypes).contains(type)) {
            // a record without a valid type would make the whole sources list unreadable
            errMessage = "Unknown source type, please retry.";
        } else if (plainUrlSourceName.equals(newSourceName)) {
            errMessage = "Technical name already used for Plain URL Source Type, please pick a different name.";
        } else if (savedSources.containsKey(newSourceName) && !newSourceName.equals(replacedName)) {
            errMessage = "Source with that name already exists, please delete existing one or retry with different name.";
        } else {
            SourceProperties replaced = StringUtils.isBlank(replacedName) ? null : savedSources.get(replacedName);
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
            savedSources.put(newSourceName, new SourceProperties(type, newSourceUrl, newSourceUser, newSourcePwd, allowRawHtml));
            markdownRendererSettings.serializeAndSetMap(savedSources);
        }
    }

}
