package org.octopusden.octopus.cdt.mdrenderer;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A local HTTPS server for tests: the Git source accepts nothing but HTTPS. It has a self-signed certificate made by
 * keytool for the test run, which the JVM-wide default of HttpsURLConnection trusts until {@link #close()}.
 */
public final class TestHttpsServer implements AutoCloseable {
    private static final char[] PASSWORD = "changeit".toCharArray();

    /** What the server answers. */
    public static final class Reply {
        final int code;
        final String body;
        final int msPerByte;

        public Reply(int code, String body) {
            this(code, body, 0);
        }

        private Reply(int code, String body, int msPerByte) {
            this.code = code;
            this.body = body;
            this.msPerByte = msPerByte;
        }

        public static Reply ok(String body) {
            return new Reply(200, body);
        }

        /** 200 whose body comes one byte at a time, each after the given pause. */
        public static Reply trickle(String body, int msPerByte) {
            return new Reply(200, body, msPerByte);
        }
    }

    private final HttpsServer server;
    private final SSLSocketFactory previousSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
    private final List<String> requests = Collections.synchronizedList(new ArrayList<String>());
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private volatile Function<String, Reply> responder = request -> new Reply(404, "");
    private final Path directory;

    private TestHttpsServer(Path directory, HttpsServer server) {
        this.directory = directory;
        this.server = server;
    }

    public static TestHttpsServer start() throws Exception {
        Path directory = Files.createTempDirectory(Paths.get("target"), "https-test");
        File keystoreFile = directory.resolve("keystore.p12").toFile();
        Process keytool = new ProcessBuilder(
                Paths.get(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost",
                "-storetype", "PKCS12", "-keystore", keystoreFile.getPath(),
                "-storepass", new String(PASSWORD), "-keypass", new String(PASSWORD))
                .redirectErrorStream(true).redirectOutput(directory.resolve("keytool.log").toFile()).start();
        if (keytool.waitFor() != 0) {
            throw new IOException("keytool failed, see " + directory.resolve("keytool.log"));
        }

        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystoreFile.toPath())) {
            keyStore.load(in, PASSWORD);
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keyStore, PASSWORD);
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keyStore); // the self-signed certificate is its own trust anchor
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);

        HttpsServer httpsServer = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        httpsServer.setHttpsConfigurator(new HttpsConfigurator(context));
        TestHttpsServer result = new TestHttpsServer(directory, httpsServer);
        httpsServer.createContext("/", exchange -> {
            String request = exchange.getRequestURI().getPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery());
            result.requests.add(request);
            result.authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            Reply reply = result.responder.apply(request);
            byte[] body = reply.body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.code, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    if (reply.msPerByte == 0) {
                        out.write(body);
                    }
                    for (int i = 0; reply.msPerByte > 0 && i < body.length; i++) {
                        out.write(body[i]);
                        out.flush();
                        try {
                            Thread.sleep(reply.msPerByte);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
            }
            exchange.close();
        });
        httpsServer.start();
        HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
        return result;
    }

    /** @param responder request path and raw query -> answer */
    public TestHttpsServer respondWith(Function<String, Reply> responder) {
        this.responder = responder;
        return this;
    }

    public String url() {
        return "https://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Path and raw query of every request so far, in arrival order. */
    public List<String> requests() {
        synchronized (requests) {
            return new ArrayList<>(requests);
        }
    }

    public String lastAuthorization() {
        return authorization.get();
    }

    @Override
    public void close() throws IOException {
        server.stop(0);
        HttpsURLConnection.setDefaultSSLSocketFactory(previousSocketFactory);
        List<Path> files;
        try (Stream<Path> walk = Files.walk(directory)) {
            files = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
        for (Path file : files) {
            Files.delete(file);
        }
    }
}
