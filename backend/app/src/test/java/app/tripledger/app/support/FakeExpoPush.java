package app.tripledger.app.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Stands in for Expo's push service: records every message and answers like Expo does. A token containing "gone"
 * gets DeviceNotRegistered, as when the app was uninstalled.
 */
public class FakeExpoPush implements QuarkusTestResourceLifecycleManager {

    public record Sent(String to, String title, String body, Map<String, Object> data) {}

    private static final List<Sent> SENT = new CopyOnWriteArrayList<>();
    private static final ObjectMapper JSON = new ObjectMapper();
    private HttpServer server;

    public static List<Sent> sentTo(String token) {
        return SENT.stream().filter(s -> s.to().equals(token)).toList();
    }

    @Override
    public Map<String, String> start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/push/send", exchange -> {
            JsonNode messages = JSON.readTree(exchange.getRequestBody());
            List<Map<String, Object>> tickets = new ArrayList<>();
            for (JsonNode m : messages) {
                String to = m.path("to").asText();
                @SuppressWarnings("unchecked")
                Map<String, Object> data = JSON.convertValue(m.path("data"), Map.class);
                SENT.add(new Sent(to, m.path("title").asText(), m.path("body").asText(), data));
                tickets.add(
                        to.contains("gone")
                                ? Map.of(
                                        "status", "error",
                                        "message", "not registered",
                                        "details", Map.of("error", "DeviceNotRegistered"))
                                : Map.of("status", "ok", "id", "ticket-" + SENT.size()));
            }
            byte[] out = JSON.writeValueAsBytes(Map.of("data", tickets));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        return Map.of(
                "tripledger.push.enabled", "true",
                "tripledger.push.expo.url",
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/push/send",
                "tripledger.push.expo.access-token", "test-" + StandardCharsets.UTF_8.name());
    }

    @Override
    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }
}
