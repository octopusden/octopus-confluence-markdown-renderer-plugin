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

    public SourceProperties(String classAsJsonString) {
        JsonObject json = JsonParser.parseString(classAsJsonString).getAsJsonObject();
        // a record without a type must not make the whole list unreadable
        this.sourceType = SourceType.valueOfOrDeprecated(text(json, "sourceType"));
        this.sourceUrl = text(json, "sourceUrl");
        this.sourceUsername = text(json, "sourceUsername");
        this.sourcePassword = text(json, "sourcePassword");
    }

    private static String text(JsonObject json, String name) {
        return json.has(name) && !json.get(name).isJsonNull() ? json.get(name).getAsString() : null;
    }
}
