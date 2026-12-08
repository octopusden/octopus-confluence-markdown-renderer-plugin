package org.octopusden.octopus.cdt.mdrenderer.rest;

import org.octopusden.octopus.cdt.mdrenderer.SourcePlaceholder;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;

import javax.inject.Inject;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.UriInfo;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

@Path("/mdrenderer")
public class MarkdownRendererRestResource {
    private final MarkdownRendererSettings markdownRendererSettings;

    @Inject
    public MarkdownRendererRestResource(MarkdownRendererSettings markdownRendererSettings) {
        this.markdownRendererSettings = markdownRendererSettings;
    }

    @GET
    @Path("sourcesList")
    @Produces({MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML})
    public Response getSourcesList() {
        if (markdownRendererSettings.getSerializedSourcesMap() == null) {
            return Response.ok(null).build();
        }
        Map<String, String> restSources = new TreeMap<>();
        for (Map.Entry<String, SourceProperties> entry : markdownRendererSettings.getDeserializedSourcesMap().entrySet()) {
            restSources.put(entry.getKey(), entry.getValue().getSourceType().toString());
        }
        return Response.ok(restSources).build();
    }

    // card shown in the page editor in place of the macro, see MarkdownRendererMacro#getImagePlaceholder
    @GET
    @Path("placeholder")
    @Produces("image/svg+xml")
    public Response getPlaceholder(@Context UriInfo uriInfo) {
        Map<String, String> parameters = new HashMap<>();
        uriInfo.getQueryParameters().forEach((name, values) -> parameters.put(name, values.get(0)));
        String sourceName = parameters.get("sourceName");
        SourceProperties source = sourceName == null ? null : markdownRendererSettings.getDeserializedSourcesMap().get(sourceName);
        return Response.ok(SourcePlaceholder.render(sourceName, source, parameters)).header("Cache-Control", "no-cache").build();
    }
}
