package org.octopusden.octopus.cdt.mdrenderer.adminspace;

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

    @Before
    public void setUp() {
        stored.put("git", new SourceProperties(SourceType.GIT, "https://git.example.com", "user", "secret"));
        MarkdownRendererSettings settings = new MarkdownRendererSettings(null) {
            @Override
            public Map<String, SourceProperties> getDeserializedSourcesMap() {
                return new TreeMap<>(stored);
            }

            @Override
            public boolean getAllowPlainUrlParm() {
                return false;
            }

            @Override
            public void serializeAndSetMap(Map<String, SourceProperties> map) {
                stored.clear();
                stored.putAll(map);
            }
        };
        action = new AdminSpaceActions(settings);
        ActionContext.of(new HashMap<>()).bind();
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
}
