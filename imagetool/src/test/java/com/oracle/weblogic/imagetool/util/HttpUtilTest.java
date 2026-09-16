// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.Authenticator;
import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProtocolException;
import java.net.ProxySelector;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLException;

import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@Timeout(30)
class HttpUtilTest {
    @TempDir
    Path tempDir;
    private HttpServer server;
    private ExecutorService executor;
    private String base;

    @BeforeEach
    void start() throws Exception {
        TestSetup.setup(tempDir);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    private HttpClient.Builder client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .proxy(ProxySelector.of(null)).cookieHandler(new CookieManager())
            .followRedirects(HttpClient.Redirect.NORMAL);
    }

    private HttpUtil.Session session() {
        return new HttpUtil.Session(client().build(), Duration.ofSeconds(2), 0);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    @Test
    void getXmlUsesDeclaredEncodingAndUserAgent() throws Exception {
        AtomicReference<String> agent = new AtomicReference<>();
        server.createContext("/xml", exchange -> {
            agent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            respond(exchange, 200, "<?xml version=\"1.0\" encoding=\"UTF-8\"?><result>café</result>");
        });
        assertEquals("café", HttpUtil.getXMLContent(base + "/xml", null, null).getDocumentElement().getTextContent());
        assertEquals("Wget/1.10", agent.get());
    }

    @Test
    void rejectsMalformedXmlAndExternalEntities() {
        assertThrows(ProtocolException.class, () -> HttpUtil.parseXml("<broken>"));
        assertThrows(ProtocolException.class, () -> HttpUtil.parseXml(
            "<!DOCTYPE foo [<!ENTITY xxe SYSTEM 'file:///does-not-exist'>]><foo>&xxe;</foo>"));
    }

    @Test
    void errorsRetainStatusWithoutQuerySecrets() {
        server.createContext("/missing", exchange -> respond(exchange, 404, "not a patch"));
        HttpUtil.HttpStatusException failure = assertThrows(HttpUtil.HttpStatusException.class,
            () -> session().get(base + "/missing?token=secret"));
        assertEquals(404, failure.getStatusCode());
        assertTrue(failure.getMessage().contains("/missing"));
        assertFalse(failure.getMessage().contains("secret"));
    }

    @Test
    void followsRedirectWithCookiesAndPostsMultipart() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> cookie = new AtomicReference<>();
        server.createContext("/release", exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "session=ready; Path=/; HttpOnly");
            exchange.getResponseHeaders().add("Location", "/login-done");
            respond(exchange, 302, "redirect");
        });
        server.createContext("/login-done", exchange -> respond(exchange, 200, "<release/>"));
        server.createContext("/conflict", exchange -> {
            cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "<conflicts>none</conflicts>");
        });
        assertEquals("none", session().checkConflicts(base + "/release", base + "/conflict", "<patch>café</patch>")
            .getDocumentElement().getTextContent());
        assertTrue(cookie.get().contains("session=ready"));
        String boundary = contentType.get().substring(contentType.get().indexOf("boundary=") + 9);
        assertTrue(body.get().startsWith("--" + boundary + "\r\n"));
        assertTrue(body.get().contains("name=\"request_xml\"\r\n"));
        assertTrue(body.get().contains("\r\n\r\n<patch>café</patch>\r\n"));
        assertTrue(body.get().endsWith("--" + boundary + "--\r\n"));
    }

    @Test
    void conflictFailureRetainsHttpError() {
        server.createContext("/release", exchange -> respond(exchange, 200, "<release/>"));
        server.createContext("/conflict", exchange -> respond(exchange, 403, "denied"));
        assertEquals(403, assertThrows(HttpUtil.HttpStatusException.class,
            () -> session().checkConflicts(base + "/release", base + "/conflict", "<patch/>")).getStatusCode());
    }

    @Test
    void authenticatesOnChallenge() throws Exception {
        server.createContext("/secure", exchange -> respond(exchange, 200, "<ok/>"))
            .setAuthenticator(new BasicAuthenticator("support") {
                @Override
                public boolean checkCredentials(String user, String password) {
                    return "support-user".equals(user) && "support-secret".equals(password);
                }
            });
        HttpClient http = client().authenticator(new HttpUtil.OracleAuthenticator(
            "support-user", "support-secret", URI.create(base))).build();
        assertEquals("<ok/>", new String(new HttpUtil.Session(http, Duration.ofSeconds(2), 0)
            .get(base + "/secure"), StandardCharsets.UTF_8));
        assertEquals(401, assertThrows(HttpUtil.HttpStatusException.class,
            () -> session().get(base + "/secure")).getStatusCode());
    }

    @Test
    void doesNotSendCredentialsToUntrustedRedirect() {
        AtomicReference<String> authorization = new AtomicReference<>();
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://localhost:" + server.getAddress().getPort() + "/other");
            respond(exchange, 302, "redirect");
        });
        server.createContext("/other", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"untrusted\"");
            respond(exchange, 401, "unauthorized");
        });
        HttpClient http = client().authenticator(new HttpUtil.OracleAuthenticator("user", "secret", URI.create(base)))
            .build();
        assertThrows(IOException.class,
            () -> new HttpUtil.Session(http, Duration.ofSeconds(2), 0).get(base + "/redirect"));
        assertEquals(null, authorization.get());
    }

    @Test
    void authenticatedProxyUsesProxyCredentialsOnly() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> proxyAuthorization = new AtomicReference<>();
        server.createContext("/", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String proxyAuth = exchange.getRequestHeaders().getFirst("Proxy-Authorization");
            if (proxyAuth == null) {
                exchange.getResponseHeaders().add("Proxy-Authenticate", "Basic realm=\"proxy\"");
                respond(exchange, 407, "proxy credentials required");
            } else {
                proxyAuthorization.set(proxyAuth);
                respond(exchange, 200, "<proxy/>");
            }
        });
        new SystemProperties("http.proxyHost", "127.0.0.1", "http.proxyPort", "" + server.getAddress().getPort(),
            "http.proxyUser", "proxy-user", "http.proxyPassword", "proxy-secret").execute(() -> {
                HttpClient http = client().proxy(ProxySelector.of(server.getAddress()))
                    .authenticator(new HttpUtil.OracleAuthenticator("oracle-user", "oracle-secret")).build();
                new HttpUtil.Session(http, Duration.ofSeconds(2), 0).get("http://example.invalid/patch");
            });
        String expected = "Basic " + Base64.getEncoder()
            .encodeToString("proxy-user:proxy-secret".getBytes(StandardCharsets.UTF_8));
        assertEquals(expected, proxyAuthorization.get());
        assertEquals(null, authorization.get());
    }

    @Test
    void authenticatesDefaultHttpsPortButRejectsDowngrade() throws Exception {
        HttpUtil.OracleAuthenticator auth = new HttpUtil.OracleAuthenticator("user", "secret",
            URI.create("https://updates.oracle.com"));
        PasswordAuthentication accepted = auth.requestPasswordAuthenticationInstance("updates.oracle.com", null,
            -1, "https", "support", "basic", URI.create("https://updates.oracle.com/patch").toURL(),
            Authenticator.RequestorType.SERVER);
        assertNotNull(accepted);
        assertEquals("user", accepted.getUserName());
        assertEquals(null, auth.requestPasswordAuthenticationInstance("updates.oracle.com", null,
            -1, "http", "support", "basic", URI.create("http://updates.oracle.com/patch").toURL(),
            Authenticator.RequestorType.SERVER));
    }

    @Test
    void tunnelProxyAuthenticationHandlesNullUrlAndRejectsUnrelatedProxy() throws Exception {
        new SystemProperties("https.proxyHost", "proxy.example", "https.proxyPort", "3128",
            "https.proxyUser", "proxy-user", "https.proxyPassword", "proxy-secret").execute(() -> {
                HttpUtil.OracleAuthenticator auth = new HttpUtil.OracleAuthenticator("oracle-user", "oracle-secret");
                PasswordAuthentication accepted = auth.requestPasswordAuthenticationInstance("proxy.example", null,
                    3128, "socket", "proxy", "basic", null, Authenticator.RequestorType.PROXY);
                assertNotNull(accepted);
                assertEquals("proxy-user", accepted.getUserName());
                assertArrayEquals("proxy-secret".toCharArray(), accepted.getPassword());
                assertEquals(null, auth.requestPasswordAuthenticationInstance("unrelated.example", null,
                    3128, "socket", "proxy", "basic", null, Authenticator.RequestorType.PROXY));
            });
    }

    @Test
    void retryConfigurationAndNonRetriableFailures() throws Exception {
        Path settings = tempDir.resolve("settings.yaml");
        Files.write(settings, Arrays.asList("aruRetryMax: 3", "aruRetryInterval: 7"), StandardOpenOption.APPEND);
        ConfigManager.getInstance(settings);
        assertEquals(3, ConfigManager.getInstance().getAruRetryMax());
        assertEquals(2, HttpUtil.retryInterval(1));
        assertEquals(7, HttpUtil.retryInterval(5));
        assertTrue(HttpUtil.retryable(new SocketException("connection reset")));
        assertFalse(HttpUtil.retryable(new IOException("too many authentication attempts")));
        assertFalse(HttpUtil.retryable(new InterruptedIOException()));
        assertFalse(HttpUtil.retryable(new IOException(new UnknownHostException())));
        assertFalse(HttpUtil.retryable(new SSLException("bad certificate")));
        assertFalse(HttpUtil.retryable(new HttpTimeoutException("timeout")));
        assertTrue(HttpUtil.retryable(new HttpUtil.HttpStatusException(429, URI.create(base))));
        assertFalse(HttpUtil.retryable(new HttpUtil.HttpStatusException(401, URI.create(base))));
    }

    @Test
    void retriesTransientGetAndStopsAtConfiguredLimit() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/retry", exchange ->
            respond(exchange, calls.incrementAndGet() == 1 ? 503 : 200, "<ok/>"));
        HttpUtil.Session http = new HttpUtil.Session(client().build(), Duration.ofSeconds(2), 1);
        assertEquals("<ok/>", new String(http.get(base + "/retry"), StandardCharsets.UTF_8));
        assertEquals(2, calls.get());
        server.createContext("/unavailable", exchange -> {
            calls.incrementAndGet();
            respond(exchange, 503, "unavailable");
        });
        assertEquals(503, assertThrows(HttpUtil.HttpStatusException.class,
            () -> http.get(base + "/unavailable")).getStatusCode());
        assertEquals(4, calls.get());
    }

    @Test
    void doesNotAutomaticallyRetryPost() {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/post", exchange -> {
            calls.incrementAndGet();
            respond(exchange, 503, "unavailable");
        });
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/post"))
            .POST(HttpRequest.BodyPublishers.ofString("payload")).build();
        assertThrows(HttpUtil.HttpStatusException.class, () -> new HttpUtil.Session(client().build(),
            Duration.ofSeconds(2), 3).send(request, HttpResponse.BodyHandlers.ofByteArray()));
        assertEquals(1, calls.get());
    }

    @Test
    void downloadsLargeFileWithoutChangingContents() throws Exception {
        byte[] data = new byte[4 * 1024 * 1024];
        Arrays.fill(data, (byte) 123);
        server.createContext("/patch", exchange -> {
            exchange.sendResponseHeaders(200, data.length);
            try (var output = exchange.getResponseBody()) {
                output.write(data);
            }
        });
        Path patch = tempDir.resolve("patch.zip");
        HttpUtil.downloadFile(base + "/patch", patch, null, null);
        assertArrayEquals(data, Files.readAllBytes(patch));
        assertNoPartialFiles();
    }

    @Test
    void failedDownloadPreservesExistingFileAndRemovesPartial() throws Exception {
        Path patch = tempDir.resolve("patch.zip");
        Files.writeString(patch, "existing");
        server.createContext("/missing", exchange -> respond(exchange, 404, "not a patch"));
        assertThrows(HttpUtil.HttpStatusException.class, () -> session().download(base + "/missing", patch));
        assertEquals("existing", Files.readString(patch));
        server.createContext("/truncated", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write(new byte[10]);
            exchange.close();
        });
        assertThrows(IOException.class, () -> session().download(base + "/truncated", patch));
        assertEquals("existing", Files.readString(patch));
        assertNoPartialFiles();
    }

    @Test
    void downloadRetryTruncatesPreviousAttempt() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/patch-retry", exchange -> {
            if (calls.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(200, 1000);
                exchange.getResponseBody().write(new byte[100]);
                exchange.close();
            } else {
                respond(exchange, 200, "complete");
            }
        });
        Path patch = tempDir.resolve("retry.zip");
        new HttpUtil.Session(client().build(), Duration.ofSeconds(2), 1).download(base + "/patch-retry", patch);
        assertEquals("complete", Files.readString(patch));
        assertEquals(2, calls.get());
        assertNoPartialFiles();
    }

    @Test
    void respectsNonProxyHosts() throws Exception {
        server.createContext("/direct", exchange -> respond(exchange, 200, "<direct/>"));
        new SystemProperties("http.proxyHost", "proxy.invalid", "http.proxyPort", "3128",
            "http.nonProxyHosts", "127.0.0.1").execute(() ->
                assertEquals("direct", HttpUtil.getXMLContent(base + "/direct", null, null)
                    .getDocumentElement().getTagName()));
    }

    @Test
    void interruptedDownloadClosesBodyAndRemovesPartial() throws Exception {
        CountDownLatch streaming = new CountDownLatch(1);
        server.createContext("/stream", exchange -> {
            exchange.sendResponseHeaders(200, 100000);
            try (var output = exchange.getResponseBody()) {
                for (int i = 0; i < 100000; i++) {
                    output.write(i);
                    output.flush();
                    if (i == 5) {
                        streaming.countDown();
                    }
                    delay(20);
                }
            }
        });
        Path patch = tempDir.resolve("interrupt.zip");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                session().download(base + "/stream", patch);
            } catch (IOException ex) {
                failure.set(ex);
            }
        });
        worker.start();
        try {
            assertTrue(streaming.await(5, TimeUnit.SECONDS));
            worker.interrupt();
            worker.join(5000);
            assertFalse(worker.isAlive());
            assertTrue(failure.get() instanceof InterruptedIOException);
            assertFalse(Files.exists(patch));
            assertNoPartialFiles();
        } finally {
            worker.interrupt();
        }
    }

    @Test
    void boundsStalledHeadersAndBody() throws Exception {
        server.createContext("/headers", exchange -> delay(2000));
        server.createContext("/body", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write(1);
            exchange.getResponseBody().flush();
            delay(2000);
            exchange.close();
        });
        HttpUtil.Session http = new HttpUtil.Session(client().build(), Duration.ofMillis(500), 0);
        assertThrows(HttpTimeoutException.class, () -> http.get(base + "/headers"));
        Path patch = tempDir.resolve("stalled.zip");
        assertThrows(HttpTimeoutException.class, () -> http.download(base + "/headers", patch));
        HttpTimeoutException failure = assertThrows(HttpTimeoutException.class,
            () -> http.download(base + "/body", patch));
        assertTrue(failure.getMessage().contains("received 1 bytes"));
        assertFalse(Files.exists(patch));
        assertNoPartialFiles();
    }

    @Test
    void downloadIdleTimeoutIsConfigurableAndCanBeDisabled() throws Exception {
        new SystemProperties("imagetool.http.downloadIdleTimeoutSeconds", "600").execute(() ->
            assertEquals(Duration.ofMinutes(10), HttpUtil.downloadIdleTimeout()));
        new SystemProperties("imagetool.http.downloadIdleTimeoutSeconds", "0").execute(() ->
            assertEquals(Duration.ZERO, HttpUtil.downloadIdleTimeout()));
        new SystemProperties("imagetool.http.downloadIdleTimeoutSeconds", "-1").execute(() ->
            assertThrows(IllegalArgumentException.class, HttpUtil::downloadIdleTimeout));
        new SystemProperties("imagetool.http.downloadIdleTimeoutSeconds", "invalid").execute(() ->
            assertThrows(IllegalArgumentException.class, HttpUtil::downloadIdleTimeout));
    }

    @Test
    void disabledIdleTimeoutAllowsLongPause() throws Exception {
        server.createContext("/paused", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            try (var output = exchange.getResponseBody()) {
                output.write(1);
                output.flush();
                delay(1000);
                output.write(2);
            }
        });
        Path patch = tempDir.resolve("paused.zip");
        new HttpUtil.Session(client().build(), Duration.ofMillis(500), Duration.ZERO, 0)
            .download(base + "/paused", patch);
        assertArrayEquals(new byte[]{1, 2}, Files.readAllBytes(patch));
    }

    @Test
    void progressingDownloadMayExceedIdleTimeout() throws Exception {
        server.createContext("/slow", exchange -> {
            exchange.sendResponseHeaders(200, 8);
            try (var output = exchange.getResponseBody()) {
                for (int i = 0; i < 8; i++) {
                    output.write(i);
                    output.flush();
                    delay(200);
                }
            }
        });
        Path patch = tempDir.resolve("slow.zip");
        new HttpUtil.Session(client().build(), Duration.ofMillis(700), 0).download(base + "/slow", patch);
        assertArrayEquals(new byte[]{0, 1, 2, 3, 4, 5, 6, 7}, Files.readAllBytes(patch));
    }

    @Test
    void interruptionStopsRequestAndPreservesFlag() throws Exception {
        CountDownLatch requested = new CountDownLatch(1);
        server.createContext("/wait", exchange -> {
            requested.countDown();
            delay(10000);
        });
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                session().get(base + "/wait");
            } catch (IOException ex) {
                failure.set(ex);
                interrupted.set(Thread.currentThread().isInterrupted());
            }
        });
        worker.start();
        try {
            assertTrue(requested.await(5, TimeUnit.SECONDS));
            worker.interrupt();
            worker.join(5000);
            assertFalse(worker.isAlive());
            assertNotNull(failure.get());
            assertTrue(failure.get() instanceof InterruptedIOException);
            assertTrue(interrupted.get());
        } finally {
            worker.interrupt();
        }
    }

    @Test
    void redirectLoopIsBoundedAndInvalidUrlIsClear() {
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/loop", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "/loop");
            respond(exchange, 302, "loop");
        });
        assertThrows(IOException.class, () -> session().get(base + "/loop"));
        assertTrue(requests.get() < 10);
        assertEquals("Invalid HTTP request URL", assertThrows(IOException.class,
            () -> session().get("not a URL")).getMessage());
    }

    private void assertNoPartialFiles() throws IOException {
        try (var paths = Files.list(tempDir)) {
            assertFalse(paths.anyMatch(path -> path.getFileName().toString().endsWith(".part")));
        }
    }

    private static void delay(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
