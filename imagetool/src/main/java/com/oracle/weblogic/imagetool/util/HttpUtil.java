// Copyright (c) 2019, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.net.Authenticator;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.PasswordAuthentication;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLException;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import com.oracle.weblogic.imagetool.logging.LoggingFacade;
import com.oracle.weblogic.imagetool.logging.LoggingFactory;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

public class HttpUtil {
    private static final LoggingFacade logger = LoggingFactory.getLogger(HttpUtil.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static DocumentBuilderFactory builderFactory;

    private HttpUtil() {
        // utility class with static methods
    }

    /**
     * Create an XML parser with external entities and DTDs disabled.
     * @return a new parser
     * @throws ParserConfigurationException if the JVM cannot configure the parser
     */
    public static synchronized DocumentBuilder documentBuilder() throws ParserConfigurationException {
        if (builderFactory == null) {
            builderFactory = DocumentBuilderFactory.newInstance();
            builderFactory.setXIncludeAware(false);
            builderFactory.setExpandEntityReferences(false);
            builderFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            builderFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            builderFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            builderFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        }
        return builderFactory.newDocumentBuilder();
    }

    public static Document parseXml(byte[] input) throws ProtocolException {
        return parseXml(new InputSource(new ByteArrayInputStream(input)));
    }

    public static Document parseXml(String input) throws ProtocolException {
        return parseXml(new InputSource(new StringReader(input)));
    }

    /**
     * Parse input into an XML document.
     * @param input well formatted XML
     * @return parsed document
     * @throws ProtocolException if the input contains malformed XML
     */
    public static Document parseXml(InputSource input) throws ProtocolException {
        try {
            return documentBuilder().parse(input);
        } catch (SAXException ex) {
            ProtocolException failure = new ProtocolException("Malformed XML document");
            failure.initCause(ex);
            throw failure;
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static Document getXMLContent(String url, String username, String password) throws IOException {
        return parseXml(session(username, password).get(url));
    }

    /**
     * Download to a temporary file beside the destination, publishing it only on success.
     * @param url download URL
     * @param destination completed patch file
     * @param username Oracle support user
     * @param password Oracle support password
     * @throws IOException if the download or file operation fails
     */
    public static void downloadFile(String url, Path destination, String username, String password) throws IOException {
        session(username, password).download(url, destination);
    }

    public static Document postCheckConflictRequest(String url, String payload, String username, String password)
            throws IOException {
        return session(username, password).checkConflicts(Constants.REL_URL, url, payload);
    }

    private static Session session(String username, String password) {
        HttpClient.Builder builder = HttpClient.newBuilder()
            .connectTimeout(REQUEST_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .version(HttpClient.Version.HTTP_1_1)
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER));
        // The default ProxySelector honors the proxy/nonProxyHosts properties set by the CLI.
        if (username != null && password != null || System.getProperty("http.proxyUser") != null
                || System.getProperty("https.proxyUser") != null) {
            builder.authenticator(new OracleAuthenticator(username, password,
                URI.create("https://" + Constants.ARU_UPDATES_HOST), URI.create("https://login.oracle.com")));
        }
        return new Session(builder.build(), REQUEST_TIMEOUT, downloadIdleTimeout(),
            ConfigManager.getInstance().getAruRetryMax());
    }

    static Duration downloadIdleTimeout() {
        String property = "imagetool.http.downloadIdleTimeoutSeconds";
        String value = System.getProperty(property, "300");
        try {
            long seconds = Long.parseLong(value);
            if (seconds < 0 || seconds > Long.MAX_VALUE / 1_000_000_000L) {
                throw new NumberFormatException();
            }
            return Duration.ofSeconds(seconds);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(property + " must be a nonnegative number of seconds", ex);
        }
    }

    static long retryInterval(int attempt) {
        return attempt < 5 ? 2 : ConfigManager.getInstance().getAruRetryInterval();
    }

    private static void pause(long seconds) throws InterruptedIOException {
        try {
            Thread.sleep(Duration.ofSeconds(seconds).toMillis());
        } catch (InterruptedException ex) {
            throw interrupted(ex);
        }
    }

    private static InterruptedIOException interrupted(InterruptedException cause) {
        Thread.currentThread().interrupt();
        InterruptedIOException failure = new InterruptedIOException("HTTP request interrupted");
        failure.initCause(cause);
        return failure;
    }

    static boolean retryable(IOException failure) {
        if (Thread.currentThread().isInterrupted()) {
            return false;
        }
        boolean connectionFailure = false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException || cause instanceof UnknownHostException
                    || cause instanceof SSLException || cause instanceof HttpTimeoutException
                    || cause instanceof ProtocolException) {
                return false;
            }
            connectionFailure |= cause instanceof SocketException || cause instanceof EOFException
                || cause instanceof ClosedChannelException;
        }
        // In particular, do not replay authentication failures or local file errors reported as plain IOException.
        return failure instanceof HttpStatusException
            ? ((HttpStatusException) failure).getStatusCode() == 429
                || ((HttpStatusException) failure).getStatusCode() == 503
            : connectionFailure;
    }

