package org.octopusden.octopus.cdt.mdrenderer.subversion;

import org.octopusden.octopus.cdt.mdrenderer.renderingengine.IMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.UrlText;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

public final class SubversionMarkdownFetcher implements IMarkdownFetcher {
    private final String basicUrl;
    private final String basicAuth;
    public SubversionMarkdownFetcher(SourceProperties sourceProperties, String svnCountry, String clientCode, String svnBranchPath, String path) throws NullPointerException, UnsupportedEncodingException {
        basicUrl = sourceProperties.getSourceUrl() + ((sourceProperties.getSourceUrl().endsWith("/")) ? "" : "/") +
                URLEncoder.encode(svnCountry, "UTF-8") +
                "/" +
                URLEncoder.encode(clientCode, "UTF-8") +
                (svnBranchPath.startsWith("/") ? "" : "/") +
                svnBranchPath +
                (path.startsWith("/") ? "" : "/") +
                path;

        basicAuth = UrlText.basicAuth(sourceProperties.getSourceUsername() + ":" + sourceProperties.getSourcePassword());
    }

    @Override
    public String fetch() {
        return UrlText.fetch(basicUrl, basicAuth);
    }
}
