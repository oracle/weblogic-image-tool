// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises actual TLS, CONNECT tunneling, redirects and interrupted transfer progress without external services. */
@Tag("unit")
@Timeout(30)
class HttpDownloadProxyTest {
    @TempDir
    static Path certificates;
    @TempDir
    Path downloads;
    private static SSLContext tls;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final AtomicInteger tunnels = new AtomicInteger();
    private ExecutorService executor;
    private HttpsServer server;
    private ServerSocket proxy;
    private String base;

    @BeforeAll
    static void certificate() throws Exception {
        Path keyStoreFile = certificates.resolve("test.p12");
        String keytool = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        Path output = certificates.resolve("keytool.log");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", keytool).toString(),
            "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
            "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-storetype", "PKCS12",
            "-keystore", keyStoreFile.toString(), "-storepass", "changeit", "-noprompt")
            .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "test certificate generation timed out");
            assertEquals(0, process.exitValue(), () -> "See " + output);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keyStoreFile)) {
            keyStore.load(input, "changeit".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, "changeit".toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keyStore);
        tls = SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
    }

    @BeforeEach
    void start() throws IOException {
        executor = Executors.newCachedThreadPool();
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.setExecutor(executor);
        server.start();
        base = "https://localhost:" + server.getAddress().getPort();
        proxy = new ServerSocket();
        proxy.bind(new InetSocketAddress("127.0.0.1", 0));
        executor.execute(() -> {
            while (!proxy.isClosed()) {
                try {
                    Socket socket = proxy.accept();
                    sockets.add(socket);
                    executor.execute(() -> tunnel(socket));
                } catch (IOException closed) {
                    return;
                }
            }
        });
    }

    @AfterEach
    void stop() throws IOException {
        proxy.close();
        for (Socket socket : sockets) {
            socket.close();
        }
        server.stop(0);
        executor.shutdownNow();
    }

    private void tunnel(Socket downstream) {
        try (Socket incoming = downstream) {
            incoming.setSoTimeout(5000);
            StringBuilder headers = new StringBuilder();
            while (!headers.toString().endsWith("\r\n\r\n") && headers.length() < 8192) {
                int value = incoming.getInputStream().read();
                if (value == -1) {
                    return;
                }
                headers.append((char) value);
            }
            // The test proxy may connect only to this test's TLS server, never an external address.
            if (!headers.toString().startsWith("CONNECT localhost:" + server.getAddress().getPort() + " HTTP/1.1")) {
                return;
            }
            tunnels.incrementAndGet();
            try (Socket upstream = new Socket("127.0.0.1", server.getAddress().getPort())) {
                sockets.add(upstream);
                incoming.setSoTimeout(0);
                incoming.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
                incoming.getOutputStream().flush();
                executor.execute(() -> copy(incoming, upstream));
                copy(upstream, incoming);
            }
        } catch (IOException closed) {
            // Expected when the client cancels a request or test teardown closes a tunnel.
        }
    }

    private static void copy(Socket from, Socket to) {
        try {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException closed) {
            // Teardown and client cancellation close sockets on both sides.
        } finally {
            try {
                to.shutdownOutput();
            } catch (IOException closed) {
                // Already closed.
            }
        }
    }

    private HttpUtil.Session session(Duration headers, Duration idle) {
        HttpClient client = HttpClient.newBuilder().sslContext(tls)
            .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL)
            .proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", proxy.getLocalPort()))).build();
        return new HttpUtil.Session(client, headers, idle, 0);
    }

    @Test
    void redirectedDownloadCanOutlastRequestTimeoutAndPause() throws Exception {
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location", base + "/patch");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        byte[] expected = new byte[1024 * 1024];
        new java.util.Random(42).nextBytes(expected);
        server.createContext("/patch", exchange -> {
            exchange.sendResponseHeaders(200, expected.length);
            try (var output = exchange.getResponseBody()) {
                output.write(expected, 0, expected.length / 2);
                output.flush();
                // A healthy VPN download may pause longer than the metadata/header timeout.
                pause(2200);
                output.write(expected, expected.length / 2, expected.length / 2);
            }
        });
        Path patch = downloads.resolve("patch.zip");
        session(Duration.ofMillis(1500), Duration.ofSeconds(5)).download(base + "/redirect", patch);
        assertArrayEquals(expected, Files.readAllBytes(patch));
        assertTrue(tunnels.get() > 0, "request must actually use the CONNECT proxy");
    }

    @Test
    void stalledProxyDownloadPreservesTimeoutCauseAndCleansPartialFile() throws Exception {
        server.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 100000);
            exchange.getResponseBody().write(new byte[100]);
            exchange.getResponseBody().flush();
            pause(3000);
            exchange.close();
        });
        Path patch = downloads.resolve("patch.zip");
        HttpTimeoutException failure = assertThrows(HttpTimeoutException.class,
            () -> session(Duration.ofSeconds(2), Duration.ofMillis(500)).download(base + "/stall", patch));
        assertTrue(failure.getMessage().contains("received 100 bytes"));
        assertFalse(Files.exists(patch));
        try (var files = Files.list(downloads)) {
            assertEquals(0, files.count());
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
