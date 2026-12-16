package app.tripledger.notification.application;

import app.tripledger.notification.domain.PushStatus;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.bson.types.ObjectId;
import org.jboss.logging.Logger;

/**
 * Pushes new notifications to phones in the background, so no request waits on the push service. A notification
 * claimed by a sender that died is picked up again after its lease.
 */
@ApplicationScoped
class PushDispatcher {

    private static final Logger LOG = Logger.getLogger(PushDispatcher.class);
    private static final int BATCH = 100; // Expo accepts up to 100 messages per request
    private static final Duration LEASE = Duration.ofMinutes(2);

    private final NotificationRepository notifications;
    private final DeviceRepository devices;
    private final PushSender push;
    private final Clock clock;

    private final MeterRegistry registry;

    PushDispatcher(
            NotificationRepository notifications,
            DeviceRepository devices,
            PushSender push,
            Clock clock,
            MeterRegistry registry) {
        this.registry = registry;
        this.notifications = notifications;
        this.devices = devices;
        this.push = push;
        this.clock = clock;
    }

    @Scheduled(every = "${tripledger.push.dispatch-every:3s}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void dispatch() {
        if (!push.enabled()) {
            return;
        }
        Instant now = Instant.now(clock);
        List<Notification> batch = notifications.claimForPush(now, now.plus(LEASE), BATCH);
        if (batch.isEmpty()) {
            return;
        }
        Set<ObjectId> users = batch.stream().map(Notification::userId).collect(Collectors.toSet());
        Map<ObjectId, List<String>> tokens = devices.tokens(users);
        List<PushSender.Message> messages = new ArrayList<>();
        List<Notification> owners = new ArrayList<>();
        for (Notification n : batch) {
            List<String> mine = tokens.getOrDefault(n.userId(), List.of());
            if (mine.isEmpty()) {
                notifications.setPush(n.id(), PushStatus.NO_DEVICE, null);
                continue;
            }
            for (String t : mine) {
                messages.add(new PushSender.Message(t, n.title(), n.body(), n.data()));
                owners.add(n);
            }
        }
        if (messages.isEmpty()) {
            return;
        }
        List<PushSender.Result> results;
        try {
            results = push.send(messages);
        } catch (RuntimeException e) {
            LOG.warnf("Push service unreachable: %s", e.getMessage());
            count("unreachable", messages.size());
            // Leave them claimed: the lease lapses and the next run tries again.
            return;
        }
        Map<ObjectId, Boolean> anyOk = new java.util.HashMap<>();
        Map<ObjectId, String> errors = new java.util.HashMap<>();
        for (int i = 0; i < messages.size(); i++) {
            PushSender.Result r =
                    i < results.size() ? results.get(i) : new PushSender.Result(false, false, "no ticket");
            Notification n = owners.get(i);
            anyOk.merge(n.id(), r.ok(), Boolean::logicalOr);
            if (!r.ok()) {
                errors.put(n.id(), r.error());
            }
            if (r.unregistered()) {
                devices.removeToken(messages.get(i).token());
            }
            count(r.ok() ? "sent" : r.unregistered() ? "unregistered" : "failed", 1);
        }
        anyOk.forEach((id, ok) ->
                notifications.setPush(id, ok ? PushStatus.SENT : PushStatus.FAILED, ok ? null : errors.get(id)));
    }

    /** {@code tripledger.push.messages{result=sent|failed|unregistered|unreachable}}, one per phone. */
    private void count(String result, int n) {
        registry.counter("tripledger.push.messages", "result", result).increment(n);
    }
}
