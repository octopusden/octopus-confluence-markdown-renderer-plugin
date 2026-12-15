package org.octopusden.octopus.cdt.mdrenderer.parmspersistence;

import com.atlassian.beehive.ClusterLock;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.sal.api.pluginsettings.PluginSettings;
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory;
import com.google.gson.Gson;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceType;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

public class MarkdownRendererSettings {
    private final PluginSettingsFactory pluginSettingsFactory;
    private final static String APP_KEY = "markdownRendererKey";
    private final static String SOURCES_MAP_PARM_NAME = "sourcesMap";
    private final static String ALLOW_PLAIN_URL_PARM_NAME = "allowPlainUrl";
    private final static String SOURCES_LOCK_NAME = MarkdownRendererSettings.class.getName() + ".sources";
    // a change takes milliseconds: a longer wait means a stuck lock (a node that died holding it), and the screen must not hang on it
    final static long SOURCES_LOCK_WAIT_SECONDS = 10;
    private final ClusterLockService clusterLockService;

    public MarkdownRendererSettings(PluginSettingsFactory pluginSettingsFactory, ClusterLockService clusterLockService) {
        this.pluginSettingsFactory = pluginSettingsFactory;
        this.clusterLockService = clusterLockService;
    }

    /**
     * Runs a change of the sources list alone on the whole cluster: it reads the list and writes it back whole, so it must read inside.
     * @return false, the change not run, when the lock did not come free in {@link #SOURCES_LOCK_WAIT_SECONDS}
     */
    public boolean whileChangingSources(Runnable change) {
        ClusterLock lock = clusterLockService.getLockForName(SOURCES_LOCK_NAME);
        try {
            if (!lock.tryLock(SOURCES_LOCK_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        try {
            change.run();
        } finally {
            lock.unlock();
        }
        return true;
    }

    public void setPluginParm(String key, Object value) {
        final PluginSettings settings = pluginSettingsFactory.createSettingsForKey(APP_KEY);
        settings.put(key, value);
    }

    public Object getPluginParm(String key) {
        final PluginSettings settings = pluginSettingsFactory.createSettingsForKey(APP_KEY);
        return settings.get(key);
    }
    
    public void setAllowPlainUrlParm(Boolean allowPlainUrl) {
        setPluginParm(ALLOW_PLAIN_URL_PARM_NAME, allowPlainUrl.toString());
    }
    
    public boolean getAllowPlainUrlParm() {
        if (getPluginParm(ALLOW_PLAIN_URL_PARM_NAME) != null) {
            return Boolean.parseBoolean((String) getPluginParm(ALLOW_PLAIN_URL_PARM_NAME));
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public Map<String, String> getSerializedSourcesMap() {
        return (Map<String, String>) getPluginParm(SOURCES_MAP_PARM_NAME);
    }

    /** Every source, including those still waiting for approval: only for the screen that manages them. */
    @SuppressWarnings("unchecked")
    public Map<String, SourceProperties> getAllSourcesMap() {
        return deserializeMap((Map<String, String>) getPluginParm(SOURCES_MAP_PARM_NAME));
    }

    /** The sources that can be used: those waiting for approval or switched off are left out, so no caller can use one by mistake. */
    public Map<String, SourceProperties> getDeserializedSourcesMap() {
        Map<String, SourceProperties> sources = getAllSourcesMap();
        sources.values().removeIf(source -> !source.isUsable());
        return sources;
    }

    public void serializeAndSetMap(Map<String, SourceProperties> deserializedMap) {
        setPluginParm(SOURCES_MAP_PARM_NAME, serializeMap(deserializedMap));
    }

    public Map<String, SourceProperties> deserializeMap(Map<String, String> serializedMap) {
        Map<String, SourceProperties> deserializedMap = new TreeMap<>();
        
        if (serializedMap != null) {
            serializedMap.forEach((key, value) -> deserializedMap.put(key, new SourceProperties(value)));
        }
        
        if (getAllowPlainUrlParm()) {
            deserializedMap.put(SourceType.PLAIN_URL.getDisplayName(), new SourceProperties(SourceType.PLAIN_URL, null, null, null));
        } else {
            deserializedMap.remove(SourceType.PLAIN_URL.getDisplayName());
        }

        return deserializedMap;
    }

    public Map<String, String> serializeMap(Map<String, SourceProperties> map) {
        Map<String, String> serializedMap = new TreeMap<>();
        if (map != null) {
            map.forEach((key, value) -> serializedMap.put(key, new Gson().toJson(value)));
        }

        return serializedMap;
    }
}
