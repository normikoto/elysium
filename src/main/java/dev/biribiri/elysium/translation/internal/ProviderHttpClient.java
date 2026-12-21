package dev.biribiri.elysium.translation.internal;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Exchanges JSON with a translation provider. Unlike the clients for other servers and push services, this one reaches
 * private addresses: only the admin chooses the host, and LibreTranslate usually runs next to this server. It doesn't
 * follow redirects, which could send the API key somewhere else.
 */
public class ProviderHttpClient implements AutoCloseable {

    private static final Timeout CONNECT_TIMEOUT = Timeout.ofSeconds(5);

    /**
     * Someone is waiting for the answer, but LibreTranslate can take a while over a long post without a GPU.
     */
    private static final Duration DEADLINE = Duration.ofSeconds(30);
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    private final CloseableHttpClient client;
    private final JsonMapper json;
    private final Duration deadline;

    public ProviderHttpClient(JsonMapper json, String userAgent) {
        this(json, userAgent, DEADLINE);
    }

    ProviderHttpClient(JsonMapper json, String userAgent, Duration deadline) {
        this.json = json;
        this.deadline = deadline;
        this.client = HttpClients.custom()
                .setUserAgent(userAgent)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(CONNECT_TIMEOUT)
                        .setResponseTimeout(Timeout.of(deadline))
                        .build())
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(CONNECT_TIMEOUT)
                                .setSocketTimeout(Timeout.of(deadline))
                                .setTimeToLive(TimeValue.ofMinutes(1))
                                .build())
                        // Every request goes to the one provider.
                        .setMaxConnTotal(16)
                        .setMaxConnPerRoute(16)
                        .build())
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableAuthCaching()
                .disableAutomaticRetries()
                .build();
    }

    JsonNode get(URI uri, Map<String, String> headers) throws IOException {
        return execute(new HttpGet(uri), headers);
    }

    JsonNode post(URI uri, Map<String, String> headers, Object body) throws IOException {
        var request = new HttpPost(uri);
        request.setEntity(new ByteArrayEntity(json.writeValueAsBytes(body), ContentType.APPLICATION_JSON));
        return execute(request, headers);
    }

    private JsonNode execute(HttpUriRequestBase request, Map<String, String> headers) throws IOException {
        headers.forEach(request::setHeader);
        // The read timeout only limits the gap between packets, so a slow response could otherwise go on forever.
        var timer = new CompletableFuture<Void>().orTimeout(deadline.toMillis(), TimeUnit.MILLISECONDS);
        var _ = timer.exceptionallyAsync(timedOut -> {
            request.cancel();
            return null;
        });
        try {
            return client.execute(request, this::read);
        } finally {
            timer.complete(null);
        }
    }

    /**
     * Leaves the body out of the exceptions, since a provider's error can repeat what it was sent.
     */
    private JsonNode read(ClassicHttpResponse response) throws IOException {
        if (response.getCode() != 200) {
            throw new IOException("The translation provider answered " + response.getCode());
        }
        var entity = response.getEntity();
        if (entity == null) {
            throw new IOException("The translation provider's response is empty");
        }
        byte[] body;
        try (var stream = entity.getContent()) {
            body = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
        }
        if (body.length > MAX_RESPONSE_BYTES) {
            throw new IOException("The translation provider's response is over " + MAX_RESPONSE_BYTES + " bytes");
        }
        try {
            return json.readTree(body);
        } catch (JacksonException e) {
            throw new IOException("The translation provider's response isn't JSON");
        }
    }

    @Override
    public void close() throws IOException {
        client.close();
    }
}
