package org.octopusden.octopus.cdt.mdrenderer.renderingengine;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class UrlTextTest {
    private HttpServer server;
    private final AtomicReference<String> authorization = new AtomicReference<>();

    @Before
    public void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/small", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "# héllo".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        // no Content-Length (chunked): the limit must hold for a server that does not announce the size
        server.createContext("/big", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                byte[] chunk = new byte[1024 * 1024];
                for (int i = 0; i < 11; i++) {
                    out.write(chunk);
                }
            } catch (IOException ignored) {
                // the reader stops at the limit
            }
        });
        server.start();
    }

    @After
    public void stopServer() {
        server.stop(0);
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    @Test
    public void readsUtf8AndSendsGivenAuthorization() {
        String text = UrlText.fetch(url("/small"), UrlText.basicAuth("user:pässword"));

        assertEquals("# héllo", text);
        assertEquals("Basic dXNlcjpww6Rzc3dvcmQ=", authorization.get());
    }

    @Test
    public void takesCredentialsFromTheAddress() {
        UrlText.fetch("http://user:pwd@127.0.0.1:" + server.getAddress().getPort() + "/small", null);

        assertEquals("Basic dXNlcjpwd2Q=", authorization.get());
    }

    @Test
    public void refusesFileOverTheLimit() {
        assertEquals("File is larger than 10 MB.", UrlText.fetch(url("/big"), null));
    }

    @Test
    public void refusesOtherProtocols() {
        assertEquals("Only http and https URLs are supported.", UrlText.fetch("file:///etc/hosts", null));
    }

    @Test
    public void leavesTheJvmCookieHandlerAlone() {
        CookieHandler before = CookieHandler.getDefault();

        UrlText.fetch(url("/small"), null);

        assertSame(before, CookieHandler.getDefault());
    }

    @Test
    public void reportsUnreachableServer() {
        String text = UrlText.fetch("http://127.0.0.1:1/none", null);

        assertTrue(text, text.startsWith("Exception["));
    }

    @Test
    public void keepsCredentialsOutOfErrorText() {
        // a 404 or a refused connection quotes the address the way it was given
        String notFound = UrlText.fetch("http://user:s3cret@127.0.0.1:" + server.getAddress().getPort() + "/missing", null);
        String refused = UrlText.fetch("http://user:s3cret@127.0.0.1:1/none", null);
        String malformed = UrlText.fetch("htp://user:s3cret@127.0.0.1/x", null);

        for (String text : new String[]{notFound, refused, malformed}) {
            assertTrue(text, text.startsWith("Exception["));
            assertFalse(text, text.contains("s3cret"));
            assertFalse(text, text.contains("user:"));
        }
        assertTrue(notFound, notFound.contains("127.0.0.1"));
    }
}
