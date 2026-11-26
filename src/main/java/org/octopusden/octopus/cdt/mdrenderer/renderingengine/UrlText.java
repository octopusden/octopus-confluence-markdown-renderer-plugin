package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import com.atlassian.confluence.util.HtmlUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Loading of a markdown file over http(s), shared by the sources that have no REST API (SVN, Plain URL) and by the Git raw download.
 */
public final class UrlText {
    // one file is held in memory per request, so a huge file at the source must not reach the heap
    private static final int MAX_BYTES = 10 * 1024 * 1024;

    public static class TooLargeException extends IOException {
        private static final long serialVersionUID = 4821160336437346017L;

        private TooLargeException() {
            super("File is larger than 10 MB.");
        }
    }

    private UrlText() {
    }

    /** @param credentials user:password */
    public static String basicAuth(String credentials) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Text of the file, or the reason it cannot be loaded.
     * @param authorization value of the Authorization header, null to use the credentials within the address (if any)
     */
    public static String fetch(String address, String authorization) {
        try {
            URL url = new URL(address);
            // file:, jar:, ftp: would let a page editor read files of the Confluence server
            if (!"http".equalsIgnoreCase(url.getProtocol()) && !"https".equalsIgnoreCase(url.getProtocol())) {
                return "Only http and https URLs are supported.";
            }
            URLConnection connection = url.openConnection();
            connection.setConnectTimeout(IMarkdownFetcher.CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(IMarkdownFetcher.READ_TIMEOUT_MS);
            if (authorization != null) {
                connection.setRequestProperty("Authorization", authorization);
            } else if (url.getUserInfo() != null) {
                connection.setRequestProperty("Authorization", basicAuth(url.getUserInfo()));
            }
            try (InputStream inputStream = connection.getInputStream()) {
                return new String(readCapped(inputStream, connection.getContentLengthLong()), StandardCharsets.UTF_8);
            }
        } catch (MalformedURLException e) {
            return "Exception[" + HtmlUtil.htmlEncode(withoutCredentials(e.toString())) + "] during URL creation.";
        } catch (TooLargeException e) {
            return HtmlUtil.htmlEncode(e.getMessage());
        } catch (IOException e) {
            return "Exception[" + HtmlUtil.htmlEncode(withoutCredentials(e.toString())) + "] during connection opening.";
        }
    }

    // the message of an exception often quotes the address as given, with the user:password within it, and every viewer reads it
    private static String withoutCredentials(String text) {
        return text.replaceAll("(?<=//)[^/\\s]*@", "");
    }

    /**
     * @param contentLength size announced by the server, -1 if unknown
     * @throws TooLargeException if the content is over the limit, announced or not
     */
    public static byte[] readCapped(InputStream inputStream, long contentLength) throws IOException {
        if (contentLength > MAX_BYTES) {
            throw new TooLargeException();
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] data = new byte[8192];
        int count;
        while ((count = inputStream.read(data, 0, data.length)) != -1) {
            if (buffer.size() + count > MAX_BYTES) {
                throw new TooLargeException();
            }
            buffer.write(data, 0, count);
        }
        return buffer.toByteArray();
    }
}
