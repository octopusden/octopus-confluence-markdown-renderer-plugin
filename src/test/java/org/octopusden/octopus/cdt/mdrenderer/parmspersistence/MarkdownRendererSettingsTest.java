package org.octopusden.octopus.cdt.mdrenderer.parmspersistence;

import com.atlassian.beehive.ClusterLock;
import com.atlassian.beehive.ClusterLockService;
import org.junit.Test;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MarkdownRendererSettingsTest {
    private boolean plainUrlAllowed;
    private final Map<String, String> stored = new TreeMap<>();
    private final MarkdownRendererSettings settings = new MarkdownRendererSettings(null, null) {
        @Override
        public Object getPluginParm(String key) {
            if ("allowPlainUrl".equals(key)) {
                return String.valueOf(plainUrlAllowed);
            }
            return "sourcesMap".equals(key) ? stored : null;
        }
    };

    @Test
    public void sourcesWaitingForApprovalOrSwitchedOffAreNotUsable() {
        Map<String, SourceProperties> all = new TreeMap<>();
        all.put("active", new SourceProperties(SourceType.GIT, "https://x", "u", "p", false, true));
        all.put("pending", new SourceProperties(SourceType.GIT, "https://y", "u", "p", false, false));
        all.put("off", new SourceProperties(SourceType.GIT, "https://z", "u", "p", false, true, false));
        stored.putAll(settings.serializeMap(all));

        assertEquals("[active, off, pending]", settings.getAllSourcesMap().keySet().toString());
        assertEquals("[active]", settings.getDeserializedSourcesMap().keySet().toString());
        assertTrue(settings.getDeserializedSourcesMap().get("active").isApproved());
    }

    @Test
    public void plainUrlIsUsableOnlyWhileAllowed() {
        assertEquals("[]", settings.getDeserializedSourcesMap().keySet().toString());

        plainUrlAllowed = true;
        assertEquals("[Plain URL]", settings.getDeserializedSourcesMap().keySet().toString());
    }

    @Test
    public void aChangeRunsOnlyUnderTheLockAndDoesNotWaitForeverForIt() {
        List<String> calls = new ArrayList<>();
        boolean[] free = {true};
        ClusterLock lock = (ClusterLock) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ClusterLock.class}, (proxy, method, args) -> {
            calls.add(method.getName() + (args == null ? "" : "(" + args[0] + ")"));
            return "tryLock".equals(method.getName()) ? free[0] : null;
        });
        ClusterLockService locks = (ClusterLockService) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ClusterLockService.class},
                (proxy, method, args) -> lock);
        MarkdownRendererSettings locked = new MarkdownRendererSettings(null, locks);

        assertTrue(locked.whileChangingSources(() -> calls.add("change")));
        assertEquals("[tryLock(" + MarkdownRendererSettings.SOURCES_LOCK_WAIT_SECONDS + "), change, unlock]", calls.toString());

        calls.clear();
        free[0] = false;
        assertFalse("a stuck lock", locked.whileChangingSources(() -> calls.add("change")));
        assertEquals("[tryLock(" + MarkdownRendererSettings.SOURCES_LOCK_WAIT_SECONDS + ")]", calls.toString());
    }
}
