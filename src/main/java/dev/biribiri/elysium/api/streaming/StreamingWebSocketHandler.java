package dev.biribiri.elysium.api.streaming;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Mastodon's WebSocket streaming: one connection, subscribed to streams by the query it opens with and by
 * {@code subscribe} and {@code unsubscribe} messages. A message that can't be followed gets an error message and leaves
 * the connection open, as on Mastodon, except for the stream it opens with, which Mastodon also closes it for.
 * <p>
 * It also answers Pleroma's {@code pleroma:authenticate}, which pleroma-fe waits on before it subscribes to anything. Only
 * a connection opened with a token is authenticated: one opened without stays anonymous, as letting it change who it is
 * would mean every check made on it could change underneath.
 */
@Component
class StreamingWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(StreamingWebSocketHandler.class);

    private static final String CONNECTION = StreamConnection.class.getName();

    /** Clients only send short subscribe and unsubscribe messages. */
    private static final int MAX_MESSAGE_SIZE = 4096;

    private final StreamRegistry registry;
    private final JsonMapper json;

    StreamingWebSocketHandler(StreamRegistry registry, JsonMapper json) {
        this.registry = registry;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        session.setTextMessageSizeLimit(MAX_MESSAGE_SIZE);
        session.setBinaryMessageSizeLimit(MAX_MESSAGE_SIZE);
        StreamConnection connection;
        try {
            connection = registry.open((Authentication) session.getPrincipal(), new Transport(session, json));
        } catch (StreamRegistry.TooManyConnectionsException e) {
            session.close(CloseStatus.SERVICE_OVERLOAD);
            return;
        }
        session.getAttributes().put(CONNECTION, connection);

        var query = query(session);
        var stream = query.get("stream");
        if (stream != null) {
            if (!subscribe(connection, stream, query.get("tag"), query.get("list"))) {
                connection.close();
            }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (!(session.getAttributes().get(CONNECTION) instanceof StreamConnection connection)) return;
        JsonNode body;
        try {
            body = json.readTree(message.getPayload());
        } catch (JacksonException e) {
            connection.error("Could not parse message", 400);
            return;
        }
        if (body == null || !body.isObject()) {
            connection.error("Could not parse message", 400);
            return;
        }
        var type = text(body, "type");
        var stream = text(body, "stream");
        var tag = text(body, "tag");
        var list = text(body, "list");
        switch (type == null ? "" : type) {
            case "subscribe" -> subscribe(connection, stream, tag, list);
            case "unsubscribe" -> {
                try {
                    registry.unsubscribe(connection, StreamKey.parse(stream, tag, list));
                } catch (StreamKey.InvalidStreamException e) {
                    connection.error(Objects.requireNonNull(e.getMessage()), e.status());
                }
            }
            case "pleroma:authenticate" -> authenticate(connection, text(body, "token"));
            default -> connection.error("Unknown message type", 400);
        }
    }

    /**
     * Answers as Pleroma does. It answers {@code already_authenticated} for a token other than the connection's, since it
     * never switches who a connection is, and pleroma-fe takes that answer as success too.
     */
    private void authenticate(StreamConnection connection, @Nullable String token) {
        var payload = new LinkedHashMap<String, String>();
        payload.put("type", "pleroma:authenticate");
        var current = connection.token();
        if (current.isPresent() && token != null && MessageDigest.isEqual(
                current.get().getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
            payload.put("result", "success");
        } else {
            payload.put("result", "error");
            payload.put("error", current.isPresent() ? "already_authenticated" : "unauthorized");
        }
        connection.respond(json.writeValueAsString(payload));
    }

    /**
     * @return whether it subscribed
     */
    private boolean subscribe(StreamConnection connection, @Nullable String stream, @Nullable String tag,
                              @Nullable String list) {
        try {
            var refusal = registry.subscribe(connection, StreamKey.parse(stream, tag, list));
            refusal.ifPresent(reason -> connection.error(reason.message(), reason.status()));
            return refusal.isEmpty();
        } catch (StreamKey.InvalidStreamException e) {
            connection.error(Objects.requireNonNull(e.getMessage()), e.status());
            return false;
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        if (session.getAttributes().get(CONNECTION) instanceof StreamConnection connection) {
            connection.closeNow();
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("Streaming WebSocket failed", exception);
        afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
    }

    private static @Nullable String text(JsonNode body, String field) {
        var value = body.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private static Map<String, String> query(WebSocketSession session) {
        var found = new LinkedHashMap<String, String>();
        if (session.getUri() == null) return found;
        UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().forEach((name, values) -> {
            if (!values.isEmpty() && values.getFirst() != null) {
                found.put(decode(name), decode(values.getFirst()));
            }
        });
        return found;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    /**
     * Writes Mastodon's messages, whose payload is itself JSON, sent as a string.
     */
    private record Transport(WebSocketSession session, JsonMapper json) implements StreamConnection.Transport {

        @Override
        public void event(String event, List<String> stream, @Nullable String payload) throws IOException {
            var message = new LinkedHashMap<String, Object>();
            message.put("stream", stream);
            message.put("event", event);
            if (payload != null) {
                message.put("payload", payload);
            }
            session.sendMessage(new TextMessage(json.writeValueAsString(message)));
        }

        @Override
        public void error(String message, int status) throws IOException {
            session.sendMessage(new TextMessage(json.writeValueAsString(Map.of("error", message, "status", status))));
        }

        /** Pleroma sends its answers with no {@code stream}, as they aren't about one. */
        @Override
        public void respond(String payload) throws IOException {
            var message = new LinkedHashMap<String, Object>();
            message.put("event", "pleroma:respond");
            message.put("payload", payload);
            session.sendMessage(new TextMessage(json.writeValueAsString(message)));
        }

        @Override
        public void heartbeat() throws IOException {
            session.sendMessage(new PingMessage());
        }

        @Override
        public void close() {
            try {
                session.close();
            } catch (IOException e) {
                log.debug("Couldn't close a streaming WebSocket", e);
            }
        }
    }
}
