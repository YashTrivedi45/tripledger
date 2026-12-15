package app.tripledger.ai.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Everything the planner may rely on besides the intent. All facts come from the database, never from the model.
 *
 * @param text the original message, to check amounts against
 * @param recent confirmed or pending items of the last 24 hours, for duplicate detection
 */
public record PlanContext(
        String text,
        String speakerId,
        String custodianId,
        boolean fundEnabled,
        BigDecimal fundBalance,
        String currency,
        List<RosterEntry> roster,
        List<RecentItem> recent,
        Instant now,
        LocalDate today,
        BigDecimal maxAmount,
        double confidenceThreshold) {

    /** {@code payerId} null: paid from the fund. {@code contribution}: money into the fund rather than an expense. */
    public record RecentItem(
            String payerId, BigDecimal amount, String description, boolean contribution, Instant createdAt) {}

    public PlanContext {
        roster = List.copyOf(roster);
        recent = recent == null ? List.of() : List.copyOf(recent);
    }
}
