package app.tripledger.notification.infrastructure;

import app.tripledger.notification.application.PushSender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Expo's push service (https://docs.expo.dev/push-notifications/sending-notifications/). Messages carry only the
 * title, a short text and where to open the app: no amounts beyond what the group already sees, no bank details.
 */
@ApplicationScoped
class ExpoPushSender implements PushSender {

    private final boolean enabled;
    private final URI url;
    private final Optional<String> accessToken;
    private final ObjectMapper json;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    ExpoPushSender(
            @ConfigProperty(name = "tripledger.push.enabled", defaultValue = "true") boolean enabled,
            @ConfigProperty(name = "tripledger.push.expo.url", defaultValue = "https://exp.host/--/api/v2/push/send")
                    String url,
            @ConfigProperty(name = "tripledger.push.expo.access-token") Optional<String> accessToken,
            ObjectMapper json) {
        this.enabled = enabled;
        this.url = URI.create(url);
        this.accessToken = accessToken.filter(t -> !t.isBlank());
        this.json = json;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public List<Result> send(List<Message> messages) {
        List<Map<String, Object>> body = new ArrayList<>();
        for (Message m : messages) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("to", m.token());
            msg.put("title", m.title());
            msg.put("body", m.body());
            msg.put("data", m.data());
            msg.put("sound", "default");
            msg.put("priority", "high");
            body.add(msg);
        }
        try {
            var req = HttpRequest.newBuilder(url)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json");
            accessToken.ifPresent(t -> req.header("Authorization", "Bearer " + t));
            HttpResponse<String> res = http.send(
                    req.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 500 || res.statusCode() == 429) {
                throw new IllegalStateException("Expo push returned " + res.statusCode());
            }
            JsonNode root = json.readTree(res.body());
            JsonNode tickets = root.path("data");
            if (res.statusCode() >= 400 || !tickets.isArray()) {
                String err = "HTTP " + res.statusCode() + " "
                        + root.path("errors").path(0).path("code").asText("");
                return messages.stream()
                        .map(m -> new Result(false, false, err.trim()))
                        .toList();
            }
            List<Result> out = new ArrayList<>();
            for (int i = 0; i < messages.size(); i++) {
                JsonNode t = tickets.path(i);
                if ("ok".equals(t.path("status").asText())) {
                    out.add(new Result(true, false, null));
                } else {
                    String code = t.path("details").path("error").asText("");
                    out.add(new Result(
                            false,
                            "DeviceNotRegistered".equals(code),
                            code.isEmpty() ? t.path("message").asText("error") : code));
                }
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException("Expo push unreachable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
