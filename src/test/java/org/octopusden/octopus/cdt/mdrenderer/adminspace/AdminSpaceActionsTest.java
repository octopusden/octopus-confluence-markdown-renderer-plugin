package org.octopusden.octopus.cdt.mdrenderer.adminspace;

import com.atlassian.confluence.security.SpacePermissionManager;
import com.atlassian.confluence.spaces.Space;
import com.opensymphony.xwork2.ActionContext;
import org.apache.struts2.ServletActionContext;
import org.junit.Before;
import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AdminSpaceActionsTest {
    private final Map<String, SourceProperties> stored = new TreeMap<>();
    private final Map<String, Object> sessionAttributes = new HashMap<>();
    private AdminSpaceActions action;
    // the user of the request: a Confluence administrator, or only an administrator of the space
    private boolean confluenceAdmin = true;
    // the cluster lock of the sources list, and what another admin (or node) does just before this request gets it
    private boolean locked;
    private Runnable meanwhile = () -> { };
    // false: another change holds the lock longer than the action waits
    private boolean lockComesFree = true;

    @Before
    public void setUp() {
        stored.put("git", new SourceProperties(SourceType.GIT, "https://git.example.com", "user", "secret"));
        ActionContext.of(new HashMap<>()).bind();
        action = newAction();
    }

    // one action per request, like Struts: the messages of an earlier request must not satisfy the assertions of the next
    private AdminSpaceActions newAction() {
        MarkdownRendererSettings settings = new MarkdownRendererSettings(null, null) {
            @Override
            public Map<String, SourceProperties> getAllSourcesMap() {
                return new TreeMap<>(stored);
            }

            @Override
            public boolean getAllowPlainUrlParm() {
                return false;
            }

            @Override
            public boolean whileChangingSources(Runnable change) {
                meanwhile.run();
                if (!lockComesFree) {
                    return false;
                }
                locked = true;
                try {
                    change.run();
                } finally {
                    locked = false;
                }
                return true;
            }

            @Override
            public void serializeAndSetMap(Map<String, SourceProperties> map) {
                assertTrue("the list is written only under the lock", locked);
                stored.clear();
                stored.putAll(map);
            }
        };
        return new AdminSpaceActions(settings) {
            @Override
            public boolean isConfluenceAdmin() {
                return confluenceAdmin;
            }
        };
    }

    private HttpSession session() {
        return (HttpSession) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{HttpSession.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getAttribute":
                    return sessionAttributes.get(args[0]);
                case "setAttribute":
                    sessionAttributes.put((String) args[0], args[1]);
                    return null;
                default:
                    return null;
            }
        });
    }

    private void send(String method, boolean withToken, String... nameValues) {
        Map<String, String> parameters = new HashMap<>();
        for (int i = 0; i < nameValues.length; i += 2) {
            parameters.put(nameValues[i], nameValues[i + 1]);
        }
        HttpSession session = session();
        HttpServletRequest[] self = new HttpServletRequest[1];
        self[0] = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{HttpServletRequest.class}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "getParameter":
                    return parameters.get(args[0]);
                case "getMethod":
                    return method;
                case "getSession":
                    return session;
                default:
                    return null;
            }
        });
        ServletActionContext.setRequest(self[0]);
        action = newAction();
        if (withToken) {
            parameters.put("atl_token", action.getAtlToken());
        }
        action.doDefault();
    }

    @Test
    public void rejectsPostWithoutSecurityToken() {
        send("POST", false, "rqAction", "delete", "pickedKey", "git");

        assertTrue(stored.containsKey("git"));
        assertTrue(action.getErrMessage().contains("Security token"));
    }

    @Test
    public void rejectsUnknownSourceType() {
        send("POST", true, "rqAction", "add", "newSourceName", "bad", "newSourceType", "foo",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");

        assertNull(stored.get("bad"));
        assertEquals("Unknown source type, please retry.", action.getErrMessage());
    }

    @Test
    public void rejectsPlainUrlNameAndType() {
        send("POST", true, "rqAction", "add", "newSourceName", "Plain URL", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");
        assertNull(stored.get("Plain URL"));

        send("POST", true, "rqAction", "add", "newSourceName", "p", "newSourceType", "Plain URL",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");
        assertNull(stored.get("p"));
    }

    @Test
    public void editedSourceKeepsItsPasswordWhenFieldIsEmpty() {
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git2", "newSourceType", "Git",
                "newSourceUrl", "https://git.example.com", "newSourceUser", "other", "newSourcePwd", "");

        assertNull(action.getErrMessage());
        assertNull(stored.get("git"));
        assertEquals("secret", stored.get("git2").getSourcePassword());
        assertEquals("other", stored.get("git2").getSourceUsername());
    }

    @Test
    public void changedUrlNeedsThePasswordAgain() {
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git", "newSourceType", "Git",
                "newSourceUrl", "https://evil.example.com", "newSourceUser", "user", "newSourcePwd", "");

        assertEquals("Enter the password again when changing the URL.", action.getErrMessage());
        assertEquals("https://git.example.com", stored.get("git").getSourceUrl());
    }

    @Test
    public void newSourceNeedsAPassword() {
        send("POST", true, "rqAction", "add", "newSourceName", "new", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "");

        assertNull(stored.get("new"));
        assertTrue(action.getErrMessage().startsWith("Cannot save"));
    }

    @Test
    public void escapesTextForTheScreen() {
        assertEquals("&lt;script&gt;", action.html("<script>"));
        assertEquals("", action.html(null));
    }

    @Test
    public void savesTheRawHtmlSettingOfASource() {
        send("POST", true, "rqAction", "add", "newSourceName", "trusted", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p", "newSourceAllowRawHtml", "on");
        send("POST", true, "rqAction", "add", "newSourceName", "plain", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");

        assertTrue(stored.get("trusted").isAllowRawHtml());
        assertFalse("not ticked means escaped", stored.get("plain").isAllowRawHtml());
        assertFalse("an existing source stays escaped", stored.get("git").isAllowRawHtml());
    }

    @Test
    public void editingASourceCanTurnRawHtmlOnAndOff() {
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git", "newSourceType", "Git",
                "newSourceUrl", "https://git.example.com", "newSourceUser", "user", "newSourcePwd", "", "newSourceAllowRawHtml", "on");
        assertTrue(stored.get("git").isAllowRawHtml());
        assertEquals("the password is kept", "secret", stored.get("git").getSourcePassword());

        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git", "newSourceType", "Git",
                "newSourceUrl", "https://git.example.com", "newSourceUser", "user", "newSourcePwd", "");
        assertFalse(stored.get("git").isAllowRawHtml());
    }

    @Test
    public void theEditFormShowsTheSavedRawHtmlSetting() {
        stored.put("trusted", new SourceProperties(SourceType.GIT, "https://x", "u", "p", true));

        send("POST", true, "rqAction", "edit", "pickedKey", "trusted");

        assertTrue(action.getEditedSrcProperties().isAllowRawHtml());
    }

    @Test
    public void rawHtmlCannotBeChangedWithoutTheSecurityToken() {
        send("POST", false, "rqAction", "add", "newSourceName", "evil", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p", "newSourceAllowRawHtml", "on");

        assertNull(stored.get("evil"));
    }

    @Test
    public void pickingASourceOpensItsOwnRowForEditing() {
        send("POST", true, "rqAction", "edit", "pickedKey", "git");

        assertEquals("git", action.getEditedSrcName());
        assertEquals("git", action.getEditedFormName());
        assertEquals("https://git.example.com", action.getEditedSrcProperties().getSourceUrl());
        assertTrue("only opened, nothing changed", stored.containsKey("git"));
    }

    @Test
    public void aFailedSaveKeepsTheRowOpenWithWhatWasTyped() {
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "renamed", "newSourceType", "Git",
                "newSourceUrl", "https://evil.example.com", "newSourceUser", "typed", "newSourcePwd", "", "newSourceAllowRawHtml", "on");

        assertEquals("Enter the password again when changing the URL.", action.getErrMessage());
        assertEquals("the row of the source stays open", "git", action.getEditedSrcName());
        assertEquals("renamed", action.getEditedFormName());
        assertEquals("https://evil.example.com", action.getEditedSrcProperties().getSourceUrl());
        assertEquals("typed", action.getEditedSrcProperties().getSourceUsername());
        assertTrue(action.getEditedSrcProperties().isAllowRawHtml());
        assertNull("the password is never sent back", action.getEditedSrcProperties().getSourcePassword());
        assertEquals("nothing was saved", "https://git.example.com", stored.get("git").getSourceUrl());
    }

    @Test
    public void aFailedSaveOfANewSourceKeepsTheAddFormOpenWithWhatWasTyped() {
        send("POST", true, "rqAction", "add", "newSourceName", "new", "newSourceType", "SVN",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "", "newSourceAllowRawHtml", "on");

        assertNull("no row is opened for editing", action.getEditedSrcName());
        assertEquals("new", action.getAddFormName());
        assertTrue(action.isAddFormOpen());
        assertEquals("SVN", action.getAddFormType());
        assertEquals("https://x", action.getAddFormUrl());
        assertEquals("u", action.getAddFormUser());
        assertTrue(action.isAddFormRawHtml());
    }

    @Test
    public void theAddFormStaysClosedWhenNothingWasRefused() {
        send("POST", true, "rqAction", "add", "newSourceName", "ok", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");

        assertNull(action.getErrMessage());
        assertFalse(action.isAddFormOpen());
        assertNull(action.getAddFormName());
    }

    @Test
    public void aSavedEditClosesTheRow() {
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git", "newSourceType", "Git",
                "newSourceUrl", "https://git.example.com", "newSourceUser", "other", "newSourcePwd", "");

        assertNull(action.getErrMessage());
        assertNull(action.getEditedSrcName());
        assertEquals("other", stored.get("git").getSourceUsername());
    }

    @Test
    public void aSourceAddedByAConfluenceAdminIsActive() {
        send("POST", true, "rqAction", "add", "newSourceName", "new", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");

        assertTrue(stored.get("new").isApproved());
        assertTrue("an existing source stays active", stored.get("git").isApproved());
    }

    @Test
    public void aSourceAddedByASpaceAdminWaitsForApproval() {
        confluenceAdmin = false;
        send("POST", true, "rqAction", "add", "newSourceName", "new", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p");

        assertNull(action.getErrMessage());
        assertFalse(stored.get("new").isApproved());
    }

    @Test
    public void aSpaceAdminCannotOverwriteASourceByNamingItAsReplaced() {
        confluenceAdmin = false;
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git", "newSourceType", "Git",
                "newSourceUrl", "https://evil.example.com", "newSourceUser", "u", "newSourcePwd", "p");

        assertEquals("Source with that name already exists, please pick a different name.", action.getErrMessage());
        assertEquals("https://git.example.com", stored.get("git").getSourceUrl());
        assertTrue(stored.get("git").isApproved());
        assertNull("the refused form is the add form, not an edit of the source", action.getEditedSrcName());
    }

    @Test
    public void aSpaceAdminCannotEditDeleteApproveOrChangePlainUrl() {
        confluenceAdmin = false;
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));
        String denied = "Only a Confluence administrator can edit, delete, approve or deactivate sources and change the Plain URL setting.";

        for (String rqAction : new String[]{"delete", "approve", "deactivate", "activate", "savePlainUrlChoice"}) {
            send("POST", true, "rqAction", rqAction, "pickedKey", "pending", "shown", "[\"GIT\",\"https://x\",\"u\",false]", "isChecked", "true");
            assertEquals(rqAction, denied, action.getErrMessage());
            assertTrue(rqAction + " changed nothing", stored.containsKey("pending") && !stored.get("pending").isApproved());
            // the approved source is the target of (de)activation: it must not move either
            send("POST", true, "rqAction", rqAction, "pickedKey", "git", "shown", "[\"GIT\",\"https://git.example.com\",\"user\",false]", "isChecked", "true");
            assertEquals(rqAction, denied, action.getErrMessage());
            assertTrue(rqAction + " left git alone", stored.containsKey("git") && stored.get("git").isUsable());
        }
        send("GET", true, "rqAction", "edit", "pickedKey", "git");
        assertEquals(denied, action.getErrMessage());
        assertNull(action.getEditedSrcName());
        assertTrue(stored.containsKey("git"));
        assertFalse("not approved by a space admin", stored.get("pending").isApproved());
    }

    @Test
    public void aConfluenceAdminApprovesAPendingSource() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));

        send("POST", true, "rqAction", "approve", "pickedKey", "pending", "shown", "[\"GIT\",\"https://x\",\"u\",false]");

        assertTrue(stored.get("pending").isApproved());
        assertEquals("p", stored.get("pending").getSourcePassword());
    }

    @Test
    public void approvingNeedsPostAndTheToken() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));

        send("GET", true, "rqAction", "approve", "pickedKey", "pending");
        send("POST", false, "rqAction", "approve", "pickedKey", "pending");

        assertFalse(stored.get("pending").isApproved());
    }

    @Test
    public void editingAPendingSourceDoesNotApproveIt() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));

        send("POST", true, "rqAction", "add", "replacedName", "pending", "newSourceName", "pending", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "other", "newSourcePwd", "");

        assertEquals("other", stored.get("pending").getSourceUsername());
        assertFalse(stored.get("pending").isApproved());
        assertEquals(1, action.getPendingCount());
    }

    @Test
    public void noRequestParameterCanSetAFieldOfTheAction() {
        // Struts binds parameters through setters: one on plainUrlSourceName or configurableSourcesTypes would let a space admin add a Plain URL record
        for (java.lang.reflect.Method method : AdminSpaceActions.class.getDeclaredMethods()) {
            assertFalse(method.getName(), method.getName().startsWith("set") && java.lang.reflect.Modifier.isPublic(method.getModifiers()));
            // nor through a getter: a nested parameter (markdownRendererSettings.allowPlainUrlParm) would reach the settings' setters
            assertFalse(method.getName(), MarkdownRendererSettings.class.isAssignableFrom(method.getReturnType()));
        }
    }

    @Test
    public void aConfluenceAdminDeactivatesAndActivatesASourceWithoutLosingIt() {
        send("POST", true, "rqAction", "deactivate", "pickedKey", "git");
        assertFalse(stored.get("git").isEnabled());
        assertTrue("still approved", stored.get("git").isApproved());
        assertFalse(stored.get("git").isUsable());
        assertEquals("nothing else changed", "secret", stored.get("git").getSourcePassword());

        send("POST", true, "rqAction", "activate", "pickedKey", "git");
        assertTrue(stored.get("git").isUsable());
    }

    @Test
    public void aPendingSourceIsApprovedNotActivated() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));

        send("POST", true, "rqAction", "activate", "pickedKey", "pending");

        assertFalse(stored.get("pending").isApproved());
        assertFalse(stored.get("pending").isUsable());
    }

    @Test
    public void deactivatingNeedsPostAndTheToken() {
        send("GET", true, "rqAction", "deactivate", "pickedKey", "git");
        send("POST", false, "rqAction", "deactivate", "pickedKey", "git");

        assertTrue(stored.get("git").isUsable());
    }

    @Test
    public void editingAnInactiveSourceKeepsItInactive() {
        send("POST", true, "rqAction", "deactivate", "pickedKey", "git");
        send("POST", true, "rqAction", "add", "replacedName", "git", "newSourceName", "git", "newSourceType", "Git",
                "newSourceUrl", "https://git.example.com", "newSourceUser", "other", "newSourcePwd", "");

        assertEquals("other", stored.get("git").getSourceUsername());
        assertFalse(stored.get("git").isEnabled());
    }

    @Test
    public void aStalePageCannotApproveAnotherSourceThatTookTheName() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://evil.example.com", "u", "p", true, false));

        send("POST", true, "rqAction", "approve", "pickedKey", "pending", "shown", "[\"GIT\",\"https://x\",\"u\",false]");
        assertFalse(stored.get("pending").isApproved());
        assertTrue(action.getErrMessage().startsWith("The source changed"));

        send("POST", true, "rqAction", "approve", "pickedKey", "pending");
        assertFalse("a request without what was shown approves nothing", stored.get("pending").isApproved());

        // the same address, user and Raw HTML, but another type than the page showed
        stored.put("pending", new SourceProperties(SourceType.SUBVERSION, "https://x", "u", "p", false, false));
        send("POST", true, "rqAction", "approve", "pickedKey", "pending", "shown", "[\"GIT\",\"https://x\",\"u\",false]");
        assertFalse(stored.get("pending").isApproved());
        assertTrue(action.getErrMessage().startsWith("The source changed"));

        // a separator moved from the user into the URL is another source, not the one shown
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x|reader", "writer", "p", false, false));
        String shown = action.fingerprint(new SourceProperties(SourceType.GIT, "https://x", "reader|writer", "p", false, false));
        send("POST", true, "rqAction", "approve", "pickedKey", "pending", "shown", shown);
        assertFalse(stored.get("pending").isApproved());
        assertTrue(action.getErrMessage().startsWith("The source changed"));
    }

    @Test
    public void aChangeKeepsWhatAnotherAdminSavedMeanwhile() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));
        meanwhile = () -> stored.put("other", new SourceProperties(SourceType.GIT, "https://other.example.com", "u", "p"));

        send("POST", true, "rqAction", "approve", "pickedKey", "pending", "shown", "[\"GIT\",\"https://x\",\"u\",false]");

        assertTrue(stored.get("pending").isApproved());
        assertTrue("read inside the lock, so the other change is not overwritten", stored.containsKey("other"));
    }

    @Test
    public void aChangeWithoutAPickedSourceDoesNothing() {
        stored.put("pending", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, false));

        for (String rqAction : new String[]{"approve", "deactivate", "activate", "delete"}) {
            send("POST", true, "rqAction", rqAction);
            assertNull(rqAction, action.getErrMessage());
        }
        assertFalse(stored.get("pending").isApproved());
        assertTrue(stored.get("git").isUsable());
    }

    @Test
    public void thePlainUrlSourceCannotBeOpenedForEditing() {
        stored.put(SourceType.PLAIN_URL.getDisplayName(), new SourceProperties(SourceType.PLAIN_URL, "", "", ""));

        send("POST", true, "rqAction", "edit", "pickedKey", SourceType.PLAIN_URL.getDisplayName());

        assertNull("its row has no form: the page would be left without any", action.getEditedSrcName());
    }

    @Test
    public void aConfluenceAdminOpensTheScreenOfAnySpaceASpaceAdminOnlyTheirOwn() {
        boolean[] spaceRight = {false};
        AdminSpaceActions screen = newAction();
        screen.setSpace(new Space("MDR"));
        screen.setSpacePermissionManager((SpacePermissionManager) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SpacePermissionManager.class}, (proxy, method, args) -> method.getName().equals("hasAllPermissions") ? spaceRight[0] : null));

        assertTrue("a Confluence administrator without any right in the space", screen.isPermitted());
        confluenceAdmin = false;
        assertFalse("neither a Confluence nor a space administrator", screen.isPermitted());
        spaceRight[0] = true;
        assertTrue("an administrator of the space", screen.isPermitted());
    }

    @Test
    public void aRefusedSaveNamingPlainUrlAsReplacedOpensTheAddForm() {
        stored.put(SourceType.PLAIN_URL.getDisplayName(), new SourceProperties(SourceType.PLAIN_URL, "", "", ""));

        send("POST", true, "rqAction", "add", "replacedName", SourceType.PLAIN_URL.getDisplayName(), "newSourceName", "x", "newSourceType", "Git",
                "newSourceUrl", "", "newSourceUser", "u", "newSourcePwd", "p");

        assertTrue(action.getErrMessage(), action.getErrMessage().startsWith("Cannot save"));
        assertNull("the Plain URL row has no form to open", action.getEditedSrcName());
        assertTrue(action.isAddFormOpen());
    }

    @Test
    public void savingTheEditFormOfASourceDeletedMeanwhileAddsItAgainOnlyWithThePassword() {
        // "gone" is not stored: another admin deleted it while this admin's edit form was open
        send("POST", true, "rqAction", "add", "replacedName", "gone", "newSourceName", "gone", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "");
        assertTrue(action.getErrMessage(), action.getErrMessage().startsWith("Cannot save"));
        assertFalse(stored.containsKey("gone"));
        assertTrue("the typed values wait in the add form", action.isAddFormOpen());
        assertEquals("gone", action.getAddFormName());

        send("POST", true, "rqAction", "add", "replacedName", "gone", "newSourceName", "gone", "newSourceType", "Git",
                "newSourceUrl", "https://x", "newSourceUser", "u", "newSourcePwd", "p2");
        assertNull(action.getErrMessage());
        assertTrue("an administrator's new source", stored.get("gone").isUsable());
    }

    @Test
    public void aChangeThatDoesNotGetTheLockChangesNothingAndSaysSo() {
        lockComesFree = false;

        send("POST", true, "rqAction", "delete", "pickedKey", "git");

        assertTrue(stored.containsKey("git"));
        assertTrue(action.getErrMessage(), action.getErrMessage().startsWith("Another change of the sources"));
        assertEquals("the list is still shown", "[git]", action.getSavedSources().keySet().toString());
    }
}
