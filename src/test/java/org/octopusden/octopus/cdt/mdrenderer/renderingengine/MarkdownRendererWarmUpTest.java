package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import org.junit.Test;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * A stack overflow while flexmark initialises a class leaves the class unusable until its class loader goes away (every
 * later render that needs it throws NoClassDefFoundError), and whether it happens depends on the depth of the first
 * markdown rendered. So the classes must be loaded before any markdown is: that is checked on a fresh class loader,
 * as after a restart of the plugin.
 */
public class MarkdownRendererWarmUpTest {
    private static final class RecordingLoader extends URLClassLoader {
        private final Set<String> requested = Collections.synchronizedSet(new HashSet<String>());
        private final String hidden;

        /** @param hidden name of a class this loader pretends not to have, null for none */
        private RecordingLoader(URL[] urls, String hidden) {
            super(urls, null);
            this.hidden = hidden;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            requested.add(name);
            if (name.equals(hidden)) {
                throw new ClassNotFoundException(name);
            }
            return super.loadClass(name, resolve);
        }
    }

    private static URL[] classpath() throws Exception {
        String path = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        List<URL> urls = new ArrayList<>();
        for (String entry : path.split(File.pathSeparator)) {
            urls.add(new File(entry).toURI().toURL());
        }
        return urls.toArray(new URL[0]);
    }

    @Test
    public void loadingTheRendererLoadsTheFlexmarkClassesBeforeAnyMarkdownIsRendered() throws Exception {
        URL[] urls = classpath();
        try (RecordingLoader loader = AccessController.doPrivileged((PrivilegedAction<RecordingLoader>) () -> new RecordingLoader(urls, null))) {
            loader.loadClass(MarkdownRenderer.class.getName()).getConstructor().newInstance();

            // the entity table is the class that failed in practice, the others stand for the parts of a document
            for (String name : new String[]{"com.vladsch.flexmark.util.sequence.Html5Entities",
                    "com.vladsch.flexmark.ext.tables.TablesExtension", "com.vladsch.flexmark.ext.toc.TocExtension",
                    "com.vladsch.flexmark.html.HtmlRenderer"}) {
                assertTrue(name + " is not loaded yet", loader.requested.contains(name));
            }
            assertTrue("the code block renderer of the plugin", loader.requested.contains(
                    "org.octopusden.octopus.cdt.mdrenderer.renderingengine.CodeBlockExtension$ConfluenceCodeBlockNodeRenderer"));
        }
    }

    @Test
    public void aWarmUpThatFailsDoesNotMakeTheRendererUnusable() throws Exception {
        URL[] urls = classpath();
        // the entity table cannot be loaded: the warm-up fails with NoClassDefFoundError, and that must stay inside it
        try (RecordingLoader loader = AccessController.doPrivileged((PrivilegedAction<RecordingLoader>) () ->
                new RecordingLoader(urls, "com.vladsch.flexmark.util.sequence.Html5Entities"))) {
            Object renderer = loader.loadClass(MarkdownRenderer.class.getName()).getConstructor().newInstance();

            assertNotNull(renderer);
            assertTrue("the warm-up did reach the missing class", loader.requested.contains("com.vladsch.flexmark.util.sequence.Html5Entities"));
        }
    }
}
