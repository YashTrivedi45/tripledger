package app.tripledger.platform.ratelimit;

import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window, in-memory rate limiter.
 *
 * <p>Limits are per application instance. That is adequate for a single-instance MVP; when the API runs on several
 * instances this must move to a shared store (see docs/ARCHITECTURE.md §11).
 */
@ApplicationScoped
public class RateLimiter {

    private static final int MAX_TRACKED_KEYS = 100_000;

    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    RateLimiter(Clock clock) {
        this.clock = clock;
    }

    private record Window(long startMillis, int count) {}

    /** Counts one attempt for {@code key}; throws 429 when more than {@code limit} happen within {@code window}. */
    public void check(String key, int limit, Duration window) {
        long now = clock.millis();
        long windowMillis = window.toMillis();
        if (windows.size() > MAX_TRACKED_KEYS) {
            windows.entrySet().removeIf(en -> now - en.getValue().startMillis() >= windowMillis);
        }
        Window updated = windows.compute(
                key,
                (k, w) -> w == null || now - w.startMillis() >= windowMillis
                        ? new Window(now, 1)
                        : new Window(w.startMillis(), w.count() + 1));
        if (updated.count() > limit) {
            long retryAfter = Math.max(1, (updated.startMillis() + windowMillis - now + 999) / 1000);
            throw new ApiException(
                    ErrorCode.RATE_LIMITED,
                    "Too many attempts. Try again in " + retryAfter + " seconds.",
                    Map.of("retryAfterSeconds", retryAfter));
        }
    }

    /** Clears a key, e.g. after a successful login. */
    public void reset(String key) {
        windows.remove(key);
    }
}
