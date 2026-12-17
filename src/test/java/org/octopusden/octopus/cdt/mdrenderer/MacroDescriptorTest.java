package org.octopusden.octopus.cdt.mdrenderer;

import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * What the macro dialog shows comes from two places that must agree: the parameters in atlassian-plugin.xml and the texts in
 * MarkdownRendererPlugin.properties, found by the key plugin key + macro name + parameter. A key that does not match is not an
 * error anywhere: the dialog just shows the bare parameter name.
 */
public class MacroDescriptorTest {
    private static String pluginKey;
    private static String macroName;
    private static final List<String> PARAMETERS = new ArrayList<>();
    private static final Properties TEXTS = new Properties();

    @BeforeClass
    public static void load() throws Exception {
        try (InputStream xml = MacroDescriptorTest.class.getResourceAsStream("/atlassian-plugin.xml")) {
            Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).getDocumentElement();
            pluginKey = root.getAttribute("key");
            Element macro = (Element) root.getElementsByTagName("xhtml-macro").item(0);
            macroName = macro.getAttribute("name");
            NodeList list = macro.getElementsByTagName("parameter");
            for (int i = 0; i < list.getLength(); i++) {
                PARAMETERS.add(((Element) list.item(i)).getAttribute("name"));
            }
        }
        try (InputStreamReader texts = new InputStreamReader(
                MacroDescriptorTest.class.getResourceAsStream("/MarkdownRendererPlugin.properties"), StandardCharsets.ISO_8859_1)) {
            TEXTS.load(texts);
        }
    }

    @Test
    public void parameterNamesAreTheOnesSavedMacrosHold() {
        // a macro on a page stores its parameters by these names: renaming one silently empties that setting on every saved page
        assertEquals(Arrays.asList("sourceName", "svnCountry", "projectKey", "svnBranchPath", "mainRepository", "pathToMarkdownFile",
                "hideFileHeaders", "plainUrl", "branch", "refSwitcher", "refFilter"), PARAMETERS);
    }

    @Test
    public void everyParameterHasAReadableLabelAndDescriptionUnderThePluginKey() {
        assertFalse("the descriptor is read before its placeholders are filled in", pluginKey.startsWith("$"));
        assertFalse(macroName.isEmpty());
        for (String parameter : PARAMETERS) {
            String prefix = pluginKey + "." + macroName + ".param." + parameter;
            String label = TEXTS.getProperty(prefix + ".label");
            String description = TEXTS.getProperty(prefix + ".desc");

            assertNotNull("no label under " + prefix + ".label", label);
            assertFalse(parameter + " shows its own name", label.equals(parameter));
            assertTrue("label of " + parameter + " is not readable text: " + label, label.matches("[A-Z][A-Za-z /]*"));
            assertNotNull("no description under " + prefix + ".desc", description);
            assertFalse("description of " + parameter + " is empty or a placeholder: " + description, description.trim().isEmpty() || description.contains("{}"));
        }
    }

    @Test
    public void theMacroHasATitle() {
        assertNotNull(TEXTS.getProperty(pluginKey + "." + macroName + ".label"));
    }

    @Test
    public void noTextIsLeftUnderAKeyThatBelongsToNoParameter() {
        String prefix = pluginKey + "." + macroName + ".param.";
        for (String key : TEXTS.stringPropertyNames()) {
            assertTrue("this key is found by nobody: " + key, key.equals(pluginKey + "." + macroName + ".label")
                    || key.startsWith(prefix) && PARAMETERS.contains(key.substring(prefix.length()).replaceAll("\\.(label|desc)$", "")));
        }
    }
}
