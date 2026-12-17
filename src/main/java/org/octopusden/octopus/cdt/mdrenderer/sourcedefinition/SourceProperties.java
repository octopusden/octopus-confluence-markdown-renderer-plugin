package org.octopusden.octopus.cdt.mdrenderer.sourcedefinition;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

@AllArgsConstructor
@Getter
@Setter
public final class SourceProperties {
    private SourceType sourceType;
    private String sourceUrl;
    private String sourceUsername;
    private String sourcePassword;
    // Markdown of this source may carry raw HTML into the page, which then runs as script in the viewer's session. It is the
    // administrator's decision, per source: off unless they trust everyone who can change the markdown (never a page editor's)
    private boolean allowRawHtml;
    // a source created by a space administrator stays inactive until a Confluence administrator approves it
    private boolean approved;
    // a Confluence administrator can switch an approved source off without deleting it: macros stop using it, nothing else changes
    private boolean enabled;

    public SourceProperties(SourceType sourceType, String sourceUrl, String sourceUsername, String sourcePassword) {
        this(sourceType, sourceUrl, sourceUsername, sourcePassword, false);
    }

    public SourceProperties(SourceType sourceType, String sourceUrl, String sourceUsername, String sourcePassword, boolean allowRawHtml) {
        this(sourceType, sourceUrl, sourceUsername, sourcePassword, allowRawHtml, true);
    }

    public SourceProperties(SourceType sourceType, String sourceUrl, String sourceUsername, String sourcePassword, boolean allowRawHtml, boolean approved) {
        this(sourceType, sourceUrl, sourceUsername, sourcePassword, allowRawHtml, approved, true);
    }

    /** Whether macros can use the source: approved, and not switched off. */
    public boolean isUsable() {
        return approved && enabled;
    }

    public SourceProperties(String classAsJsonString) {
        JsonObject json = JsonParser.parseString(classAsJsonString).getAsJsonObject();
        // a record without a type must not make the whole list unreadable
        this.sourceType = SourceType.valueOfOrDeprecated(text(json, "sourceType"));
        this.sourceUrl = text(json, "sourceUrl");
        this.sourceUsername = text(json, "sourceUsername");
        this.sourcePassword = text(json, "sourcePassword");
        // a source saved before the setting existed has none: raw HTML stays off
        this.allowRawHtml = json.has("allowRawHtml") && json.get("allowRawHtml").isJsonPrimitive() && json.get("allowRawHtml").getAsBoolean();
        // a source saved before approval existed was made by an administrator: it stays active. An unreadable value does not.
        this.approved = !json.has("approved") || (json.get("approved").isJsonPrimitive() && json.get("approved").getAsBoolean());
        // the same for a source saved before it could be switched off: it is on
        this.enabled = !json.has("enabled") || (json.get("enabled").isJsonPrimitive() && json.get("enabled").getAsBoolean());
    }

    private static String text(JsonObject json, String name) {
        return json.has(name) && !json.get(name).isJsonNull() ? json.get(name).getAsString() : null;
    }
}
