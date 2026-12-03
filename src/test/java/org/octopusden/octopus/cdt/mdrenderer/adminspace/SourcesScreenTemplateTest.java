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

    private static int countOf(String text) {
        int count = 0;
        for (int at = template.indexOf(text); at >= 0; at = template.indexOf(text, at + 1)) {
            count++;
        }
        return count;
    }
}
