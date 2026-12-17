package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

public interface IMarkdownFetcher {
    // a page view waits for the source, so a hung server must not hold a Confluence thread forever
    int CONNECT_TIMEOUT_MS = 10_000;
    int READ_TIMEOUT_MS = 30_000;

    String fetch();
}
