package org.octopusden.octopus.cdt.mdrenderer.adminspace;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The Velocity template cannot be rendered here (Confluence's own escaping is part of the result), so this guards the one mistake
 * that corrupted data once: Confluence HTML-escapes a quoted "$x" while the string is built, and the form fields escape it again
 * through $action.html(), so a source called R&amp;D came back as R&amp;amp;D and saving it renamed it.
 */
public class SourcesScreenTemplateTest {
    private static String template;

    @BeforeClass
    public static void load() throws Exception {
        try (InputStream in = SourcesScreenTemplateTest.class.getResourceAsStream("/adminscreen/sources-definition-screen.vm");
             Scanner scanner = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
            template = scanner.next();
        }
    }

    @Test
    public void formValuesFromUsersAreNotEscapedWhileTheyAreAssigned() {
        Matcher quoted = Pattern.compile("#set\\(\\$v(Name|Url|User)\\s*=\\s*\"\\$").matcher(template);

        assertFalse("a quoted value is escaped here and again by $action.html()", quoted.find());
    }

    @Test
    public void everyFormValueIsEscapedOnceWhereItIsWritten() {
        for (String field : new String[]{"vName", "vUrl", "vUser"}) {
            assertTrue(field + " must be written through $action.html()", template.contains("value=\"$action.html($" + field + ")\""));
        }
        // nowhere is a value escaped by hand on top of that
        assertEquals(0, countOf("$action.html($action.html("));
    }

    @Test
    public void theValuesAreAssignedForBothForms() {
        for (String assignment : new String[]{"#set($vName = $editedFormName)", "#set($vUrl = $editedSrcProperties.getSourceUrl())",
                "#set($vUser = $editedSrcProperties.getSourceUsername())", "#set($vName = $addFormName)", "#set($vUrl = $addFormUrl)",
                "#set($vUser = $addFormUser)"}) {
            assertTrue(assignment, template.contains(assignment));
        }
    }

    @Test
    public void theControlsOfAConfluenceAdministratorAreShownOnlyToThem() {
        // the server refuses these actions to a space administrator anyway; the screen must not offer them either
        assertEquals("$isAdmin is set once, from the action", 1, countOf("#set($isAdmin"));
        assertTrue(template.contains("#set($isAdmin = \"$action.confluenceAdmin\" == \"true\")"));
        // in a form field (either quotes), or in a link
        Matcher control = Pattern.compile("(?:value=[\"']|rqAction=)(approve|deactivate|activate|edit|delete|savePlainUrlChoice)\\b|id=[\"']allowPlainUrl[\"']")
                .matcher(template);
        java.util.Set<String> found = new java.util.TreeSet<>();
        while (control.find()) {
            found.add(control.group(1) == null ? "allowPlainUrl" : control.group(1));
            assertTrue(control.group() + " outside #if($isAdmin)", insideAdminBranch(control.start()));
        }
        assertEquals("[activate, allowPlainUrl, approve, deactivate, delete, edit, savePlainUrlChoice]", found.toString());
        // a macro is written where it is called, not where it is defined: one defined among the admin controls could be called outside them
        assertFalse("no #macro inside #if($isAdmin)", Pattern.compile("#macro\\(").matcher(template).results()
                .anyMatch(macro -> insideAdminBranch(macro.start())));
    }

    /** Whether the text at the position is written only in the first branch of some #if($isAdmin): follows the nesting of the directives before it. */
    private static boolean insideAdminBranch(int position) {
        // comments may name a directive
        String text = template.substring(0, position).replaceAll("(?s)#\\*.*?\\*#|#\\[\\[.*?]]#", "").replaceAll("##[^\\n]*", "");
        java.util.Deque<Boolean> branches = new java.util.ArrayDeque<>();
        Matcher directive = Pattern.compile("#\\{?(if|elseif|else|end|foreach|macro)\\b\\}?(\\(\\$isAdmin\\))?").matcher(text);
        while (directive.find()) {
            switch (directive.group(1)) {
                case "if":
                    branches.push(directive.group(2) != null);
                    break;
                case "foreach":
                case "macro":
                    branches.push(false);
                    break;
                case "end":
                    branches.pop();
                    break;
                default: // elseif, else: the admin branch has ended
                    branches.pop();
                    branches.push(false);
            }
        }
        return branches.contains(true);
    }

    private static int countOf(String text) {
        int count = 0;
        for (int at = template.indexOf(text); at >= 0; at = template.indexOf(text, at + 1)) {
            count++;
        }
        return count;
    }
}