    /** HTTP error with a status code, without response bodies or signed URLs in the message. */
    public static class HttpStatusException extends IOException {
        private final int statusCode;

        HttpStatusException(int statusCode, URI uri) {
            super("HTTP " + statusCode + " from " + uri.getHost() + uri.getPath());
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }
    }

    // A logical operation owns its cookies, connection pool and authentication state.
    static class Session {
        private final HttpClient client;
        private final Duration timeout;
        private final Duration downloadTimeout;
        private final int maxRetries;

        Session(HttpClient client, Duration timeout, int maxRetries) {
            this(client, timeout, timeout, maxRetries);
        }

        Session(HttpClient client, Duration timeout, Duration downloadTimeout, int maxRetries) {
            this.client = client;
            this.timeout = timeout;
            this.downloadTimeout = downloadTimeout;
            this.maxRetries = maxRetries;
        }

        private HttpRequest.Builder request(String url) throws IOException {
            try {
                return HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "Wget/1.10");
            } catch (IllegalArgumentException ex) {
                throw new IOException("Invalid HTTP request URL", ex);
            }
        }

        byte[] get(String url) throws IOException {
            return send(request(url).timeout(timeout).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        void download(String url, Path destination) throws IOException {
            long started = System.nanoTime();
            Path temporary = Files.createTempFile(destination.toAbsolutePath().getParent(), ".imagetool-", ".part");
            try {
                // No overall request deadline: redirects and proxy tunnels can leave the JDK's request timer
                // active while a large file is still arriving. Bound header wait and body inactivity separately.
                send(request(url).GET().build(), HttpResponse.BodyHandlers.ofFile(temporary,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING), downloadTimeout);
                try {
                    Files.move(temporary, destination,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ex) {
                logger.warning("Download failed after {0} seconds: {1}",
                    TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started), ex.getMessage());
                logger.fine("Download failure details", ex);
                throw ex;
            } finally {
                Files.deleteIfExists(temporary);
            }
        }

        Document checkConflicts(String releaseUrl, String url, String payload) throws IOException {
            String boundary = "imagetool-" + UUID.randomUUID();
            String multipart = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"request_xml\"\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n\r\n" + payload + "\r\n--" + boundary + "--\r\n";
            HttpRequest post = request(url).timeout(timeout)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(multipart, StandardCharsets.UTF_8)).build();
            for (int attempt = 0; ; attempt++) {
                try {
                    // Bootstrap the login session first. Both requests MUST share cookies and credentials.
                    get(releaseUrl);
                    return parseXml(send(post, HttpResponse.BodyHandlers.ofByteArray()));
                } catch (IOException ex) {
                    // This POST only checks conflicts; replaying it does not modify server state.
                    if (attempt >= 10 || !retryable(ex)) {
                        throw ex;
                    }
                    logger.warning("Network connection failed, retrying in 10 seconds, attempts={0}", attempt + 1);
                    pause(10);
                }
            }
        }

        <T> T send(HttpRequest request, HttpResponse.BodyHandler<T> handler) throws IOException {
            return send(request, handler, timeout);
        }

        private <T> T send(HttpRequest request, HttpResponse.BodyHandler<T> handler, Duration bodyTimeout)
                throws IOException {
            for (int attempt = 0; ; attempt++) {
                AtomicBoolean cancelled = new AtomicBoolean();
                AtomicReference<IdleTimeoutSubscriber<T>> body = new AtomicReference<>();
                CompletableFuture<Void> headersReceived = new CompletableFuture<>();
                CompletableFuture<HttpResponse<T>> responseFuture = client.sendAsync(request, info -> {
                    IdleTimeoutSubscriber<T> subscriber = new IdleTimeoutSubscriber<>(
                        info.statusCode() >= 200 && info.statusCode() < 300
                            ? handler.apply(info) : HttpResponse.BodySubscribers.replacing(null), bodyTimeout);
                    body.set(subscriber);
                    if (cancelled.get()) {
                        subscriber.abort();
                    }
                    headersReceived.complete(null);
                    return subscriber;
                });
                // Connection/authentication failures must also release the header wait immediately.
                responseFuture.whenComplete((response, failure) -> headersReceived.complete(null));
                try {
                    HttpResponse<T> response;
                    try {
                        headersReceived.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
                        response = responseFuture.get();
                    } catch (ExecutionException ex) {
                        Throwable cause = ex.getCause();
                        throw cause instanceof IOException ? (IOException) cause : new IOException(cause);
                    }
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        throw new HttpStatusException(response.statusCode(), response.uri());
                    }
                    return response.body();
                } catch (InterruptedException ex) {
                    cancel(responseFuture, body, cancelled);
                    throw interrupted(ex);
                } catch (TimeoutException ex) {
                    cancel(responseFuture, body, cancelled);
                    throw new HttpTimeoutException("Timed out after " + timeout.toSeconds()
                        + " seconds waiting for HTTP response headers");
                } catch (IOException ex) {
                    if (!"GET".equals(request.method()) || attempt >= maxRetries || !retryable(ex)) {
                        throw ex;
                    }
                    long seconds = retryInterval(attempt + 1);
                    logger.warning("HTTP request failed, retrying in {0} seconds, attempts={1}", seconds, attempt + 1);
                    pause(seconds);
                }
            }
        }

        private static <T> void cancel(CompletableFuture<?> response,
                                      AtomicReference<IdleTimeoutSubscriber<T>> body, AtomicBoolean cancelled) {
            // Cancelling a future alone does not reliably cancel its body subscription on Java 11.
            cancelled.set(true);
            if (body.get() != null) {
                body.get().abort();
            }
            response.cancel(true);
        }
    }

