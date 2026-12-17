package org.octopusden.octopus.cdt.mdrenderer.plainurl;

import org.octopusden.octopus.cdt.mdrenderer.renderingengine.IMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.UrlText;

public class PlainUrlMarkdownFetcher implements IMarkdownFetcher {
    private final String basicUrl;
    public PlainUrlMarkdownFetcher(String plainUrl) {
        basicUrl = plainUrl;
    }

    @Override
    public String fetch() {
        return UrlText.fetch(basicUrl, null);
    }
}