    // Never supply Oracle credentials to a proxy or to an unrelated redirect target.
    static class OracleAuthenticator extends Authenticator {
        private final String username;
        private final String password;
        private final URI[] origins;

        OracleAuthenticator(String username, String password, URI... origins) {
            this.username = username;
            this.password = password;
            this.origins = origins.clone();
        }

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            if (getRequestorType() == RequestorType.PROXY) {
                // CONNECT challenges have no requesting URL in the JDK client.
                String protocol = getRequestingURL() == null ? "https" : getRequestingURL().getProtocol();
                String host = System.getProperty(protocol + ".proxyHost");
                int port = Integer.parseInt(System.getProperty(protocol + ".proxyPort",
                    "https".equals(protocol) ? "443" : "80"));
                String user = System.getProperty(protocol + ".proxyUser");
                String secret = System.getProperty(protocol + ".proxyPassword");
                if (getRequestingHost().equalsIgnoreCase(host) && getRequestingPort() == port
                        && user != null && secret != null) {
                    return new PasswordAuthentication(user, secret.toCharArray());
                }
            } else if (username != null && password != null) {
                int requestingPort = getRequestingPort() == -1
                    ? ("https".equalsIgnoreCase(getRequestingProtocol()) ? 443 : 80) : getRequestingPort();
                for (URI origin : origins) {
                    int port = origin.getPort() == -1
                        ? ("https".equals(origin.getScheme()) ? 443 : 80) : origin.getPort();
                    if (origin.getHost().equalsIgnoreCase(getRequestingHost()) && port == requestingPort
                            && origin.getScheme().equalsIgnoreCase(getRequestingProtocol())) {
                        return new PasswordAuthentication(username, password.toCharArray());
                    }
                }
            }
            return null;
        }
    }
}
